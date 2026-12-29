package com.example.platform.evaluation.abtest;

import com.example.platform.common.BusinessException;
import com.example.platform.evaluation.common.ABExperimentStatus;
import com.example.platform.evaluation.common.EvaluationErrorCode;
import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.config.EvaluationProperties;
import com.example.platform.evaluation.dataset.EvalDatasetSampleEntity;
import com.example.platform.evaluation.dataset.EvalDatasetSampleMapper;
import com.example.platform.evaluation.langfuse.LangfuseClient;
import com.example.platform.evaluation.langfuse.ObservationWriteRequest;
import com.example.platform.evaluation.langfuse.TraceWriteRequest;
import com.example.platform.evaluation.offline.OfflineEvaluatorService;
import com.example.platform.evaluation.prompt.EvalPromptVersionEntity;
import com.example.platform.evaluation.target.AgentResponse;
import com.example.platform.evaluation.target.Message;
import com.example.platform.evaluation.target.PromptInput;
import com.example.platform.evaluation.target.PromptOverride;
import com.example.platform.evaluation.target.TargetConfig;
import com.example.platform.evaluation.target.TargetResolver;
import com.example.platform.evaluation.target.TraceContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A/B 实验执行编排 —— 逐条用例并行跑对照组与实验组，落库结果并更新实验状态。
 *
 * <p>执行模型：
 * <ol>
 *   <li>用例串行推进（同一时刻每个目标最多被调用一次，符合 per-Target 并发约束）</li>
 *   <li>单条用例内，对照组与各实验组并行调用（README 承诺的「并行执行」）</li>
 *   <li>每个变体一次调用对应一条 Langfuse Trace，标签带 ab_experiment_id / ab_group / prompt_version_id</li>
 *   <li>提示词版本通过 {@link PromptOverride} 强制注入，绕过被测对象自身的提示词拉取逻辑</li>
 * </ol>
 */
@Service
public class AbExperimentOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(AbExperimentOrchestrator.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AbExperimentService experimentService;
    private final EvalAbExperimentMapper experimentMapper;
    private final EvalAbRunResultMapper resultMapper;
    private final EvalDatasetSampleMapper sampleMapper;
    private final TargetResolver targetResolver;
    private final OfflineEvaluatorService evaluatorService;
    private final LangfuseClient langfuse;
    private final EvaluationProperties props;
    private final ExecutorService experimentExecutor;
    private final ExecutorService variantExecutor;
    /** 每条执行中的实验一个取消令牌，用户「终止」时置位并停止后续用例。 */
    private final Map<Long, AtomicBoolean> cancellationTokens = new ConcurrentHashMap<>();

    public AbExperimentOrchestrator(AbExperimentService experimentService,
                                    EvalAbExperimentMapper experimentMapper,
                                    EvalAbRunResultMapper resultMapper,
                                    EvalDatasetSampleMapper sampleMapper,
                                    TargetResolver targetResolver,
                                    OfflineEvaluatorService evaluatorService,
                                    LangfuseClient langfuse,
                                    EvaluationProperties props) {
        this.experimentService = experimentService;
        this.experimentMapper = experimentMapper;
        this.resultMapper = resultMapper;
        this.sampleMapper = sampleMapper;
        this.targetResolver = targetResolver;
        this.evaluatorService = evaluatorService;
        this.langfuse = langfuse;
        this.props = props;
        this.experimentExecutor = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "ab-experiment-worker");
            t.setDaemon(true);
            return t;
        });
        this.variantExecutor = Executors.newFixedThreadPool(Math.max(2, props.getAbtest().getVariantParallelism()), r -> {
            Thread t = new Thread(r, "ab-variant-worker");
            t.setDaemon(true);
            return t;
        });
    }

    /** 单个变体在一条用例上的执行结果。 */
    private record VariantOutcome(
            AbExperimentService.VariantSpec spec,
            String output,
            Double weightedScore,
            String evaluatorScoresJson,
            boolean success,
            String errorMessage,
            long durationMs,
            Long tokensIn,
            Long tokensOut,
            String traceId,
            EvalPromptVersionEntity promptVersion) {}

    /** 启动（或重跑）实验：校验 → 护栏 → 清空旧结果 → 置 RUNNING → 异步执行。 */
    public EvalAbExperimentEntity start(Long id, Long spaceId) {
        EvalAbExperimentEntity entity = experimentService.get(id, spaceId);
        if (ABExperimentStatus.RUNNING.name().equals(entity.getStatus())) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "实验已在执行中");
        }
        experimentService.validate(entity);

        long running = experimentMapper.countRunningBySpace(spaceId);
        if (running >= props.getAbtest().getMaxRunningPerSpace()) {
            throw new BusinessException("SPACE_GUARDIAN_HIT",
                    "当前空间已有 " + props.getAbtest().getMaxRunningPerSpace() + " 条 A/B 实验在运行，请等待后重试");
        }

        // 启动前先把目标解析一遍，避免异步线程里才发现配置不可用
        for (AbExperimentService.VariantSpec spec : experimentService.resolveVariants(entity)) {
            TargetResolver.ResolvedTarget resolved = targetResolver.resolve(spec.targetId());
            String endpoint = resolved.config().getString("endpoint");
            if (resolved.config().targetType() == TargetType.HTTP_AGENT
                    && (endpoint == null || endpoint.isBlank())) {
                throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                        "外部 Agent「" + resolved.config().targetName() + "」未配置离线评测 Endpoint，无法参与 A/B 实验");
            }
        }

        resultMapper.deleteByExperiment(id);
        if (experimentMapper.markRunning(id, spaceId) == 0) {
            throw new BusinessException("RUN_VERSION_CONFLICT", "实验状态已变化，请刷新后重试");
        }

        AtomicBoolean token = new AtomicBoolean(false);
        cancellationTokens.put(id, token);
        experimentExecutor.submit(() -> execute(id, token));
        return experimentMapper.findById(id).orElse(entity);
    }

    /** 终止执行中的实验：置位取消令牌；无执行线程（重启遗留）时直接标记为已暂停。 */
    public void cancel(Long id, Long spaceId) {
        EvalAbExperimentEntity entity = experimentService.get(id, spaceId);
        if (!ABExperimentStatus.RUNNING.name().equals(entity.getStatus())) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "实验未在执行，无需终止");
        }
        AtomicBoolean token = cancellationTokens.get(id);
        if (token == null) {
            experimentMapper.updateStatus(id, ABExperimentStatus.PAUSED.name());
            log.info("experimentId={} has no active worker, marked PAUSED directly", id);
            return;
        }
        token.set(true);
        log.info("experimentId={} cancel requested", id);
    }

    /** 服务重启后，执行线程已不存在，把遗留的 RUNNING 实验回收为 PAUSED。 */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverOrphanExperiments() {
        List<EvalAbExperimentEntity> running = experimentMapper.listByStatus(ABExperimentStatus.RUNNING.name());
        for (EvalAbExperimentEntity entity : running) {
            experimentMapper.updateStatus(entity.getId(), ABExperimentStatus.PAUSED.name());
            log.warn("experimentId={} recovered to PAUSED after restart", entity.getId());
        }
    }

    private void execute(Long experimentId, AtomicBoolean cancelled) {
        try {
            EvalAbExperimentEntity entity = experimentMapper.findById(experimentId).orElse(null);
            if (entity == null) {
                log.warn("experimentId={} disappeared before execution", experimentId);
                return;
            }
            List<AbExperimentService.VariantSpec> variants = experimentService.resolveVariants(entity);
            List<OfflineEvaluatorService.EvaluatorSpec> evaluatorSpecs =
                    experimentService.parseEvaluatorSpecs(entity);
            List<EvalDatasetSampleEntity> samples = sampleMapper.listByDataset(entity.getDatasetId());

            Map<String, TargetResolver.ResolvedTarget> resolvedTargets = new LinkedHashMap<>();
            Map<String, EvalPromptVersionEntity> promptVersions = new LinkedHashMap<>();
            for (AbExperimentService.VariantSpec spec : variants) {
                resolvedTargets.put(spec.key(), targetResolver.resolve(spec.targetId()));
                if (spec.promptVersionId() != null) {
                    promptVersions.put(spec.key(), experimentService.requirePromptVersion(
                            entity.getSpaceId(), spec.promptVersionId(), spec.key()));
                }
            }
            log.info("experimentId={} variants={} samples={} evaluators={}",
                    experimentId, variants.size(), samples.size(), evaluatorSpecs.size());

            for (int i = 0; i < samples.size(); i++) {
                if (cancelled.get()) break;
                EvalDatasetSampleEntity sample = samples.get(i);
                int sampleIndex = sample.getSampleIndex() != null ? sample.getSampleIndex() : (i + 1);

                List<CompletableFuture<VariantOutcome>> futures = new ArrayList<>();
                for (AbExperimentService.VariantSpec spec : variants) {
                    futures.add(CompletableFuture.supplyAsync(() -> runVariant(
                            entity, sample, sampleIndex, spec,
                            resolvedTargets.get(spec.key()), promptVersions.get(spec.key()),
                            evaluatorSpecs), variantExecutor));
                }
                List<VariantOutcome> outcomes = futures.stream().map(CompletableFuture::join).toList();
                persistResult(entity, sample, outcomes);
            }

            if (cancelled.get()) {
                experimentMapper.updateStatus(experimentId, ABExperimentStatus.PAUSED.name());
                log.info("experimentId={} stopped by cancel token", experimentId);
            } else {
                experimentMapper.finish(experimentId, ABExperimentStatus.COMPLETED.name());
                log.info("experimentId={} completed", experimentId);
            }
        } catch (Exception e) {
            log.error("experimentId={} execution error", experimentId, e);
            experimentMapper.finish(experimentId, cancelled.get()
                    ? ABExperimentStatus.PAUSED.name() : ABExperimentStatus.FAILED.name());
        } finally {
            cancellationTokens.remove(experimentId, cancelled);
        }
    }

    /** 执行单个变体：调用目标 → 写 Trace → 评分。 */
    private VariantOutcome runVariant(EvalAbExperimentEntity entity,
                                      EvalDatasetSampleEntity sample,
                                      int sampleIndex,
                                      AbExperimentService.VariantSpec spec,
                                      TargetResolver.ResolvedTarget resolved,
                                      EvalPromptVersionEntity promptVersion,
                                      List<OfflineEvaluatorService.EvaluatorSpec> evaluatorSpecs) {
        String traceId = TraceContext.newTraceId();
        String sessionId = "ab-" + entity.getId() + "-" + sampleIndex + "-" + spec.key();
        TraceContext traceContext = new TraceContext(
                traceId, sessionId, entity.getId(), sampleIndex, spec.targetId(), entity.getSpaceId());
        TargetConfig config = resolved.config();
        PromptInput input = buildPromptInput(promptVersion, sample.getInputText());
        PromptOverride override = promptVersion == null ? null
                : PromptOverride.of(promptVersion.getPromptKey(), promptVersion.getVersionLabel());
        Instant start = Instant.now();

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "abtest");
        metadata.put("experimentId", entity.getId());
        metadata.put("variant", spec.key());
        metadata.put("group", spec.group());
        metadata.put("sampleIndex", sampleIndex);
        metadata.put("sampleId", sample.getId());
        if (promptVersion != null) {
            metadata.put("promptKey", promptVersion.getPromptKey());
            metadata.put("promptVersion", promptVersion.getVersionLabel());
        }

        List<String> tags = new ArrayList<>(List.of(
                "space_id=" + entity.getSpaceId(),
                "target_id=" + spec.targetId(),
                "source=abtest",
                "ab_experiment_id=" + entity.getId(),
                "ab_group=" + spec.group(),
                "ab_variant=" + spec.key()));
        if (promptVersion != null) {
            tags.add("prompt_version_id=" + promptVersion.getId());
        }

        langfuse.writeTrace(TraceWriteRequest.builder()
                .traceId(traceId)
                .name("abtest-" + config.targetName())
                .sessionId(sessionId)
                .tags(tags)
                .metadata(metadata)
                .timestamp(start)
                .build());

        AgentResponse resp = null;
        String errorMessage = null;
        try {
            resp = resolved.adapter().invoke(input, config, override, traceContext);
        } catch (Exception e) {
            errorMessage = e.getMessage();
            log.debug("experimentId={} variant={} sampleIndex={} invoke failed: {}",
                    entity.getId(), spec.key(), sampleIndex, e.getMessage());
        }

        Instant end = Instant.now();
        boolean success = resp != null && resp.success() && errorMessage == null;
        long durationMs = resp != null && resp.durationMs() != null && resp.durationMs() > 0
                ? resp.durationMs() : Duration.between(start, end).toMillis();
        String output = resp != null && resp.output() != null ? resp.output() : "";

        List<String> finalTags = new ArrayList<>(tags);
        if (!success && !finalTags.contains("error=true")) {
            finalTags.add("error=true");
        }
        langfuse.writeTrace(TraceWriteRequest.builder()
                .traceId(traceId)
                .name("abtest-" + config.targetName())
                .sessionId(sessionId)
                .tags(finalTags)
                .metadata(metadata)
                .timestamp(start)
                .input(sample.getInputText())
                .output(success ? output : errorMessage)
                .build());

        langfuse.writeObservation(ObservationWriteRequest.builder()
                .traceId(traceId)
                .observationId(UUID.randomUUID().toString())
                .name(config.targetName() + " · " + spec.key())
                .input(sample.getInputText())
                .output(output)
                .startTime(start)
                .endTime(end)
                .inputTokens(resp != null ? resp.inputTokens() : null)
                .outputTokens(resp != null ? resp.outputTokens() : null)
                .model(config.targetType() == TargetType.LLM_API ? config.getString("model") : null)
                .success(success)
                .level(success ? null : "ERROR")
                .build());

        String agentTraceId = resp != null ? resp.langfuseTraceId() : null;
        String effectiveTraceId = agentTraceId != null && !agentTraceId.isBlank() ? agentTraceId : traceId;

        OfflineEvaluatorService.EvaluationOutcome evaluation;
        try {
            evaluation = evaluatorService.evaluate(
                    evaluatorSpecs, sample.getInputText(), output, sample.getGoldenAnswer(),
                    sample.getKeywords(), sample.getReferenceContext(), sample.getMetadata(),
                    effectiveTraceId, null);
        } catch (Exception e) {
            log.warn("experimentId={} variant={} sampleIndex={} evaluator failed: {}",
                    entity.getId(), spec.key(), sampleIndex, e.getMessage());
            evaluation = new OfflineEvaluatorService.EvaluationOutcome("[]", null);
        }

        String failureMessage = errorMessage != null ? errorMessage
                : (resp != null ? resp.errorMessage() : "调用失败");
        return new VariantOutcome(
                spec,
                output,
                evaluation.weightedScore(),
                evaluation.evaluatorScoresJson(),
                success,
                success ? null : truncate(failureMessage, 1000),
                durationMs,
                resp != null ? resp.inputTokens() : null,
                resp != null ? resp.outputTokens() : null,
                effectiveTraceId,
                promptVersion);
    }

    /** 提示词版本强制注入：模板消息 + 本条用例输入。 */
    private PromptInput buildPromptInput(EvalPromptVersionEntity promptVersion, String userInput) {
        if (promptVersion == null || promptVersion.getTemplate() == null) {
            return PromptInput.user(userInput);
        }
        List<Message> messages = new ArrayList<>();
        try {
            JsonNode template = JSON.readTree(promptVersion.getTemplate());
            if (template.isArray()) {
                for (JsonNode node : template) {
                    String role = node.path("role").asText("system");
                    String content = node.path("content").asText("");
                    if (!content.isBlank()) {
                        messages.add(new Message(role, content));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("promptVersionId={} template 解析失败，回退为仅用户输入: {}",
                    promptVersion.getId(), e.getMessage());
        }
        messages.add(new Message("user", userInput == null ? "" : userInput));
        return new PromptInput(messages);
    }

    private void persistResult(EvalAbExperimentEntity entity, EvalDatasetSampleEntity sample,
                               List<VariantOutcome> outcomes) {
        EvalAbRunResultEntity row = new EvalAbRunResultEntity();
        row.setExperimentId(entity.getId());
        row.setInputText(sample.getInputText() == null ? "" : sample.getInputText());

        ArrayNode treatmentOutputs = JSON.createArrayNode();
        ArrayNode treatmentScores = JSON.createArrayNode();
        ArrayNode traceIds = JSON.createArrayNode();
        ArrayNode promptVersionsUsed = JSON.createArrayNode();
        ObjectNode controlScores = null;

        for (VariantOutcome outcome : outcomes) {
            ObjectNode scoreNode = toScoreNode(outcome);
            if ("CONTROL".equals(outcome.spec().key())) {
                row.setControlOutput(outcome.output() == null ? "" : outcome.output());
                controlScores = scoreNode;
            } else {
                ObjectNode outputNode = JSON.createObjectNode();
                outputNode.put("key", outcome.spec().key());
                outputNode.put("output", outcome.output() == null ? "" : outcome.output());
                treatmentOutputs.add(outputNode);
                treatmentScores.add(scoreNode);
            }
            if (outcome.traceId() != null) {
                traceIds.add(outcome.traceId());
            }
            ObjectNode versionNode = JSON.createObjectNode();
            versionNode.put("key", outcome.spec().key());
            if (outcome.promptVersion() != null) {
                versionNode.put("promptVersionId", outcome.promptVersion().getId());
                versionNode.put("promptKey", outcome.promptVersion().getPromptKey());
                versionNode.put("versionLabel", outcome.promptVersion().getVersionLabel());
            } else {
                versionNode.putNull("promptVersionId");
            }
            promptVersionsUsed.add(versionNode);
        }

        row.setControlScores(controlScores == null ? "{}" : controlScores.toString());
        row.setTreatmentOutputs(treatmentOutputs.toString());
        row.setTreatmentScores(treatmentScores.toString());
        row.setLangfuseTraceIds(traceIds.toString());
        row.setPromptVersionsUsed(promptVersionsUsed.toString());
        resultMapper.insert(row);
    }

    private ObjectNode toScoreNode(VariantOutcome outcome) {
        ObjectNode node = JSON.createObjectNode();
        node.put("key", outcome.spec().key());
        node.put("group", outcome.spec().group());
        node.put("targetId", outcome.spec().targetId());
        if (outcome.weightedScore() == null) {
            node.putNull("weightedScore");
        } else {
            node.put("weightedScore", outcome.weightedScore());
        }
        node.put("success", outcome.success());
        if (outcome.errorMessage() == null) {
            node.putNull("errorMessage");
        } else {
            node.put("errorMessage", outcome.errorMessage());
        }
        node.put("durationMs", outcome.durationMs());
        if (outcome.tokensIn() == null) {
            node.putNull("tokensIn");
        } else {
            node.put("tokensIn", outcome.tokensIn());
        }
        if (outcome.tokensOut() == null) {
            node.putNull("tokensOut");
        } else {
            node.put("tokensOut", outcome.tokensOut());
        }
        if (outcome.traceId() == null) {
            node.putNull("traceId");
        } else {
            node.put("traceId", outcome.traceId());
        }
        try {
            node.set("evaluators", JSON.readTree(
                    outcome.evaluatorScoresJson() == null ? "[]" : outcome.evaluatorScoresJson()));
        } catch (Exception e) {
            node.set("evaluators", JSON.createArrayNode());
        }
        return node;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) return null;
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}

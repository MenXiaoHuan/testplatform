package com.example.platform.evaluation.abtest;

import com.example.platform.common.BusinessException;
import com.example.platform.evaluation.common.ABExperimentStatus;
import com.example.platform.evaluation.common.EvaluationErrorCode;
import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.dataset.EvalDatasetEntity;
import com.example.platform.evaluation.dataset.EvalDatasetMapper;
import com.example.platform.evaluation.dataset.EvalDatasetSampleMapper;
import com.example.platform.evaluation.offline.OfflineEvaluatorService;
import com.example.platform.evaluation.prompt.EvalPromptVersionEntity;
import com.example.platform.evaluation.prompt.EvalPromptVersionMapper;
import com.example.platform.evaluation.target.EvalTargetEntity;
import com.example.platform.evaluation.target.EvalTargetMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A/B 实验配置与结果查询服务。
 *
 * <p>实验采用「配对设计」：同一条评测集用例同时跑对照组与各实验组，
 * 因此可以做配对 t 检验，判断实验组相对对照组的差异是否显著。
 *
 * <p>变体定义：
 * <ul>
 *   <li>对照组 = control_target_id + control_prompt_version_id（版本可为空，表示沿用目标自身提示词）</li>
 *   <li>实验组 = treatment_target_ids[i] + treatment_prompt_version_ids[i]，下标一一对应</li>
 * </ul>
 */
@Service
public class AbExperimentService {

    private static final Logger log = LoggerFactory.getLogger(AbExperimentService.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 单个实验最多 4 个实验组，避免并发调用把目标打满。 */
    public static final int MAX_TREATMENTS = 4;
    /** 显著性水平。 */
    public static final double DEFAULT_ALPHA = 0.05;

    private final EvalAbExperimentMapper experimentMapper;
    private final EvalAbRunResultMapper resultMapper;
    private final EvalTargetMapper targetMapper;
    private final EvalPromptVersionMapper promptVersionMapper;
    private final EvalDatasetMapper datasetMapper;
    private final EvalDatasetSampleMapper sampleMapper;
    private final OfflineEvaluatorService evaluatorService;

    public AbExperimentService(EvalAbExperimentMapper experimentMapper,
                               EvalAbRunResultMapper resultMapper,
                               EvalTargetMapper targetMapper,
                               EvalPromptVersionMapper promptVersionMapper,
                               EvalDatasetMapper datasetMapper,
                               EvalDatasetSampleMapper sampleMapper,
                               OfflineEvaluatorService evaluatorService) {
        this.experimentMapper = experimentMapper;
        this.resultMapper = resultMapper;
        this.targetMapper = targetMapper;
        this.promptVersionMapper = promptVersionMapper;
        this.datasetMapper = datasetMapper;
        this.sampleMapper = sampleMapper;
        this.evaluatorService = evaluatorService;
    }

    /** 新建 / 编辑实验的请求体。 */
    public record ExperimentRequest(
            Long spaceId,
            String name,
            String hypothesis,
            Long controlTargetId,
            Long controlPromptVersionId,
            List<Long> treatmentTargetIds,
            List<Long> treatmentPromptVersionIds,
            Long datasetId,
            String evaluatorConfigs) {}

    /** 解析后的变体（对照组 + 实验组）。 */
    public record VariantSpec(String key, String group, Long targetId, Long promptVersionId) {}

    /** 变体展示信息（补齐目标名与提示词版本号）。 */
    public record VariantView(
            String key,
            String group,
            Long targetId,
            String targetName,
            Long promptVersionId,
            String promptKey,
            String promptVersionLabel) {}

    /** 实验详情。 */
    public record ExperimentDetail(
            EvalAbExperimentEntity experiment,
            List<VariantView> variants,
            String datasetName,
            int totalSamples,
            long resultCount,
            String evaluatorConfigs) {}

    /** 单条用例中某个变体的执行结果。 */
    public record VariantOutcomeView(
            String key,
            String group,
            Long targetId,
            String targetName,
            Long promptVersionId,
            String promptVersionLabel,
            String output,
            Double weightedScore,
            boolean success,
            String errorMessage,
            Long durationMs,
            Long tokensIn,
            Long tokensOut,
            String traceId,
            List<Map<String, Object>> evaluatorScores) {}

    /** 单条用例的完整结果。 */
    public record SampleResultView(Long id, String inputText, String createdAt, List<VariantOutcomeView> variants) {}

    /** 单个变体的统计。 */
    public record VariantStat(
            String key,
            String group,
            Long targetId,
            String targetName,
            Long promptVersionId,
            String promptVersionLabel,
            int sampleCount,
            int scoredCount,
            double meanScore,
            double stdDevScore,
            double successRate,
            double avgDurationMs,
            long totalTokens) {}

    /** 实验组 vs 对照组的显著性检验结果。 */
    public record Comparison(
            String treatmentKey,
            String controlKey,
            int pairedCount,
            double meanDifference,
            double stdDevDifference,
            double tStatistic,
            int degreesOfFreedom,
            double pValue,
            double ciLower,
            double ciUpper,
            double cohenDz,
            boolean significant,
            String winner) {}

    /** 实验分析结果。 */
    public record Analysis(
            Long experimentId,
            String status,
            int sampleCount,
            double alpha,
            List<VariantStat> variants,
            List<Comparison> comparisons) {}

    // ================= CRUD =================

    public List<EvalAbExperimentEntity> list(Long spaceId) {
        return experimentMapper.listBySpace(spaceId);
    }

    /** 列表页展示用：逐条补齐变体、评测集与已产出结果条数。 */
    public List<ExperimentDetail> listDetails(Long spaceId) {
        return list(spaceId).stream().map(entity -> detail(entity.getId(), spaceId)).toList();
    }

    public EvalAbExperimentEntity get(Long id, Long spaceId) {
        EvalAbExperimentEntity entity = experimentMapper.findById(id)
                .orElseThrow(() -> new BusinessException(
                        EvaluationErrorCode.BAD_REQUEST, "实验 id=" + id + " 不存在"));
        if (!entity.getSpaceId().equals(spaceId)) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "跨 Space 访问被拒绝");
        }
        return entity;
    }

    public EvalAbExperimentEntity create(ExperimentRequest req) {
        EvalAbExperimentEntity entity = new EvalAbExperimentEntity();
        entity.setSpaceId(req.spaceId());
        applyRequest(entity, req);
        requireUniqueName(entity.getSpaceId(), entity.getName(), null);
        entity.setStatus(ABExperimentStatus.DRAFT.name());
        entity.setTrafficPercentage(50);
        experimentMapper.insert(entity);
        return experimentMapper.findById(entity.getId()).orElse(entity);
    }

    public EvalAbExperimentEntity update(Long id, Long spaceId, ExperimentRequest req) {
        EvalAbExperimentEntity entity = get(id, spaceId);
        if (ABExperimentStatus.RUNNING.name().equals(entity.getStatus())) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "实验执行中，请先终止后再编辑");
        }
        applyRequest(entity, req);
        requireUniqueName(spaceId, entity.getName(), id);
        experimentMapper.updateConfig(entity);
        return experimentMapper.findById(id).orElse(entity);
    }

    public void delete(Long id, Long spaceId) {
        EvalAbExperimentEntity entity = get(id, spaceId);
        if (ABExperimentStatus.RUNNING.name().equals(entity.getStatus())) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "实验执行中，请先终止后再删除");
        }
        resultMapper.deleteByExperiment(id);
        experimentMapper.deleteById(id);
    }

    public ExperimentDetail detail(Long id, Long spaceId) {
        EvalAbExperimentEntity entity = get(id, spaceId);
        List<VariantSpec> specs = resolveVariants(entity);
        EvalDatasetEntity dataset = entity.getDatasetId() == null ? null
                : datasetMapper.findById(entity.getDatasetId()).orElse(null);
        int totalSamples = entity.getDatasetId() == null ? 0
                : sampleMapper.countByDataset(entity.getDatasetId());
        return new ExperimentDetail(
                entity,
                specs.stream().map(this::toVariantView).toList(),
                dataset != null ? dataset.getName() : null,
                totalSamples,
                resultMapper.countByExperiment(id),
                extractEvaluatorConfigs(entity.getCoreMetrics()));
    }

    // ================= 校验与解析 =================

    /** 校验实验配置（新建 / 编辑 / 启动前都会调用）。 */
    public void validate(EvalAbExperimentEntity entity) {
        if (entity.getSpaceId() == null) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "spaceId 不能为空");
        }
        if (entity.getName() == null || entity.getName().isBlank()) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "实验名称不能为空");
        }
        if (entity.getName().length() > 256) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "实验名称不能超过 256 字符");
        }
        if (entity.getHypothesis() != null && entity.getHypothesis().length() > 512) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "实验假设不能超过 512 字符");
        }

        List<VariantSpec> variants = resolveVariants(entity);
        for (VariantSpec spec : variants) {
            EvalTargetEntity target = requireTarget(entity.getSpaceId(), spec.targetId(), spec.key());
            if (spec.promptVersionId() != null) {
                if (TargetType.BUILTIN_AGENT.name().equalsIgnoreCase(target.getTargetType())) {
                    throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                            "内置 Agent 不支持强制注入提示词版本：" + target.getName());
                }
                requirePromptVersion(entity.getSpaceId(), spec.promptVersionId(), spec.key());
            }
        }

        if (entity.getDatasetId() == null) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "请选择评测集");
        }
        EvalDatasetEntity dataset = datasetMapper.findById(entity.getDatasetId())
                .orElseThrow(() -> new BusinessException(
                        EvaluationErrorCode.DATASET_NOT_FOUND, "评测集不存在"));
        if (!dataset.getSpaceId().equals(entity.getSpaceId())) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "评测集不属于当前空间");
        }
        if (sampleMapper.countByDataset(entity.getDatasetId()) <= 0) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "评测集没有任何用例");
        }

        if (parseEvaluatorSpecs(entity).isEmpty()) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "请至少配置一个评分器，否则无法做显著性检验");
        }
    }

    /** 解析对照组与实验组定义。 */
    public List<VariantSpec> resolveVariants(EvalAbExperimentEntity entity) {
        List<VariantSpec> variants = new ArrayList<>();
        if (entity.getControlTargetId() == null) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "请选择对照组 Agent");
        }
        variants.add(new VariantSpec("CONTROL", "CONTROL",
                entity.getControlTargetId(), entity.getControlPromptVersionId()));

        List<Long> targetIds = readIdArray(entity.getTreatmentTargetIds(), "treatmentTargetIds");
        List<Long> versionIds = readIdArray(entity.getTreatmentPromptVersionIds(), "treatmentPromptVersionIds");
        if (targetIds.isEmpty()) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "请至少配置一个实验组");
        }
        if (targetIds.size() > MAX_TREATMENTS) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                    "实验组最多 " + MAX_TREATMENTS + " 个");
        }
        for (int i = 0; i < targetIds.size(); i++) {
            Long versionId = i < versionIds.size() ? versionIds.get(i) : null;
            variants.add(new VariantSpec("TREATMENT_" + (i + 1), "TREATMENT", targetIds.get(i), versionId));
        }
        return variants;
    }

    /** 解析实验配置的评分器列表。 */
    public List<OfflineEvaluatorService.EvaluatorSpec> parseEvaluatorSpecs(EvalAbExperimentEntity entity) {
        return evaluatorService.parseSpecs(extractEvaluatorConfigs(entity.getCoreMetrics()));
    }

    /** core_metrics 存的是 {"evaluators":[...]}；兼容直接存数组的历史数据。 */
    public static String extractEvaluatorConfigs(String coreMetrics) {
        if (coreMetrics == null || coreMetrics.isBlank()) return "[]";
        try {
            JsonNode root = JSON.readTree(coreMetrics);
            if (root.isArray()) return coreMetrics;
            JsonNode evaluators = root.path("evaluators");
            return evaluators.isArray() ? JSON.writeValueAsString(evaluators) : "[]";
        } catch (Exception e) {
            log.warn("core_metrics 解析失败: {}", e.getMessage());
            return "[]";
        }
    }

    public EvalTargetEntity requireTarget(Long spaceId, Long targetId, String variantKey) {
        EvalTargetEntity target = targetMapper.findById(targetId)
                .orElseThrow(() -> new BusinessException(
                        EvaluationErrorCode.TARGET_NOT_FOUND, "变体 " + variantKey + " 的 Agent 不存在"));
        if (!target.getSpaceId().equals(spaceId)) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "Agent 不属于当前空间");
        }
        if (target.getStatus() != null && !"ACTIVE".equalsIgnoreCase(target.getStatus())) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                    "Agent「" + target.getName() + "」已停用，无法参与实验");
        }
        return target;
    }

    public EvalPromptVersionEntity requirePromptVersion(Long spaceId, Long versionId, String variantKey) {
        EvalPromptVersionEntity version = promptVersionMapper.findById(versionId)
                .orElseThrow(() -> new BusinessException(
                        EvaluationErrorCode.PROMPT_NOT_FOUND, "变体 " + variantKey + " 的提示词版本不存在"));
        if (!version.getSpaceId().equals(spaceId)) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "提示词版本不属于当前空间");
        }
        return version;
    }

    public EvalAbExperimentMapper experimentMapper() {
        return experimentMapper;
    }

    public EvalAbRunResultMapper resultMapper() {
        return resultMapper;
    }

    // ================= 结果与显著性分析 =================

    /** 逐样本结果（对照组 + 实验组输出、得分与 Trace）。 */
    public List<SampleResultView> results(Long id, Long spaceId) {
        EvalAbExperimentEntity entity = get(id, spaceId);
        List<VariantSpec> specs = resolveVariants(entity);
        Map<String, VariantView> views = new LinkedHashMap<>();
        for (VariantSpec spec : specs) {
            views.put(spec.key(), toVariantView(spec));
        }

        List<SampleResultView> results = new ArrayList<>();
        for (EvalAbRunResultEntity row : resultMapper.listByExperiment(id)) {
            Map<String, JsonNode> scoreNodes = readVariantNodes(row.getControlScores(), row.getTreatmentScores());
            Map<String, String> outputs = readOutputs(row.getControlOutput(), row.getTreatmentOutputs());
            List<VariantOutcomeView> variants = new ArrayList<>();
            for (VariantSpec spec : specs) {
                VariantView view = views.get(spec.key());
                JsonNode score = scoreNodes.get(spec.key());
                variants.add(new VariantOutcomeView(
                        spec.key(),
                        spec.group(),
                        view.targetId(),
                        view.targetName(),
                        view.promptVersionId(),
                        view.promptVersionLabel(),
                        outputs.get(spec.key()),
                        readDouble(score, "weightedScore"),
                        score != null && score.path("success").asBoolean(false),
                        readText(score, "errorMessage"),
                        readLong(score, "durationMs"),
                        readLong(score, "tokensIn"),
                        readLong(score, "tokensOut"),
                        readText(score, "traceId"),
                        readEvaluatorScores(score)));
            }
            results.add(new SampleResultView(
                    row.getId(),
                    row.getInputText(),
                    row.getCreatedAt() != null ? row.getCreatedAt().toString() : null,
                    variants));
        }
        return results;
    }

    /** 变体统计 + 实验组对对照组的配对 t 检验。 */
    public Analysis analysis(Long id, Long spaceId) {
        EvalAbExperimentEntity entity = get(id, spaceId);
        List<VariantSpec> specs = resolveVariants(entity);
        List<EvalAbRunResultEntity> rows = resultMapper.listByExperiment(id);

        Map<String, List<Double>> scores = new LinkedHashMap<>();
        Map<String, List<Double>> pairedControlScores = new LinkedHashMap<>();
        Map<String, List<Double>> pairedTreatmentScores = new LinkedHashMap<>();
        Map<String, Integer> sampleCounts = new LinkedHashMap<>();
        Map<String, Integer> successCounts = new LinkedHashMap<>();
        Map<String, Long> durationSums = new LinkedHashMap<>();
        Map<String, Long> durationCounts = new LinkedHashMap<>();
        Map<String, Long> tokenSums = new LinkedHashMap<>();
        for (VariantSpec spec : specs) {
            scores.put(spec.key(), new ArrayList<>());
            pairedControlScores.put(spec.key(), new ArrayList<>());
            pairedTreatmentScores.put(spec.key(), new ArrayList<>());
            sampleCounts.put(spec.key(), 0);
            successCounts.put(spec.key(), 0);
            durationSums.put(spec.key(), 0L);
            durationCounts.put(spec.key(), 0L);
            tokenSums.put(spec.key(), 0L);
        }

        for (EvalAbRunResultEntity row : rows) {
            Map<String, JsonNode> scoreNodes = readVariantNodes(row.getControlScores(), row.getTreatmentScores());
            Double controlScore = readDouble(scoreNodes.get("CONTROL"), "weightedScore");
            for (VariantSpec spec : specs) {
                JsonNode node = scoreNodes.get(spec.key());
                if (node == null) continue;
                sampleCounts.merge(spec.key(), 1, Integer::sum);
                if (node.path("success").asBoolean(false)) {
                    successCounts.merge(spec.key(), 1, Integer::sum);
                }
                Long duration = readLong(node, "durationMs");
                if (duration != null) {
                    durationSums.merge(spec.key(), duration, Long::sum);
                    durationCounts.merge(spec.key(), 1L, Long::sum);
                }
                Long tokensIn = readLong(node, "tokensIn");
                Long tokensOut = readLong(node, "tokensOut");
                tokenSums.merge(spec.key(), (tokensIn != null ? tokensIn : 0L) + (tokensOut != null ? tokensOut : 0L),
                        Long::sum);

                Double score = readDouble(node, "weightedScore");
                if (score != null) {
                    scores.get(spec.key()).add(score);
                    if (!"CONTROL".equals(spec.key()) && controlScore != null) {
                        pairedControlScores.get(spec.key()).add(controlScore);
                        pairedTreatmentScores.get(spec.key()).add(score);
                    }
                }
            }
        }

        List<VariantStat> variantStats = new ArrayList<>();
        for (VariantSpec spec : specs) {
            VariantView view = toVariantView(spec);
            List<Double> variantScores = scores.get(spec.key());
            double[] values = variantScores.stream().mapToDouble(Double::doubleValue).toArray();
            int samples = sampleCounts.get(spec.key());
            long durationCount = durationCounts.get(spec.key());
            variantStats.add(new VariantStat(
                    spec.key(),
                    spec.group(),
                    view.targetId(),
                    view.targetName(),
                    view.promptVersionId(),
                    view.promptVersionLabel(),
                    samples,
                    values.length,
                    round(AbStatistics.mean(values)),
                    round(AbStatistics.stdDev(values)),
                    samples == 0 ? 0 : round(100.0 * successCounts.get(spec.key()) / samples),
                    durationCount == 0 ? 0 : round((double) durationSums.get(spec.key()) / durationCount),
                    tokenSums.get(spec.key())));
        }

        List<Comparison> comparisons = new ArrayList<>();
        for (VariantSpec spec : specs) {
            if ("CONTROL".equals(spec.key())) continue;
            double[] control = pairedControlScores.get(spec.key()).stream().mapToDouble(Double::doubleValue).toArray();
            double[] treatment = pairedTreatmentScores.get(spec.key()).stream().mapToDouble(Double::doubleValue).toArray();
            AbStatistics.PairedTTestResult test = AbStatistics.pairedTTest(treatment, control, DEFAULT_ALPHA);
            boolean significant = test.significant(DEFAULT_ALPHA);
            String winner = !significant ? "NONE"
                    : (test.meanDifference() > 0 ? spec.key() : "CONTROL");
            comparisons.add(new Comparison(
                    spec.key(),
                    "CONTROL",
                    test.pairedCount(),
                    round(test.meanDifference()),
                    round(test.stdDevDifference()),
                    round(test.tStatistic()),
                    test.degreesOfFreedom(),
                    round(test.pValue()),
                    round(test.ciLower()),
                    round(test.ciUpper()),
                    round(test.cohenDz()),
                    significant,
                    winner));
        }

        return new Analysis(entity.getId(), entity.getStatus(), rows.size(), DEFAULT_ALPHA, variantStats, comparisons);
    }

    // ================= 内部工具 =================

    private void applyRequest(EvalAbExperimentEntity entity, ExperimentRequest req) {
        entity.setName(req.name() == null ? null : req.name().trim());
        entity.setHypothesis(req.hypothesis() == null || req.hypothesis().isBlank()
                ? null : req.hypothesis().trim());
        entity.setControlTargetId(req.controlTargetId());
        entity.setControlPromptVersionId(req.controlPromptVersionId());

        List<Long> targetIds = req.treatmentTargetIds() == null ? List.of()
                : req.treatmentTargetIds().stream().filter(Objects::nonNull).distinct().toList();
        List<Long> versionIds = req.treatmentPromptVersionIds() == null ? List.of()
                : req.treatmentPromptVersionIds().stream().map(id -> id == null ? null : id).toList();
        // 版本列表允许用 null 占位，保持与实验组下标一一对应
        List<Long> alignedVersions = new ArrayList<>();
        for (int i = 0; i < targetIds.size(); i++) {
            alignedVersions.add(i < versionIds.size() ? versionIds.get(i) : null);
        }
        entity.setTreatmentTargetIds(writeJson(targetIds.stream().filter(Objects::nonNull).toList()));
        entity.setTreatmentPromptVersionIds(writeJson(alignedVersions));
        entity.setDatasetId(req.datasetId());
        entity.setCoreMetrics(writeJson(Map.of("evaluators", readEvaluatorArray(req.evaluatorConfigs()))));

        validate(entity);
    }

    /** 名称在空间内唯一（uk_eval_ab_space_name）；提前拦截以便给出可读提示。 */
    private void requireUniqueName(Long spaceId, String name, Long selfId) {
        if (experimentMapper.countBySpaceAndName(spaceId, name) == 0) return;
        if (selfId != null) {
            EvalAbExperimentEntity existing = experimentMapper.findById(selfId).orElse(null);
            if (existing != null && name.equals(existing.getName())) return;
        }
        throw new BusinessException("CONFLICT", "当前空间下已存在同名实验：" + name);
    }

    private JsonNode readEvaluatorArray(String evaluatorConfigs) {        if (evaluatorConfigs == null || evaluatorConfigs.isBlank()) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "请至少配置一个评分器");
        }
        try {
            JsonNode node = JSON.readTree(evaluatorConfigs);
            if (!node.isArray() || node.isEmpty()) {
                throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "评分器配置必须是非空 JSON 数组");
            }
            return node;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                    "评分器配置不是合法 JSON: " + e.getMessage());
        }
    }

    private static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "配置序列化失败: " + e.getMessage());
        }
    }

    private static List<Long> readIdArray(String json, String field) {
        if (json == null || json.isBlank()) return List.of();
        try {
            JsonNode node = JSON.readTree(json);
            if (!node.isArray()) {
                throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, field + " 必须是 JSON 数组");
            }
            List<Long> ids = new ArrayList<>();
            for (JsonNode item : node) {
                if (item.isNull()) {
                    ids.add(null);
                } else if (item.isNumber()) {
                    ids.add(item.asLong());
                } else {
                    throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, field + " 只能包含数字或 null");
                }
            }
            return ids;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                    field + " 不是合法 JSON: " + e.getMessage());
        }
    }

    private VariantView toVariantView(VariantSpec spec) {
        EvalTargetEntity target = targetMapper.findById(spec.targetId()).orElse(null);
        EvalPromptVersionEntity version = spec.promptVersionId() == null ? null
                : promptVersionMapper.findById(spec.promptVersionId()).orElse(null);
        return new VariantView(
                spec.key(),
                spec.group(),
                spec.targetId(),
                target != null ? target.getName() : "#" + spec.targetId(),
                spec.promptVersionId(),
                version != null ? version.getPromptKey() : null,
                version != null ? version.getVersionLabel() : null);
    }

    /** 把 control_scores（对象）与 treatment_scores（数组）统一成 key → node。 */
    private static Map<String, JsonNode> readVariantNodes(String controlScores, String treatmentScores) {
        Map<String, JsonNode> nodes = new LinkedHashMap<>();
        readVariantNode(controlScores, nodes);
        readVariantNode(treatmentScores, nodes);
        return nodes;
    }

    private static void readVariantNode(String json, Map<String, JsonNode> nodes) {
        if (json == null || json.isBlank()) return;
        try {
            JsonNode root = JSON.readTree(json);
            if (root.isArray()) {
                for (JsonNode item : root) {
                    String key = item.path("key").asText("");
                    if (!key.isBlank()) nodes.put(key, item);
                }
            } else if (root.isObject()) {
                String key = root.path("key").asText("CONTROL");
                nodes.put(key.isBlank() ? "CONTROL" : key, root);
            }
        } catch (Exception e) {
            log.warn("A/B 结果评分解析失败: {}", e.getMessage());
        }
    }

    private static Map<String, String> readOutputs(String controlOutput, String treatmentOutputs) {
        Map<String, String> outputs = new LinkedHashMap<>();
        outputs.put("CONTROL", controlOutput);
        if (treatmentOutputs == null || treatmentOutputs.isBlank()) return outputs;
        try {
            JsonNode root = JSON.readTree(treatmentOutputs);
            if (root.isArray()) {
                for (JsonNode item : root) {
                    String key = item.path("key").asText("");
                    if (!key.isBlank()) outputs.put(key, item.path("output").asText(""));
                }
            }
        } catch (Exception e) {
            log.warn("A/B 结果输出解析失败: {}", e.getMessage());
        }
        return outputs;
    }

    private static List<Map<String, Object>> readEvaluatorScores(JsonNode node) {
        if (node == null) return List.of();
        JsonNode evaluators = node.path("evaluators");
        if (!evaluators.isArray()) return List.of();
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonNode item : evaluators) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> converted = JSON.convertValue(item, Map.class);
                list.add(converted);
            } catch (Exception ignored) {
                // 单条评分明细转换失败不影响整体展示
            }
        }
        return list;
    }

    private static Double readDouble(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode value = node.path(field);
        return value.isNumber() ? value.asDouble() : null;
    }

    private static Long readLong(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode value = node.path(field);
        return value.isNumber() ? value.asLong() : null;
    }

    private static String readText(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

    private static double round(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return 0;
        return Math.round(value * 1000.0) / 1000.0;
    }
}

package com.example.platform.evaluation.target;

import com.example.platform.auth.context.AuthContextHolder;
import com.example.platform.common.ApiResponse;
import com.example.platform.common.BusinessException;
import com.example.platform.evaluation.common.EvaluationErrorCode;
import com.example.platform.evaluation.common.TargetType;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * EvalTarget REST Controller —— 被评目标 CRUD + 健康检查。
 *
 * <p>创建/更新时会做：类型合法性、该类型必填字段、重名冲突、HTTP endpoint SSRF 校验。
 */
@RestController
@RequestMapping("/api/evaluation/targets")
public class TargetController {

    private final EvalTargetMapper mapper;
    private final TargetResolver resolver;
    private final SsrfValidator ssrfValidator;
    private final BuiltinAgentRegistry builtinAgentRegistry;

    public TargetController(EvalTargetMapper mapper,
                            TargetResolver resolver,
                            SsrfValidator ssrfValidator,
                            BuiltinAgentRegistry builtinAgentRegistry) {
        this.mapper = mapper;
        this.resolver = resolver;
        this.ssrfValidator = ssrfValidator;
        this.builtinAgentRegistry = builtinAgentRegistry;
    }

    @PostMapping
    public ApiResponse<EvalTargetEntity> create(@RequestBody EvalTargetEntity entity) {
        validate(entity, null);
        requireSuperAdminIfBuiltin(entity.getTargetType());
        mapper.insert(entity);
        return ApiResponse.ok(mapper.findById(entity.getId()).orElse(entity));
    }

    @GetMapping
    public ApiResponse<List<EvalTargetEntity>> list(@RequestParam Long spaceId) {
        List<EvalTargetEntity> targets = mapper.listBySpace(spaceId);
        if (isSuperAdmin()) {
            return ApiResponse.ok(targets);
        }
        return ApiResponse.ok(targets.stream()
                .filter(target -> !TargetType.BUILTIN_AGENT.name().equalsIgnoreCase(target.getTargetType()))
                .toList());
    }

    @GetMapping("/{id}")
    public ApiResponse<EvalTargetEntity> get(@PathVariable Long id) {
        EvalTargetEntity target = mapper.findById(id)
                .orElseThrow(() -> new BusinessException(
                        EvaluationErrorCode.TARGET_NOT_FOUND, "Target id=" + id + " 不存在"));
        requireSuperAdminIfBuiltin(target.getTargetType());
        return ApiResponse.ok(target);
    }

    @PutMapping("/{id}")
    public ApiResponse<EvalTargetEntity> update(@PathVariable Long id, @RequestBody EvalTargetEntity entity) {
        validate(entity, id);
        EvalTargetEntity old = mapper.findById(id)
                .orElseThrow(() -> new BusinessException(
                        EvaluationErrorCode.TARGET_NOT_FOUND, "Target id=" + id + " 不存在"));
        requireSuperAdminIfBuiltin(old.getTargetType());
        requireSuperAdminIfBuiltin(entity.getTargetType());
        entity.setId(id);
        mapper.update(entity);
        return ApiResponse.ok(mapper.findById(id).orElse(entity));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        mapper.findById(id).ifPresent(target -> requireSuperAdminIfBuiltin(target.getTargetType()));
        mapper.deleteById(id);
        return ApiResponse.ok(null);
    }

    /** 健康检查 —— 用对应 Adapter 做一次 probe（读取真实 runtime_options）。 */
    @PostMapping("/{id}/health-check")
    public ApiResponse<HealthCheckResult> healthCheck(@PathVariable Long id) {
        mapper.findById(id).ifPresent(target -> requireSuperAdminIfBuiltin(target.getTargetType()));
        var resolved = resolver.resolve(id);
        return ApiResponse.ok(resolved.adapter().healthCheck(resolved.config()));
    }

    /** 是否为平台超管（无登录上下文时视为否）。 */
    private boolean isSuperAdmin() {
        var context = AuthContextHolder.get();
        return context != null && context.superAdmin();
    }

    private void requireSuperAdminIfBuiltin(String targetType) {
        if (TargetType.BUILTIN_AGENT.name().equalsIgnoreCase(targetType) && !isSuperAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "super admin required");
        }
    }

    // ================= 校验 =================

    private void validate(EvalTargetEntity entity, Long existingId) {
        if (entity.getSpaceId() == null) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "spaceId 不能为空");
        }
        if (entity.getName() == null || entity.getName().isBlank()) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "目标名称不能为空");
        }
        entity.setName(entity.getName().trim());
        if (entity.getName().length() > 256) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "目标名称不能超过 256 字符");
        }

        TargetType type = TargetResolver.parseType(entity.getTargetType());
        entity.setTargetType(type.name());

        Map<String, Object> adapterConfig =
                TargetResolver.parseJsonObject(entity.getAdapterConfig(), "adapterConfig");
        validateAdapterConfig(type, adapterConfig);

        // 规范化入库内容
        entity.setAdapterConfig(TargetResolver.writeJson(adapterConfig));

        Map<String, Object> runtime = TargetResolver.parseJsonObject(entity.getRuntimeOptions(), "runtimeOptions");
        entity.setRuntimeOptions(runtime.isEmpty() ? "{}" : TargetResolver.writeJson(runtime));

        Map<String, Object> langfuse = TargetResolver.parseJsonObject(entity.getLangfuseTracing(), "langfuseTracing");
        if (langfuse.isEmpty()) {
            langfuse = Map.of("enabled", false);
        }
        entity.setLangfuseTracing(TargetResolver.writeJson(langfuse));

        if (entity.getStatus() == null || entity.getStatus().isBlank()) {
            entity.setStatus("ACTIVE");
        }
        entity.setStatus(entity.getStatus().trim().toUpperCase());

        // 名称唯一（(space_id, name) 唯一索引 → 转成 409 而不是 500）
        if (existingId == null) {
            if (mapper.countBySpaceAndName(entity.getSpaceId(), entity.getName()) > 0) {
                throw new BusinessException("CONFLICT",
                        "当前空间下已存在同名目标：" + entity.getName());
            }
        } else {
            EvalTargetEntity old = mapper.findById(existingId)
                    .orElseThrow(() -> new BusinessException(
                            EvaluationErrorCode.TARGET_NOT_FOUND, "Target id=" + existingId + " 不存在"));
            if (!old.getSpaceId().equals(entity.getSpaceId())) {
                throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "不允许修改目标的 spaceId");
            }
            if (!old.getName().equals(entity.getName())
                    && mapper.countBySpaceAndName(entity.getSpaceId(), entity.getName()) > 0) {
                throw new BusinessException("CONFLICT",
                        "当前空间下已存在同名目标：" + entity.getName());
            }
        }
    }

    private void validateAdapterConfig(TargetType type, Map<String, Object> cfg) {
        switch (type) {
            case LLM_API -> {
                requireText(cfg, "baseUrl");
                requireText(cfg, "model");
                requireText(cfg, "apiKey");
            }
            case HTTP_AGENT -> {
                // Endpoint 可选：为空表示仅通过 Langfuse SDK 接收在线 Trace，不参与离线主动调用
                Object value = cfg.get("endpoint");
                String endpoint = value == null ? "" : value.toString().trim();
                if (!endpoint.isEmpty()) {
                    // 创建阶段就做 SSRF 前置校验，避免存进去一个必然失败的配置
                    ssrfValidator.validate(endpoint);
                }
            }
            case BUILTIN_AGENT -> {
                // 内置 Agent：agentKey 缺省为 assistant，且必须是已注册的 Provider
                Object rawKey = cfg.get("agentKey");
                String agentKey = rawKey != null && !rawKey.toString().isBlank()
                        ? rawKey.toString().trim() : "assistant";
                cfg.put("agentKey", agentKey);
                if (builtinAgentRegistry.find(agentKey).isEmpty()) {
                    throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                            "未知的内置 Agent：" + agentKey);
                }
            }
        }
    }

    private static String requireText(Map<String, Object> cfg, String key) {
        Object v = cfg.get(key);
        if (v == null || v.toString().isBlank()) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                    "adapterConfig 缺少必填字段：" + key);
        }
        return v.toString().trim();
    }
}

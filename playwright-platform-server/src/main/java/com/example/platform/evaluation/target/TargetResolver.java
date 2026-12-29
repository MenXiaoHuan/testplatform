package com.example.platform.evaluation.target;

import com.example.platform.common.BusinessException;
import com.example.platform.evaluation.common.EvaluationErrorCode;
import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.config.EvaluationProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 被评目标解析器 —— 把 eval_target 的一行配置，翻译成「Adapter + 运行时配置」。
 *
 * <p>职责：
 * <ol>
 *   <li>按 targetId 读取 eval_target，校验存在性与 ACTIVE 状态</li>
 *   <li>把 adapter_config / runtime_options / langfuse_tracing 三个 JSON 列解析成 Map</li>
 *   <li>应用 runtime_options 中的 timeoutMs / maxRetries（缺省回落到平台配置）</li>
 *   <li>从 {@link TargetAdapterRegistry} 取出对应类型的 Adapter</li>
 * </ol>
 * 这是评测引擎与「目标登记表」之间唯一的接线点。
 */
@Component
public class TargetResolver {

    private static final Logger log = LoggerFactory.getLogger(TargetResolver.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final EvalTargetMapper targetMapper;
    private final TargetAdapterRegistry registry;
    private final EvaluationProperties props;

    public TargetResolver(EvalTargetMapper targetMapper,
                          TargetAdapterRegistry registry,
                          EvaluationProperties props) {
        this.targetMapper = targetMapper;
        this.registry = registry;
        this.props = props;
    }

    /** 解析结果：实体 + Adapter + 可直接传给 invoke 的配置。 */
    public record ResolvedTarget(EvalTargetEntity entity, TargetAdapter adapter, TargetConfig config) {}

    /** 按 targetId 解析；不存在抛 TARGET_NOT_FOUND。 */
    public ResolvedTarget resolve(Long targetId) {
        if (targetId == null) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "targetId 不能为空");
        }
        EvalTargetEntity entity = targetMapper.findById(targetId)
                .orElseThrow(() -> new BusinessException(
                        EvaluationErrorCode.TARGET_NOT_FOUND, "Target id=" + targetId + " 不存在"));
        return resolve(entity);
    }

    /** 解析已加载的实体。 */
    public ResolvedTarget resolve(EvalTargetEntity entity) {
        if (entity == null) {
            throw new BusinessException(EvaluationErrorCode.TARGET_NOT_FOUND, "Target 不存在");
        }
        if (entity.getStatus() != null && !"ACTIVE".equalsIgnoreCase(entity.getStatus())) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                    "Target「" + entity.getName() + "」已停用（status=" + entity.getStatus() + "），无法用于评测");
        }

        TargetType type = parseType(entity.getTargetType());
        Map<String, Object> adapterConfig = parseJsonObject(entity.getAdapterConfig(), "adapterConfig");
        Map<String, Object> runtimeOptions = parseJsonObject(entity.getRuntimeOptions(), "runtimeOptions");
        Map<String, Object> langfuseTracing = parseJsonObject(entity.getLangfuseTracing(), "langfuseTracing");

        long defaultTimeoutMs = props.getOffline().getSampleTimeoutSeconds() * 1000L;
        long timeoutMs = readLong(runtimeOptions, "timeoutMs", defaultTimeoutMs);
        int maxRetries = (int) readLong(runtimeOptions, "maxRetries", props.getOffline().getJudgeMaxRetries());

        TargetConfig config = new TargetConfig(
                entity.getName(),
                entity.getId(),
                type,
                adapterConfig,
                runtimeOptions,
                langfuseTracing,
                timeoutMs > 0 ? timeoutMs : defaultTimeoutMs,
                Math.max(0, maxRetries));

        log.debug("Resolved target id={} name={} type={} timeoutMs={} maxRetries={}",
                entity.getId(), entity.getName(), type, timeoutMs, maxRetries);
        return new ResolvedTarget(entity, registry.get(type), config);
    }

    /** 字符串 targetType → 枚举，非法值转成 400。 */
    public static TargetType parseType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "targetType 不能为空");
        }
        try {
            return TargetType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                    "不支持的 targetType: " + raw + "（可选 LLM_API / HTTP_AGENT / BUILTIN_AGENT）");
        }
    }

    /** 严格解析 JSON 对象：非法/非对象 → 400。空值返回空 Map。 */
    public static Map<String, Object> parseJsonObject(String json, String fieldName) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Object value = JSON.readValue(json, Object.class);
            if (value == null) {
                return Map.of();
            }
            if (!(value instanceof Map<?, ?> raw)) {
                throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, fieldName + " 必须是 JSON 对象");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> cast = (Map<String, Object>) raw;
            return cast;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST,
                    fieldName + " 不是合法 JSON: " + e.getMessage());
        }
    }

    /** 把 Map 写回 JSON 字符串（用于入库前规范化）。 */
    public static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            throw new BusinessException(EvaluationErrorCode.BAD_REQUEST, "配置序列化失败: " + e.getMessage());
        }
    }

    private static long readLong(Map<String, Object> map, String key, long defaultValue) {
        Object v = map.get(key);
        if (v instanceof Number n) {
            return n.longValue();
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }
}

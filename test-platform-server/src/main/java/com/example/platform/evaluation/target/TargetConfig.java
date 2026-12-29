package com.example.platform.evaluation.target;

import com.example.platform.evaluation.common.TargetType;

import java.util.Map;

/** 从 eval_target.adapter_config JSON 解析出的运行时配置。
 *
 * <p>每种类型的具体字段由子类的 static parse 方法处理；这里提供 TargetConfig 作为通用容器。
 */
public record TargetConfig(
        String targetName,
        Long targetId,
        TargetType targetType,
        Map<String, Object> adapterConfig,
        Map<String, Object> runtimeOptions,
        Map<String, Object> langfuseTracing,
        long timeoutMs,
        int maxRetries) {

    public String getString(String key) {
        Object v = adapterConfig.get(key);
        return v != null ? v.toString() : null;
    }

    public String getStringOrDefault(String key, String def) {
        String v = getString(key); return v != null ? v : def;
    }
}

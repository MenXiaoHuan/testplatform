package com.example.platform.evaluation.target;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * C9 环境变量引用解析。配置 JSON 中的敏感字段可以写成 "REF:MY_API_KEY"，
 * 运行时自动替换为 System.getenv("MY_API_KEY")。
 *
 * <p>约定：无前缀的普通字符串视为明文直接返回。
 */
@Component
public class AdapterKeyResolver {

    private static final Pattern REF_PATTERN = Pattern.compile("^REF:([A-Z0-9_]+)$");

    /**
     * 解析配置值。如果 {@code value} 是 "REF:XXX" 格式则返回 System.getenv("XXX")，
     * 否则原样返回（明文）。环境变量缺失时抛 IllegalStateException。
     */
    public String resolve(String value) {
        if (value == null) {
            throw new IllegalArgumentException("ref 不能为 null");
        }
        var m = REF_PATTERN.matcher(value.trim());
        if (!m.matches()) return value;  // 明文
        String envName = m.group(1);
        String envValue = System.getenv(envName);
        if (envValue == null || envValue.isBlank()) {
            throw new IllegalStateException("环境变量 " + envName + " 未配置");
        }
        return envValue;
    }
}

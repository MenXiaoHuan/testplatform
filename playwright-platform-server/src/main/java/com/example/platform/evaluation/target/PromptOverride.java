package com.example.platform.evaluation.target;

/** A/B 实验 Prompt 强制注入 —— 指定 Target 跳过 ACTIVE 版本，使用给定版本。 */
public record PromptOverride(
        String promptKey,
        String versionLabel) {

    public static PromptOverride of(String key, String version) {
        return new PromptOverride(key, version);
    }
}

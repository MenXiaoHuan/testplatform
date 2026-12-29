package com.example.platform.evaluation.target;

import java.util.Map;

/** TargetAdapter.invoke 输出。 */
public record AgentResponse(
        String output,
        Long inputTokens,
        Long outputTokens,
        Long durationMs,
        Map<String, Object> rawMetadata,
        String langfuseTraceId,
        String actualPromptVersionId,
        String actualPromptVersionName,
        boolean success,
        String errorMessage) {

    /** 成功快捷构造。 */
    public static AgentResponse ok(String output, Long inputTokens, Long outputTokens,
                                   Long durationMs, Map<String, Object> rawMetadata) {
        return new AgentResponse(output, inputTokens, outputTokens, durationMs,
                rawMetadata, null, null, null, true, null);
    }

    /** 失败快捷构造。 */
    public static AgentResponse fail(String errorMessage) {
        return new AgentResponse(null, null, null, null, Map.of(),
                null, null, null, false, errorMessage);
    }
}

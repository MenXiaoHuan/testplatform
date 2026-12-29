package com.example.platform.evaluation.target;

import java.util.UUID;

/**
 * 离线评测样本级 Trace 上下文。
 *
 * <p>平台为每个样本生成一个 traceId / sessionId，通过 HTTP 头（traceparent、X-Langfuse-Session-Id）
 * 传给外部 Agent；Agent 侧 SDK 若支持 W3C 上下文传播，就能把内部步骤写进同一条 trace。
 */
public record TraceContext(
        String traceId,
        String sessionId,
        Long runId,
        Integer sampleIndex,
        Long targetId,
        Long spaceId) {

    /** 生成 32 位 hex traceId（W3C trace-id 格式）。 */
    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** 生成 16 位 hex spanId（W3C parent-id 格式）。 */
    public static String newSpanId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}

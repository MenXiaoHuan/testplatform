package com.example.platform.evaluation.target;

import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.exception.TargetInvokeException;

import java.util.Set;

/**
 * 被评目标适配器 —— 评测引擎与具体 Agent/LLM 实现之间的隔离层。
 * 评测引擎只认这个接口，按 target_type 路由到对应实现。
 */
public interface TargetAdapter {

    /** 适配器类型 —— 与 eval_target.target_type 列值对应。 */
    TargetType type();

    /** 执行一次调用。 */
    AgentResponse invoke(
            PromptInput prompt,
            TargetConfig config,
            PromptOverride promptOverride
    ) throws TargetInvokeException;

    /**
     * 带 Trace 上下文的调用。默认忽略上下文，由需要传播 traceparent 的 Adapter 覆写
     * （目前是 HTTP_AGENT；平台-side 埋点由离线编排统一完成）。
     */
    default AgentResponse invoke(
            PromptInput prompt,
            TargetConfig config,
            PromptOverride promptOverride,
            TraceContext traceContext
    ) throws TargetInvokeException {
        return invoke(prompt, config, promptOverride);
    }

    /** 健康检查（创建 Target 时调用）。 */
    HealthCheckResult healthCheck(TargetConfig config);

    /** 能力标签（可选）。 */
    default Set<Capability> capabilities() { return Set.of(); }

    /** 适配器能力标签。 */
    enum Capability {
        SUPPORTS_STREAMING,
        SUPPORTS_JSON_MODE,
        SUPPORTS_TOOLS,
        SUPPORTS_VISION
    }
}

package com.example.platform.evaluation.target;

import com.example.platform.ai.dto.ChatRequest;
import com.example.platform.ai.dto.ChatResponse;
import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.exception.TargetInvokeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * BUILTIN_AGENT Adapter —— 按 {@code adapterConfig.agentKey} 路由到平台内置 Agent Provider。
 *
 * <p>每次调用使用调用方给出的 traceId（离线评测为样本级 trace），Provider 内部把链路写入
 * Langfuse，并将同一个 traceId 通过 {@link AgentResponse#langfuseTraceId()} 返回。
 */
@Component
public class BuiltinAgentAdapter implements TargetAdapter {

    private static final Logger log = LoggerFactory.getLogger(BuiltinAgentAdapter.class);

    private final BuiltinAgentRegistry registry;

    public BuiltinAgentAdapter(BuiltinAgentRegistry registry) {
        this.registry = registry;
    }

    @Override public TargetType type() { return TargetType.BUILTIN_AGENT; }

    @Override
    public AgentResponse invoke(PromptInput prompt, TargetConfig config, PromptOverride promptOverride,
                                TraceContext traceContext) throws TargetInvokeException {
        long startMs = System.currentTimeMillis();
        // 内置 Agent 的系统提示词由平台自身装配，无法按版本强制注入；A/B 实验应在配置阶段就拦截
        if (promptOverride != null) {
            throw new TargetInvokeException("内置 Agent 不支持强制注入提示词版本（promptKey="
                    + promptOverride.promptKey() + ", version=" + promptOverride.versionLabel() + "）");
        }
        try {
            Object rawSpaceId = config.adapterConfig().get("spaceId");
            Long spaceId = rawSpaceId instanceof Number n ? n.longValue() : 0L;

            Object rawAgentKey = config.adapterConfig().get("agentKey");
            String agentKey = rawAgentKey != null && !rawAgentKey.toString().isBlank()
                    ? rawAgentKey.toString().trim() : "assistant";
            BuiltinAgentProvider provider = registry.find(agentKey)
                    .orElseThrow(() -> new TargetInvokeException("未知的内置 Agent: " + agentKey));

            // 把最后一条 user 消息作为 message（简化版）
            String lastUserMessage = prompt.messages().stream()
                    .filter(m -> "user".equalsIgnoreCase(m.role()))
                    .reduce((first, second) -> second)
                    .map(Message::content).orElse("");

            String traceId = traceContext != null && traceContext.traceId() != null
                    ? traceContext.traceId() : UUID.randomUUID().toString().replace("-", "");

            ChatRequest chatRequest = new ChatRequest(
                    UUID.randomUUID().toString(),
                    lastUserMessage,
                    null, null, spaceId, false
            );
            ChatResponse response = provider.chat(chatRequest, traceId);

            long elapsed = System.currentTimeMillis() - startMs;
            String output = response.response() != null ? response.response() : "";
            return new AgentResponse(output, null, null, elapsed,
                    Map.of("sessionId", chatRequest.sessionId(), "agentKey", agentKey),
                    response.traceId(), null, null, true, null);
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - startMs;
            log.warn("BuiltinAgentAdapter invoke failed ({}ms): {}", elapsed, e.getMessage());
            throw (e instanceof TargetInvokeException tie)
                    ? tie
                    : new TargetInvokeException("内置 Agent 调用失败: " + e.getMessage(), e);
        }
    }

    @Override
    public AgentResponse invoke(PromptInput prompt, TargetConfig config, PromptOverride promptOverride)
            throws TargetInvokeException {
        return invoke(prompt, config, promptOverride, null);
    }

    @Override
    public HealthCheckResult healthCheck(TargetConfig config) {
        // 不做真实对话：调用内置 Agent 会写 schedule_event 并消耗 token，
        // 健康检查只确认注册表中有可用 Provider。
        return !registry.list().isEmpty()
                ? HealthCheckResult.reachable(0L)
                : HealthCheckResult.unavailable("没有可用的内置 Agent");
    }
}

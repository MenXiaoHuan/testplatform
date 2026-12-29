package com.example.platform.evaluation.target;

import com.example.platform.ai.dto.ChatRequest;
import com.example.platform.ai.dto.ChatResponse;

/**
 * 内置 Agent 提供者 —— 评测平台可评测的平台内 Agent 通过此接口注册。
 *
 * <p>新增一个内置 Agent 时，实现该接口并声明为 Spring Bean 即可；
 * 创建 BUILTIN_AGENT 目标时通过 adapterConfig.agentKey 选择。
 */
public interface BuiltinAgentProvider {

    /** 稳定标识，写入 adapterConfig.agentKey。 */
    String key();

    /** 界面展示名。 */
    String displayName();

    /** 简短说明。 */
    String description();

    /** 执行一次对话；traceId 由调用方决定，便于与 Langfuse trace 对齐。 */
    ChatResponse chat(ChatRequest request, String traceId);
}

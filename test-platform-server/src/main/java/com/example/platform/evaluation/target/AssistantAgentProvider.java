package com.example.platform.evaluation.target;

import com.example.platform.ai.dto.ChatRequest;
import com.example.platform.ai.dto.ChatResponse;
import com.example.platform.ai.service.AgentService;
import org.springframework.stereotype.Component;

/** 平台内置智能助手（ReactAgent）—— 默认内置 Agent。 */
@Component
public class AssistantAgentProvider implements BuiltinAgentProvider {

    private final AgentService agentService;

    public AssistantAgentProvider(AgentService agentService) {
        this.agentService = agentService;
    }

    @Override
    public String key() {
        return "assistant";
    }

    @Override
    public String displayName() {
        return "平台智能助手";
    }

    @Override
    public String description() {
        return "平台内置的 ReactAgent 智能助手，可查询空间任务、日志与场景信息";
    }

    @Override
    public ChatResponse chat(ChatRequest request, String traceId) {
        return agentService.chat(request, traceId);
    }
}

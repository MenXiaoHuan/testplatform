package com.example.platform.evaluation.target;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** 内置 Agent 注册表 —— 汇总所有 {@link BuiltinAgentProvider} 实现。 */
@Component
public class BuiltinAgentRegistry {

    private final List<BuiltinAgentProvider> providers;

    public BuiltinAgentRegistry(List<BuiltinAgentProvider> providers) {
        this.providers = providers;
    }

    public List<BuiltinAgentProvider> list() {
        return providers;
    }

    public Optional<BuiltinAgentProvider> find(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return providers.stream().filter(p -> p.key().equals(key)).findFirst();
    }
}

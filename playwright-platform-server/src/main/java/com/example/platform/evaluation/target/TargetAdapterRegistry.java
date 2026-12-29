package com.example.platform.evaluation.target;

import com.example.platform.evaluation.common.TargetType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * TargetAdapter 注册表 —— 按 TargetType 路由到对应 Adapter。
 * Spring 自动装配所有 {@link TargetAdapter} 实现，无需手动注册。
 */
@Component
public class TargetAdapterRegistry {

    private static final Logger log = LoggerFactory.getLogger(TargetAdapterRegistry.class);

    private final Map<TargetType, TargetAdapter> adapters;

    public TargetAdapterRegistry(List<TargetAdapter> all) {
        this.adapters = new EnumMap<>(TargetType.class);
        for (TargetAdapter a : all) {
            adapters.put(a.type(), a);
        }
        log.info("TargetAdapterRegistry initialized with {} adapters: {}",
                adapters.size(), adapters.keySet());
    }

    /** 按 TargetType 获取 Adapter；不存在抛 IllegalStateException。 */
    public TargetAdapter get(TargetType type) {
        TargetAdapter adapter = adapters.get(type);
        if (adapter == null) {
            throw new IllegalStateException("未找到 TargetType=" + type + " 对应的 Adapter 实现");
        }
        return adapter;
    }
}

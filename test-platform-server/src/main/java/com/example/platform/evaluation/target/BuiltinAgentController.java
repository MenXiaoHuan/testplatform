package com.example.platform.evaluation.target;

import com.example.platform.auth.context.AuthContextHolder;
import com.example.platform.common.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 内置 Agent 列表 —— 创建 BUILTIN_AGENT 目标时选择使用，仅平台超管可访问。
 */
@RestController
@RequestMapping("/api/evaluation/builtin-agents")
public class BuiltinAgentController {

    private final BuiltinAgentRegistry registry;

    public BuiltinAgentController(BuiltinAgentRegistry registry) {
        this.registry = registry;
    }

    @GetMapping
    public ApiResponse<List<BuiltinAgentOption>> list() {
        if (!isSuperAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "super admin required");
        }
        return ApiResponse.ok(registry.list().stream()
                .map(provider -> new BuiltinAgentOption(
                        provider.key(), provider.displayName(), provider.description()))
                .toList());
    }

    private boolean isSuperAdmin() {
        var context = AuthContextHolder.get();
        return context != null && context.superAdmin();
    }

    /** 前端下拉选项。 */
    public record BuiltinAgentOption(String key, String displayName, String description) {
    }
}

package com.example.platform.evaluation.target;

import com.example.platform.common.BusinessException;
import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.config.EvaluationProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/**
 * TargetResolver 单测 —— 验证「目标登记表 → Adapter + 运行时配置」的接线，
 * 包括 runtime_options 生效、状态与类型校验、targetId 不存在时的错误码。
 */
@ExtendWith(MockitoExtension.class)
class TargetResolverTest {

    @Mock
    private EvalTargetMapper mapper;

    @Mock
    private TargetAdapterRegistry registry;

    @Mock
    private TargetAdapter adapter;

    private TargetResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new TargetResolver(mapper, registry, new EvaluationProperties());
    }

    private static EvalTargetEntity entity(String type, String status) {
        EvalTargetEntity entity = new EvalTargetEntity();
        entity.setId(9L);
        entity.setSpaceId(2L);
        entity.setName("目标A");
        entity.setTargetType(type);
        entity.setStatus(status);
        entity.setAdapterConfig("{\"baseUrl\":\"https://api.example.com\",\"apiKey\":\"REF:MY_KEY\",\"model\":\"m1\"}");
        entity.setRuntimeOptions("{\"timeoutMs\":1234,\"maxRetries\":3}");
        entity.setLangfuseTracing("{\"enabled\":true}");
        return entity;
    }

    @Test
    void shouldResolveAdapterAndApplyRuntimeOptions() {
        when(mapper.findById(9L)).thenReturn(Optional.of(entity("LLM_API", "ACTIVE")));
        when(registry.get(TargetType.LLM_API)).thenReturn(adapter);

        TargetResolver.ResolvedTarget resolved = resolver.resolve(9L);

        assertSame(adapter, resolved.adapter());
        assertEquals("目标A", resolved.config().targetName());
        assertEquals(TargetType.LLM_API, resolved.config().targetType());
        assertEquals("https://api.example.com", resolved.config().getString("baseUrl"));
        assertEquals(1234, resolved.config().timeoutMs());
        assertEquals(3, resolved.config().maxRetries());
        assertEquals(Boolean.TRUE, resolved.config().langfuseTracing().get("enabled"));
    }

    @Test
    void shouldFallbackToPlatformDefaultsWhenRuntimeOptionsEmpty() {
        EvalTargetEntity entity = entity("HTTP_AGENT", "ACTIVE");
        entity.setRuntimeOptions(null);
        when(mapper.findById(9L)).thenReturn(Optional.of(entity));
        when(registry.get(TargetType.HTTP_AGENT)).thenReturn(adapter);

        TargetResolver.ResolvedTarget resolved = resolver.resolve(9L);

        // EvaluationProperties 默认 sampleTimeoutSeconds=120, judgeMaxRetries=2
        assertEquals(120_000L, resolved.config().timeoutMs());
        assertEquals(2, resolved.config().maxRetries());
    }

    @Test
    void shouldThrowTargetNotFoundWhenIdMissing() {
        when(mapper.findById(404L)).thenReturn(Optional.empty());

        BusinessException ex = assertThrows(BusinessException.class, () -> resolver.resolve(404L));
        assertEquals("TARGET_NOT_FOUND", ex.getCode());
    }

    @Test
    void shouldRejectInactiveTarget() {
        when(mapper.findById(9L)).thenReturn(Optional.of(entity("LLM_API", "INACTIVE")));

        BusinessException ex = assertThrows(BusinessException.class, () -> resolver.resolve(9L));
        assertEquals("BAD_REQUEST", ex.getCode());
    }

    @Test
    void shouldRejectUnknownTargetType() {
        when(mapper.findById(9L)).thenReturn(Optional.of(entity("NOT_A_TYPE", "ACTIVE")));

        BusinessException ex = assertThrows(BusinessException.class, () -> resolver.resolve(9L));
        assertEquals("BAD_REQUEST", ex.getCode());
    }

    @Test
    void shouldRejectNullTargetId() {
        BusinessException ex = assertThrows(BusinessException.class, () -> resolver.resolve((Long) null));
        assertEquals("BAD_REQUEST", ex.getCode());
    }
}

package com.example.platform.evaluation.target;

import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.exception.TargetInvokeException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;

/**
 * HttpAgentAdapter Trace 传播单测 —— 验证离线评测把 traceparent / session / run 信息传给外部 Agent，
 * 并读取 Agent 返回的 X-Langfuse-Trace-Id。
 */
class HttpAgentAdapterTraceTest {

    private HttpServer server;
    private HttpAgentAdapter adapter;
    private final AtomicReference<String> traceparent = new AtomicReference<>();
    private final AtomicReference<String> evalTraceId = new AtomicReference<>();
    private final AtomicReference<String> sessionId = new AtomicReference<>();
    private final AtomicReference<String> runId = new AtomicReference<>();
    private final AtomicReference<String> sampleIndex = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/chat", exchange -> {
            traceparent.set(exchange.getRequestHeaders().getFirst("traceparent"));
            evalTraceId.set(exchange.getRequestHeaders().getFirst("X-Eval-Trace-Id"));
            sessionId.set(exchange.getRequestHeaders().getFirst("X-Langfuse-Session-Id"));
            runId.set(exchange.getRequestHeaders().getFirst("X-Eval-Run-Id"));
            sampleIndex.set(exchange.getRequestHeaders().getFirst("X-Eval-Sample-Index"));
            byte[] body = "{\"answer\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("X-Langfuse-Trace-Id", "agent-trace-id");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();

        SsrfValidator ssrfValidator = mock(SsrfValidator.class);
        doNothing().when(ssrfValidator).validate(anyString());
        adapter = new HttpAgentAdapter(ssrfValidator, new AdapterKeyResolver());
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    @Test
    void shouldPropagateTraceContextAndReadAgentTraceId() {
        String traceId = "0123456789abcdef0123456789abcdef";
        TraceContext context = new TraceContext(traceId, "eval-1-1", 1L, 1, 7L, 1L);

        AgentResponse response = adapter.invoke(
                PromptInput.user("ping"), config(), null, context);

        assertTrue(response.success());
        assertEquals("ok", response.output());
        assertEquals("agent-trace-id", response.langfuseTraceId());

        assertNotNull(traceparent.get());
        assertTrue(traceparent.get().matches("00-" + traceId + "-[0-9a-f]{16}-01"),
                "unexpected traceparent: " + traceparent.get());
        assertEquals(traceId, evalTraceId.get());
        assertEquals("eval-1-1", sessionId.get());
        assertEquals("1", runId.get());
        assertEquals("1", sampleIndex.get());
    }

    @Test
    void shouldRejectOfflineInvokeWhenEndpointMissing() {
        TargetConfig traceOnly = new TargetConfig(
                "仅在线外部 Agent", 8L, TargetType.HTTP_AGENT,
                Map.of(), Map.of(), Map.of(), 5000, 0);

        TargetInvokeException ex = assertThrows(TargetInvokeException.class,
                () -> adapter.invoke(PromptInput.user("ping"), traceOnly, null, null));
        assertTrue(ex.getMessage().contains("未配置离线评测 Endpoint"));
    }

    private TargetConfig config() {
        return new TargetConfig(
                "外部 Agent", 7L, TargetType.HTTP_AGENT,
                Map.of(
                        "endpoint", "http://127.0.0.1:" + server.getAddress().getPort() + "/chat",
                        "method", "POST",
                        "contentType", "application/json",
                        "bodyTemplate", "{\"input\":\"{{input}}\"}",
                        "outputPath", "$.answer"),
                Map.of(), Map.of(), 5000, 0);
    }
}

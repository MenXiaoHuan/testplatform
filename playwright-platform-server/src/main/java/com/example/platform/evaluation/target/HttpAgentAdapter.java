package com.example.platform.evaluation.target;

import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.exception.TargetInvokeException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP_AGENT Adapter —— 调用外部 HTTP Agent（非平台内置），支持模板变量渲染 + JSONPath 输出提取。
 *
 * <p>adapter_config JSON 预期结构：
 * <pre>
 * {
 *   "endpoint": "https://external-agent.example.com/v1/chat",
 *   "method": "POST",
 *   "headers": {"X-Auth": "REF:MY_AGENT_KEY"},
 *   "bodyTemplate": "{\"messages\":[...],\"user\":\"{{input}}\"}",
 *   "outputPath": "$.choices[0].message.content"
 * }
 * </pre>
 */
@Component
public class HttpAgentAdapter implements TargetAdapter {

    private static final Logger log = LoggerFactory.getLogger(HttpAgentAdapter.class);
    private static final ObjectMapper mapper = new ObjectMapper();
    private static final Pattern VAR_PATTERN = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");

    private final SsrfValidator ssrfValidator;
    private final AdapterKeyResolver keyResolver;

    public HttpAgentAdapter(SsrfValidator ssrfValidator, AdapterKeyResolver keyResolver) {
        this.ssrfValidator = ssrfValidator;
        this.keyResolver = keyResolver;
    }

    @Override public TargetType type() { return TargetType.HTTP_AGENT; }

    @Override
    public AgentResponse invoke(PromptInput prompt, TargetConfig config, PromptOverride promptOverride)
            throws TargetInvokeException {
        return invoke(prompt, config, promptOverride, null);
    }

    @Override
    public AgentResponse invoke(PromptInput prompt, TargetConfig config, PromptOverride promptOverride,
                                TraceContext traceContext) throws TargetInvokeException {
        long startMs = System.currentTimeMillis();
        try {
            String endpoint = config.getString("endpoint");
            if (endpoint == null || endpoint.isBlank()) {
                throw new TargetInvokeException(
                        "外部 Agent 未配置离线评测 Endpoint，仅支持在线 Trace；请先在 Agent 管理补充 Endpoint");
            }
            ssrfValidator.validate(endpoint);  // C7 SSRF 前置校验

            String contentType = config.getStringOrDefault("contentType", "application/json");
            String bodyTemplate = config.getStringOrDefault("bodyTemplate", "{\"input\": \"{{input}}\"}");
            boolean jsonBody = contentType.toLowerCase(Locale.ROOT).contains("json");
            String renderedBody = renderTemplate(bodyTemplate, prompt, config, jsonBody, promptOverride);

            HttpMethod method = parseMethod(config.getStringOrDefault("method", "POST"));

            Map<String, Object> headers = (Map<String, Object>) config.adapterConfig().getOrDefault("headers", Map.of());
            Map<String, String> resolvedHeaders = new HashMap<>();
            headers.forEach((k, v) -> resolvedHeaders.put(k, keyResolver.resolve(v.toString())));
            applyTraceHeaders(resolvedHeaders, traceContext);
            applyPromptOverrideHeaders(resolvedHeaders, promptOverride);

            WebClient.RequestBodySpec spec = WebClient.builder().baseUrl(endpoint).build()
                    .method(method)
                    .headers(h -> resolvedHeaders.forEach(h::add))
                    .header("Content-Type", contentType);

            WebClient.RequestHeadersSpec<?> request =
                    (method == HttpMethod.GET || method == HttpMethod.DELETE) ? spec : spec.bodyValue(renderedBody);

            ResponseEntity<String> response = request
                    .retrieve()
                    .onStatus(s -> s.is4xxClientError() || s.is5xxServerError(),
                              r -> r.bodyToMono(String.class).flatMap(msg ->
                                      reactor.core.publisher.Mono.error(
                                              new TargetInvokeException("HTTP Agent " + r.statusCode().value() + ": " + msg))))
                    .toEntity(String.class)
                    .block(Duration.ofMillis(config.timeoutMs()));

            String resp = response != null ? response.getBody() : null;
            // Agent 可以返回自己的 Langfuse traceId；没有则使用平台生成的 traceId
            String agentTraceId = response != null
                    ? response.getHeaders().getFirst("X-Langfuse-Trace-Id") : null;
            String output = extractOutput(resp, config.getString("outputPath"));
            long elapsed = System.currentTimeMillis() - startMs;
            return new AgentResponse(output, null, null, elapsed,
                    Map.of(), agentTraceId,
                    promptOverride != null ? promptOverride.promptKey() : null,
                    promptOverride != null ? promptOverride.versionLabel() : null,
                    true, null);
        } catch (TargetInvokeException e) {
            throw e;
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - startMs;
            log.warn("HttpAgentAdapter invoke failed ({}ms): {}", elapsed, e.getMessage());
            throw new TargetInvokeException("HTTP Agent 调用失败: " + e.getMessage(), e);
        }
    }

    @Override
    public HealthCheckResult healthCheck(TargetConfig config) {
        String endpoint = config.getString("endpoint");
        if (endpoint == null || endpoint.isBlank()) {
            return HealthCheckResult.unavailable("未配置离线 Endpoint，仅支持在线 Trace");
        }
        try { ssrfValidator.validate(endpoint); }
        catch (Exception e) { return HealthCheckResult.unavailable("SSRF 校验未通过"); }
        try {
            long start = System.currentTimeMillis();
            WebClient.builder().baseUrl(endpoint).build().get()
                    .retrieve().toBodilessEntity()
                    .block(Duration.ofSeconds(3));
            return HealthCheckResult.reachable(System.currentTimeMillis() - start);
        } catch (Exception e) {
            return HealthCheckResult.unreachable(e.getMessage());
        }
    }

    /**
     * 把离线 Trace 上下文传给外部 Agent：
     * <ul>
     *   <li>{@code traceparent}：W3C 标准，Agent 的 OTel/Langfuse SDK 可直接接续同一 trace</li>
     *   <li>{@code X-Eval-Trace-Id}：不走 OTel 的 Agent 可按此 traceId 上报</li>
     *   <li>{@code X-Langfuse-Session-Id} / {@code X-Eval-Run-Id} / {@code X-Eval-Sample-Index}：便于按会话/批次聚合</li>
     * </ul>
     */
    private static void applyTraceHeaders(Map<String, String> headers, TraceContext traceContext) {
        if (traceContext == null) return;
        headers.put("traceparent",
                "00-" + traceContext.traceId() + "-" + TraceContext.newSpanId() + "-01");
        headers.put("X-Eval-Trace-Id", traceContext.traceId());
        headers.put("X-Langfuse-Session-Id", traceContext.sessionId());
        headers.put("X-Eval-Run-Id", String.valueOf(traceContext.runId()));
        headers.put("X-Eval-Sample-Index", String.valueOf(traceContext.sampleIndex()));
    }

    /**
     * A/B 实验强制注入提示词版本时，把版本信息透传给外部 Agent：
     * Agent 侧应跳过自身的提示词拉取逻辑，直接使用请求体中注入的 {{system_prompt}}。
     */
    private static void applyPromptOverrideHeaders(Map<String, String> headers, PromptOverride promptOverride) {
        if (promptOverride == null) return;
        headers.put("X-Eval-Prompt-Key", promptOverride.promptKey());
        headers.put("X-Eval-Prompt-Version", promptOverride.versionLabel());
        headers.put("X-Eval-Prompt-Override", "true");
    }

    private static HttpMethod parseMethod(String raw) throws TargetInvokeException {
        try {
            return HttpMethod.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw new TargetInvokeException("不支持的 HTTP method: " + raw + "（可选 GET/POST/PUT/PATCH/DELETE）");
        }
    }

    private String renderTemplate(String template, PromptInput prompt, TargetConfig config, boolean escapeJsonValues,
                                  PromptOverride promptOverride) {
        // 把模板里 {{input}} / {{system_prompt}} / {{prompt_key}} / {{agent_config.model}} 替换
        StringBuilder sb = new StringBuilder();
        Matcher m = VAR_PATTERN.matcher(template);
        while (m.find()) {
            String key = m.group(1).toLowerCase(Locale.ROOT);
            String replacement = switch (key) {
                case "input" -> joinUserMessages(prompt);
                case "system_prompt" -> joinSystemMessages(prompt);
                case "prompt_key" -> promptOverride != null ? promptOverride.promptKey() : "";
                case "prompt_version" -> promptOverride != null ? promptOverride.versionLabel() : "";
                default -> {
                    Object v = config.adapterConfig().get(key);
                    yield v != null ? v.toString() : m.group(0);
                }
            };
            if (escapeJsonValues) {
                replacement = escapeJson(replacement);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 把用户输入安全地嵌进 JSON 模板，避免引号/换行把请求体拼坏。 */
    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replace("\t", "\\t");
    }

    private static String joinUserMessages(PromptInput p) {
        return p.messages().stream().filter(m -> "user".equalsIgnoreCase(m.role()))
                .map(Message::content).reduce((a, b) -> a + "\n" + b).orElse("");
    }
    private static String joinSystemMessages(PromptInput p) {
        return p.messages().stream().filter(m -> "system".equalsIgnoreCase(m.role()))
                .map(Message::content).reduce((a, b) -> a + "\n" + b).orElse("");
    }

    private static String extractOutput(String json, String jsonPath) {
        if (jsonPath == null || jsonPath.isBlank()) return json;
        try {
            Object value = JsonPath.read(json, jsonPath);
            return value != null ? value.toString() : "";
        } catch (Exception e) {
            throw new TargetInvokeException("outputPath " + jsonPath + " 解析失败: " + e.getMessage());
        }
    }
}

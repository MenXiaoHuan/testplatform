package com.example.platform.evaluation.target;

import com.example.platform.evaluation.common.TargetType;
import com.example.platform.evaluation.exception.TargetInvokeException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * LLM_API Adapter —— 直接调用 OpenAI-compatible API（如 DeepSeek / OpenAI / DashScope）。
 *
 * <p>adapter_config JSON 预期结构：
 * <pre>
 * {
 *   "baseUrl": "https://api.deepseek.com",
 *   "apiKey": "REF:PLATFORM_DEEPSEEK_API_KEY",
 *   "model": "deepseek-chat",
 *   "temperature": 0.7,
 *   "apiPath": "/v1/chat/completions"
 * }
 * </pre>
 */
@Component
public class LlmApiAdapter implements TargetAdapter {

    private static final Logger log = LoggerFactory.getLogger(LlmApiAdapter.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private final AdapterKeyResolver keyResolver;

    public LlmApiAdapter(AdapterKeyResolver keyResolver) {
        this.keyResolver = keyResolver;
    }

    @Override public TargetType type() { return TargetType.LLM_API; }

    @Override
    public AgentResponse invoke(PromptInput prompt, TargetConfig config, PromptOverride promptOverride)
            throws TargetInvokeException {
        long startMs = System.currentTimeMillis();
        try {
            String baseUrl = config.getString("baseUrl");
            String rawApiKey = config.getString("apiKey");
            String apiKey = keyResolver.resolve(rawApiKey);
            String model = config.getString("model");
            String apiPath = config.getStringOrDefault("apiPath", "/v1/chat/completions");

            if (baseUrl == null || apiKey == null || model == null) {
                throw new TargetInvokeException("adapter_config 缺少必填字段 (baseUrl / apiKey / model)");
            }

            WebClient client = WebClient.builder().baseUrl(baseUrl).build();
            String body = buildChatCompletionsBody(prompt, config);

            String resp = client.post()
                    .uri(apiPath)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .bodyValue(body)
                    .retrieve()
                    .onStatus(s -> s.is4xxClientError() || s.is5xxServerError(),
                              r -> r.bodyToMono(String.class).flatMap(msg -> reactor.core.publisher.Mono.error(
                                      new TargetInvokeException("LLM API HTTP " + r.statusCode().value() + ": " + msg))))
                    .bodyToMono(String.class)
                    .block(Duration.ofMillis(config.timeoutMs()));

            Map<?, ?> respJsonRaw = mapper.readValue(resp, Map.class);
            @SuppressWarnings("unchecked")
            Map<String, Object> respJson = (Map<String, Object>) respJsonRaw;
            // 取 choices[0].message.content
            String output = extractContent(respJson);
            Long inputTokens = extractLong(respJson, new String[]{"usage", "prompt_tokens"});
            Long outputTokens = extractLong(respJson, new String[]{"usage", "completion_tokens"});

            long elapsed = System.currentTimeMillis() - startMs;
            // A/B 实验强制注入时回填实际使用的提示词版本，便于结果留痕
            return new AgentResponse(output, inputTokens, outputTokens, elapsed,
                    respJson, null,
                    promptOverride != null ? promptOverride.promptKey() : null,
                    promptOverride != null ? promptOverride.versionLabel() : null,
                    true, null);
        } catch (TargetInvokeException e) {
            throw e;
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - startMs;
            log.warn("LlmApiAdapter invoke failed ({}ms): {}", elapsed, e.getMessage());
            throw new TargetInvokeException("LLM API 调用失败: " + e.getMessage(), e);
        }
    }

    @Override
    public HealthCheckResult healthCheck(TargetConfig config) {
        String baseUrl = config.getString("baseUrl");
        if (baseUrl == null || baseUrl.isBlank()) {
            return HealthCheckResult.unavailable("baseUrl 未配置");
        }
        String apiKey;
        try {
            apiKey = keyResolver.resolve(config.getString("apiKey"));
        } catch (Exception e) {
            return HealthCheckResult.authFailed("API Key 未配置: " + e.getMessage());
        }
        if (apiKey == null || apiKey.isBlank()) {
            return HealthCheckResult.authFailed("API Key 未配置");
        }
        try {
            long start = System.currentTimeMillis();
            // OpenAI-compatible 服务普遍提供 GET /models，比自定义 /health 通用
            Integer status = WebClient.builder().baseUrl(baseUrl).build().get()
                    .uri("/models")
                    .header("Authorization", "Bearer " + apiKey)
                    .exchangeToMono(r -> reactor.core.publisher.Mono.just(r.statusCode().value()))
                    .block(Duration.ofSeconds(5));
            long elapsed = System.currentTimeMillis() - start;
            if (status == null) {
                return HealthCheckResult.unreachable("无响应");
            }
            if (status >= 200 && status < 300) {
                return HealthCheckResult.reachable(elapsed);
            }
            if (status == 401 || status == 403) {
                return HealthCheckResult.authFailed("HTTP " + status + "：API Key 无效或无权限");
            }
            return HealthCheckResult.unreachable("HTTP " + status + "：/models 探测失败");
        } catch (Exception e) {
            return HealthCheckResult.unreachable("连接失败: " + e.getMessage());
        }
    }

    private String buildChatCompletionsBody(PromptInput prompt, TargetConfig config) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("model", config.getString("model"));
        body.put("messages", prompt.messages());
        body.put("temperature", config.adapterConfig().getOrDefault("temperature", 0.7));
        if (config.adapterConfig().containsKey("maxTokens")) {
            body.put("max_tokens", config.adapterConfig().get("maxTokens"));
        }
        return mapper.writeValueAsString(body);
    }

    @SuppressWarnings("unchecked")
    private static String extractContent(Map<?, ?> resp) {
        Object choices = resp.get("choices");
        if (!(choices instanceof List<?> list) || list.isEmpty()) return "";
        Object first = list.get(0);
        if (!(first instanceof Map<?, ?> choice)) return "";
        Object message = choice.get("message");
        if (!(message instanceof Map<?, ?> msg)) return "";
        Object content = msg.get("content");
        return content != null ? content.toString() : "";
    }

    @SuppressWarnings("unchecked")
    private static Long extractLong(Map<?, ?> resp, String[] path) {
        Object cur = resp;
        for (String key : path) {
            if (cur instanceof Map<?, ?> m) cur = m.get(key);
            else return null;
        }
        return cur instanceof Number n ? n.longValue() : null;
    }
}

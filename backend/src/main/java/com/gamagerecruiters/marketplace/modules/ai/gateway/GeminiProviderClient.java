package com.gamagerecruiters.marketplace.modules.ai.gateway;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "app.ai.provider")
@ConditionalOnExpression("'gemini'.equalsIgnoreCase('${app.ai.provider:}')")
class GeminiProviderClient implements AiProviderClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiProviderClient.class);
    private static final String PROVIDER = "gemini";
    private static final int MIN_MAX_OUTPUT_TOKENS = 4096;
    private static final String API_KEY_HEADER = "x-goog-api-key";

    private final RestClient.Builder builder;
    private final RestClient client;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String baseUrl;
    private final int shortOutputTokens;
    private final int mediumOutputTokens;
    private final int longOutputTokens;

    @Autowired
    GeminiProviderClient(
            RestClient.Builder builder,
            ObjectMapper objectMapper,
            @Value("${app.ai.api-key:}") String apiKey,
            @Value("${app.ai.gemini.base-url:https://generativelanguage.googleapis.com}") String baseUrl,
            @Value("${app.ai.gemini.max-output-tokens-short:4096}") int shortOutputTokens,
            @Value("${app.ai.gemini.max-output-tokens-medium:6144}") int mediumOutputTokens,
            @Value("${app.ai.gemini.max-output-tokens-long:8192}") int longOutputTokens
    ) {
        this.builder = builder;
        this.client = null;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.shortOutputTokens = shortOutputTokens;
        this.mediumOutputTokens = mediumOutputTokens;
        this.longOutputTokens = longOutputTokens;
    }

    GeminiProviderClient(
            RestClient client,
            ObjectMapper objectMapper,
            String apiKey,
            String baseUrl,
            int shortOutputTokens,
            int mediumOutputTokens,
            int longOutputTokens
    ) {
        this.builder = null;
        this.client = client;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.shortOutputTokens = shortOutputTokens;
        this.mediumOutputTokens = mediumOutputTokens;
        this.longOutputTokens = longOutputTokens;
    }

    @Override
    public AiProviderResult generate(AiProviderRequest request) {
        String featureId = request.featureId();
        String model = request.model();
        String url = normalizedBaseUrl() + "/v1beta/models/" + model + ":generateContent";
        String effectiveApiKey = request.apiKey() == null || request.apiKey().isBlank()
                ? apiKey
                : request.apiKey();
        try {
            String response = clientFor(request.timeoutMs())
                    .post()
                    .uri(url)
                    .header(API_KEY_HEADER, effectiveApiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(buildPayload(request))
                    .retrieve()
                    .body(String.class);
            return parseResponse(response, model, featureId);
        } catch (AiGatewayException failure) {
            throw failure;
        } catch (RestClientResponseException failure) {
            handleHttpFailure(failure, featureId);
            throw providerError();
        } catch (ResourceAccessException failure) {
            if (isTimeout(failure)) {
                log.warn("Gemini request ended featureId={} outcome={}", featureId, AiGatewayErrorCode.TIMEOUT.name());
                throw new AiGatewayException(AiGatewayErrorCode.TIMEOUT, "Gemini request timed out");
            }
            log.warn("Gemini request ended featureId={} outcome={}", featureId, AiGatewayErrorCode.PROVIDER_ERROR.name());
            throw providerError();
        } catch (RestClientException | JsonProcessingException failure) {
            log.warn("Gemini request ended featureId={} outcome={}", featureId, AiGatewayErrorCode.PROVIDER_ERROR.name());
            throw providerError();
        }
    }

    private RestClient clientFor(long timeoutMs) {
        if (client != null) {
            return client;
        }
        long effectiveTimeoutMs = Math.max(timeoutMs, 1L);
        long connectTimeoutMs = Math.min(effectiveTimeoutMs, 5000L);
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(effectiveTimeoutMs));
        return builder.requestFactory(factory).build();
    }

    private Map<String, Object> buildPayload(AiProviderRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("systemInstruction", Map.of("parts", List.of(Map.of("text", systemInstruction(request)))));
        payload.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userContent(request))))));
        payload.put("generationConfig", Map.of("maxOutputTokens", maxOutputTokens(request.length())));
        return payload;
    }

    private String systemInstruction(AiProviderRequest request) {
        String tone = request.tone() == null ? "professional" : request.tone().name().toLowerCase(Locale.ROOT);
        String length = request.length() == null ? "medium" : request.length().name().toLowerCase(Locale.ROOT);
        return "Assist with " + request.featureId() + ". Use only the supplied context. Respond in a "
                + tone + " tone at " + length + " length. If the context is insufficient, say so.";
    }

    private String userContent(AiProviderRequest request) {
        return "Input:\n" + value(request.input()) + "\n\nContext:\n" + value(request.context());
    }

    private String value(String text) {
        return text == null ? "" : text;
    }

    private int maxOutputTokens(AiLength length) {
        int configured = switch (length == null ? AiLength.MEDIUM : length) {
            case SHORT -> shortOutputTokens;
            case MEDIUM -> mediumOutputTokens;
            case LONG -> longOutputTokens;
        };
        return Math.max(configured, MIN_MAX_OUTPUT_TOKENS);
    }

    private AiProviderResult parseResponse(String body, String model, String featureId) throws JsonProcessingException {
        JsonNode root = objectMapper.readTree(body);
        JsonNode blockReason = root.path("promptFeedback").path("blockReason");
        if (!blockReason.isMissingNode() && !blockReason.isNull() && !blockReason.asText().isBlank()) {
            throw providerError("Gemini response was blocked");
        }

        JsonNode candidates = root.path("candidates");
        if (!candidates.isArray() || candidates.isEmpty()) {
            throw providerError("Gemini returned no candidates");
        }

        JsonNode first = candidates.get(0);
        List<String> texts = new ArrayList<>();
        JsonNode parts = first.path("content").path("parts");
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                if (part.path("thought").asBoolean(false)) {
                    continue;
                }
                JsonNode text = part.get("text");
                if (text != null && text.isTextual() && !text.asText().isBlank()) {
                    texts.add(text.asText());
                }
            }
        }

        JsonNode finishReason = first.path("finishReason");
        if (finishReason.isTextual() && "MAX_TOKENS".equalsIgnoreCase(finishReason.asText())) {
            log.warn("Gemini response truncated featureId={} model={} reason={}", featureId, model, "MAX_TOKENS");
        }

        String content = String.join("\n", texts).trim();
        if (content.isEmpty()) {
            throw providerError("Gemini returned no text content");
        }
        return new AiProviderResult(content, PROVIDER, model);
    }

    private void handleHttpFailure(RestClientResponseException failure, String featureId) {
        int status = failure.getStatusCode().value();
        if (status == 429) {
            log.warn("Gemini request ended featureId={} status={} outcome={}",
                    featureId, status, AiGatewayErrorCode.RATE_LIMITED.name());
            throw new AiGatewayException(AiGatewayErrorCode.RATE_LIMITED, "Gemini request rate limited");
        }
        log.warn("Gemini request ended featureId={} status={} outcome={}",
                featureId, status, AiGatewayErrorCode.PROVIDER_ERROR.name());
    }

    private boolean isTimeout(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            String type = current.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            if (type.contains("timeout") || type.contains("timedout")) {
                return true;
            }
            String message = current.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("timed out")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private AiGatewayException providerError() {
        return providerError("Gemini provider request failed");
    }

    private AiGatewayException providerError(String message) {
        return new AiGatewayException(AiGatewayErrorCode.PROVIDER_ERROR, message);
    }

    private String normalizedBaseUrl() {
        String normalized = baseUrl == null || baseUrl.isBlank()
                ? "https://generativelanguage.googleapis.com"
                : baseUrl.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}

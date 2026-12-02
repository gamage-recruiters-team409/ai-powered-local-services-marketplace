package com.gamagerecruiters.marketplace.modules.ai.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class GeminiProviderClientTest {

    private static final String API_KEY = "gemini-key-secret-9876543210";
    private static final String PROMPT_SECRET = "Prompt secret purple-unicorn";
    private static final String CONTEXT_SECRET = "Context secret blue-mountain";
    private static final String BASE_URL = "http://localhost:18923";
    private static final String MODEL = "gemini-3.5-flash";
    private static final String ENDPOINT = BASE_URL + "/v1beta/models/" + MODEL + ":generateContent";

    private Logger clientLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        clientLogger = (Logger) LoggerFactory.getLogger(GeminiProviderClient.class);
        logs = new ListAppender<>();
        logs.start();
        clientLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        clientLogger.detachAppender(logs);
    }

    @Test
    void joinsTextPartsAndSkipsThoughtAndNonTextParts() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andExpect(method(POST))
                .andExpect(header("x-goog-api-key", API_KEY))
                .andExpect(content().string(not(containsString(API_KEY))))
                .andExpect(content().string(containsString("\"maxOutputTokens\":4096")))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"STOP","content":{"parts":[
                          {"text":"First part"},
                          {"thought":true,"text":"Hidden thought"},
                          {"inlineData":{"mimeType":"image/png","data":"ignored"}},
                          {"text":"Second part"}
                        ]}}]}
                        """, MediaType.APPLICATION_JSON));

        AiProviderResult result = fixture.client().generate(request(AiLength.SHORT));

        assertThat(result.content()).isEqualTo("First part\nSecond part");
        assertThat(result.provider()).isEqualTo("gemini");
        assertThat(result.model()).isEqualTo(MODEL);
        fixture.server().verify();
        assertLogsSafe("First part", "Second part");
    }

    @Test
    void maxTokensFinishReasonProducesSanitizedWarning() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"text":"Truncated output"}]}}]}
                        """, MediaType.APPLICATION_JSON));

        AiProviderResult result = fixture.client().generate(request(AiLength.MEDIUM));

        assertThat(result.content()).isEqualTo("Truncated output");
        fixture.server().verify();
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anySatisfy(message -> assertThat(message).contains("MAX_TOKENS"));
        assertLogsSafe("Truncated output");
    }

    @Test
    void blockedPromptFailsSafely() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andRespond(withSuccess("""
                        {"promptFeedback":{"blockReason":"SAFETY"},"candidates":[]}
                        """, MediaType.APPLICATION_JSON));

        AiGatewayException error = failure(() -> fixture.client().generate(request(AiLength.MEDIUM)));

        assertThat(error.getErrorCode()).isEqualTo(AiGatewayErrorCode.PROVIDER_ERROR);
        assertSafeError(error, "SAFETY");
        fixture.server().verify();
        assertLogsSafe("SAFETY");
    }

    @Test
    void emptyCandidatesFailSafely() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andRespond(withSuccess("{\"candidates\":[]}", MediaType.APPLICATION_JSON));

        AiGatewayException error = failure(() -> fixture.client().generate(request(AiLength.MEDIUM)));

        assertThat(error.getErrorCode()).isEqualTo(AiGatewayErrorCode.PROVIDER_ERROR);
        assertSafeError(error);
        fixture.server().verify();
        assertLogsSafe();
    }

    @Test
    void emptyTextFailsSafely() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"Hidden"}]}}]}
                        """, MediaType.APPLICATION_JSON));

        AiGatewayException error = failure(() -> fixture.client().generate(request(AiLength.MEDIUM)));

        assertThat(error.getErrorCode()).isEqualTo(AiGatewayErrorCode.PROVIDER_ERROR);
        assertSafeError(error, "Hidden");
        fixture.server().verify();
        assertLogsSafe("Hidden");
    }

    @Test
    void rateLimitResponseMapsToRateLimited() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .body("rate limit detail " + API_KEY + " " + PROMPT_SECRET)
                        .contentType(MediaType.TEXT_PLAIN));

        AiGatewayException error = failure(() -> fixture.client().generate(request(AiLength.MEDIUM)));

        assertThat(error.getErrorCode()).isEqualTo(AiGatewayErrorCode.RATE_LIMITED);
        assertSafeError(error, "rate limit detail", "429");
        fixture.server().verify();
        assertLogsSafe("rate limit detail");
    }

    @Test
    void notFoundResponseMapsToProviderError() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .body("model not found " + API_KEY + " " + PROMPT_SECRET)
                        .contentType(MediaType.TEXT_PLAIN));

        AiGatewayException error = failure(() -> fixture.client().generate(request(AiLength.MEDIUM)));

        assertThat(error.getErrorCode()).isEqualTo(AiGatewayErrorCode.PROVIDER_ERROR);
        assertSafeError(error, "model not found", "404");
        fixture.server().verify();
        assertLogsSafe("model not found");
    }

    @Test
    void serverErrorResponseMapsToProviderError() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("provider detail " + API_KEY + " " + CONTEXT_SECRET)
                        .contentType(MediaType.TEXT_PLAIN));

        AiGatewayException error = failure(() -> fixture.client().generate(request(AiLength.MEDIUM)));

        assertThat(error.getErrorCode()).isEqualTo(AiGatewayErrorCode.PROVIDER_ERROR);
        assertSafeError(error, "provider detail", "500");
        fixture.server().verify();
        assertLogsSafe("provider detail");
    }

    @Test
    void readTimeoutMapsToTimeout() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT)).andRespond(request -> {
            throw new ResourceAccessException("read timed out", new SocketTimeoutException("timed out"));
        });

        AiGatewayException error = failure(() -> fixture.client().generate(request(AiLength.MEDIUM)));

        assertThat(error.getErrorCode()).isEqualTo(AiGatewayErrorCode.TIMEOUT);
        assertSafeError(error, "read timed out");
        fixture.server().verify();
        assertLogsSafe("read timed out");
    }

    @Test
    void gatewayWithGeminiProviderReturnsGeneratedResult() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo(ENDPOINT))
                .andExpect(header("x-goog-api-key", API_KEY))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"Generated content"}]}}]}
                        """, MediaType.APPLICATION_JSON));
        @SuppressWarnings("unchecked")
        ObjectProvider<AiProviderClient> providerClients = mock(ObjectProvider.class);
        when(providerClients.getIfAvailable()).thenReturn(fixture.client());
        DefaultAiGateway gateway = new DefaultAiGateway(
                providerClients, "gemini", MODEL, API_KEY, 15000L, 4000, 8000);

        AiGenerationResult result = gateway.generate(new AiGenerationRequest(
                AiFeature.LISTING_DESCRIPTION_ASSISTANT,
                PROMPT_SECRET,
                CONTEXT_SECRET,
                AiTone.PERSUASIVE,
                AiLength.MEDIUM));

        assertThat(result.content()).isEqualTo("Generated content");
        assertThat(result.provider()).isEqualTo("gemini");
        assertThat(result.model()).isEqualTo(MODEL);
        assertThat(result.toString()).doesNotContain(API_KEY, PROMPT_SECRET, CONTEXT_SECRET);
        fixture.server().verify();
        assertLogsSafe("Generated content");
    }

    @Test
    void gatewayWithoutProviderReturnsNotConfigured() {
        @SuppressWarnings("unchecked")
        ObjectProvider<AiProviderClient> providerClients = mock(ObjectProvider.class);
        DefaultAiGateway gateway = new DefaultAiGateway(
                providerClients, "", MODEL, API_KEY, 15000L, 4000, 8000);

        assertThatThrownBy(() -> gateway.generate(new AiGenerationRequest(
                AiFeature.LISTING_DESCRIPTION_ASSISTANT,
                PROMPT_SECRET,
                CONTEXT_SECRET,
                AiTone.PERSUASIVE,
                AiLength.MEDIUM)))
                .isInstanceOf(AiGatewayException.class)
                .satisfies(error -> {
                    assertThat(((AiGatewayException) error).getErrorCode())
                            .isEqualTo(AiGatewayErrorCode.NOT_CONFIGURED);
                    assertThat(error.getMessage()).doesNotContain(API_KEY, PROMPT_SECRET, CONTEXT_SECRET);
                });
    }

    private Fixture fixture() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GeminiProviderClient client = new GeminiProviderClient(
                builder.build(), new ObjectMapper(), API_KEY, BASE_URL, 4096, 6144, 8192);
        return new Fixture(client, server);
    }

    private AiProviderRequest request(AiLength length) {
        return new AiProviderRequest(
                "AI-003", PROMPT_SECRET, CONTEXT_SECRET, AiTone.PERSUASIVE, length, MODEL, 15000L, null
        );
    }

    private AiGatewayException failure(Runnable action) {
        Throwable thrown = catchThrowable(action::run);
        assertThat(thrown).isInstanceOf(AiGatewayException.class);
        return (AiGatewayException) thrown;
    }

    private void assertSafeError(AiGatewayException error, String... forbiddenDetails) {
        assertThat(error.getMessage()).doesNotContain(API_KEY, PROMPT_SECRET, CONTEXT_SECRET);
        if (forbiddenDetails.length > 0) {
            assertThat(error.getMessage()).doesNotContain(forbiddenDetails);
        }
    }

    private void assertLogsSafe(String... forbiddenDetails) {
        for (ILoggingEvent event : logs.list) {
            String message = event.getFormattedMessage();
            assertThat(message).doesNotContain(API_KEY, PROMPT_SECRET, CONTEXT_SECRET);
            if (forbiddenDetails.length > 0) {
                assertThat(message).doesNotContain(forbiddenDetails);
            }
        }
    }

    private record Fixture(GeminiProviderClient client, MockRestServiceServer server) {
    }
}

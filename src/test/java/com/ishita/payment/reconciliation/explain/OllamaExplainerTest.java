package com.ishita.payment.reconciliation.explain;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.ishita.payment.reconciliation.Finding;
import com.ishita.payment.reconciliation.FindingType;

import tools.jackson.databind.json.JsonMapper;

/**
 * The local AI explainer against a fake Ollama (WireMock). Real Ollama is never needed for tests.
 * Most tests are about the AI going wrong: every failure must mean "no AI text", never a broken report.
 */
class OllamaExplainerTest {

    private static final WireMockServer OLLAMA = new WireMockServer(wireMockConfig().dynamicPort());
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static {
        OLLAMA.start();
    }

    @AfterAll
    static void stop() {
        OLLAMA.stop();
    }

    @BeforeEach
    void reset() {
        OLLAMA.resetAll();
    }

    private static OllamaExplainer explainer(boolean enabled, String url, Duration timeout) {
        return new OllamaExplainer(new OllamaProperties(enabled, url, "test-model", timeout, 10, 200), JSON);
    }

    private static OllamaExplainer explainer() {
        return explainer(true, OLLAMA.baseUrl(), Duration.ofSeconds(1));
    }

    private static final Finding FINDING = new Finding(FindingType.MISSED_PAYMENT, FindingType.Severity.HIGH,
            UUID.randomUUID(), "INV-1", "BTCPay shows money received for invoice INV-1, but ...",
            Map.of("ourOrderStatus", "PENDING", "btcPayStatus", "SETTLED"), null);

    /** What Ollama's /api/chat answers: the model's text sits in message.content. */
    private static void ollamaAnswers(String modelText) {
        String body = JSON.writeValueAsString(Map.of(
                "model", "test-model", "done", true,
                "message", Map.of("role", "assistant", "content", modelText)));
        OLLAMA.stubFor(post(urlEqualTo("/api/chat")).willReturn(okJson(body)));
    }

    @Test
    void goodAnswerIsUsedAndLabelledAsAi() {
        ollamaAnswers("""
                {"explanation": "The customer paid but the shop did not notice.", "nextStep": "Redeliver the webhook."}""");

        Explanation e = explainer().explain(FINDING).orElseThrow();

        assertThat(e.text()).isEqualTo("The customer paid but the shop did not notice.");
        assertThat(e.nextStep()).isEqualTo("Redeliver the webhook.");
        assertThat(e.writtenBy()).isEqualTo("ai:ollama/test-model"); // readers always know it's AI text
    }

    @Test
    void requestSendsOnlyCodeFactsWithFixedTemperatureAndAForcedAnswerShape() {
        ollamaAnswers("""
                {"explanation": "x", "nextStep": "y"}""");

        explainer().explain(FINDING);

        OLLAMA.verify(postRequestedFor(urlEqualTo("/api/chat"))
                .withRequestBody(matchingJsonPath("$.model", equalTo("test-model")))
                .withRequestBody(matchingJsonPath("$.stream", equalTo("false")))
                .withRequestBody(matchingJsonPath("$.options.temperature", equalTo("0")))
                .withRequestBody(matchingJsonPath("$.format.required[0]", equalTo("explanation")))
                .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("system")))
                .withRequestBody(matchingJsonPath("$.messages[1].content",
                        containing("MISSED_PAYMENT"))));
    }

    @Test
    void ollamaNotRunningGivesNoAiText() {
        // Nothing listens on port 1.
        assertThat(explainer(true, "http://localhost:1", Duration.ofSeconds(1)).explain(FINDING)).isEmpty();
    }

    @Test
    void tooSlowGivesNoAiText() {
        OLLAMA.stubFor(post(urlEqualTo("/api/chat")).willReturn(okJson("{}").withFixedDelay(2_000)));

        assertThat(explainer().explain(FINDING)).isEmpty();
    }

    @Test
    void ollamaErrorGivesNoAiText() {
        OLLAMA.stubFor(post(urlEqualTo("/api/chat")).willReturn(aResponse().withStatus(500)));

        assertThat(explainer().explain(FINDING)).isEmpty();
    }

    @Test
    void chattyAnswerThatIsNotJsonGivesNoAiText() {
        ollamaAnswers("Sure! Here is an explanation: the customer paid.");

        assertThat(explainer().explain(FINDING)).isEmpty();
    }

    @Test
    void answerMissingAFieldGivesNoAiText() {
        ollamaAnswers("""
                {"explanation": "Only half an answer."}""");

        assertThat(explainer().explain(FINDING)).isEmpty();
    }

    @Test
    void tooLongAnswerGivesNoAiText() {
        ollamaAnswers("{\"explanation\": \"" + "very long ".repeat(50) + "\", \"nextStep\": \"y\"}");

        assertThat(explainer().explain(FINDING)).isEmpty();
    }

    @Test
    void switchedOffNeverCallsOllama() {
        assertThat(explainer(false, OLLAMA.baseUrl(), Duration.ofSeconds(1)).explain(FINDING)).isEmpty();

        OLLAMA.verify(0, postRequestedFor(urlEqualTo("/api/chat")));
    }
}

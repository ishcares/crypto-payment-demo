package com.ishita.payment.reconciliation.explain;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.ishita.payment.reconciliation.Finding;
import com.ishita.payment.reconciliation.FindingType;

import tools.jackson.databind.json.JsonMapper;

/** Every finding always gets an explanation: the AI's when it works, the template's otherwise. */
class FindingExplanationServiceTest {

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

    private static FindingExplanationService service(boolean aiEnabled, int maxFindings) {
        OllamaProperties props = new OllamaProperties(aiEnabled, OLLAMA.baseUrl(), "test-model",
                Duration.ofSeconds(1), maxFindings, 600);
        return new FindingExplanationService(new OllamaExplainer(props, JSON), new TemplateExplainer(), props);
    }

    private static Finding finding(FindingType type) {
        return new Finding(type, type.severity(), UUID.randomUUID(), "INV", "summary", Map.of(), null);
    }

    private static void ollamaAnswersWell() {
        String content = "{\"explanation\": \"AI text\", \"nextStep\": \"AI step\"}";
        OLLAMA.stubFor(post(urlEqualTo("/api/chat")).willReturn(okJson(JSON.writeValueAsString(
                Map.of("message", Map.of("role", "assistant", "content", content))))));
    }

    @ParameterizedTest
    @EnumSource(FindingType.class)
    void everyKindOfFindingHasATemplate(FindingType type) {
        Explanation e = new TemplateExplainer().explain(finding(type)).orElseThrow();

        assertThat(e.text()).isNotBlank();
        assertThat(e.nextStep()).isNotBlank();
        assertThat(e.writtenBy()).isEqualTo("template");
    }

    @Test
    void aiTextIsUsedWhenTheAiAnswersWell() {
        ollamaAnswersWell();

        List<Finding> out = service(true, 10).explainAll(List.of(finding(FindingType.MISSED_PAYMENT)));

        assertThat(out.getFirst().explanation().text()).isEqualTo("AI text");
        assertThat(out.getFirst().explanation().writtenBy()).isEqualTo("ai:ollama/test-model");
    }

    @Test
    void templateIsUsedWhenTheAiFails() {
        OLLAMA.stubFor(post(urlEqualTo("/api/chat")).willReturn(aResponse().withStatus(500)));

        List<Finding> out = service(true, 10).explainAll(List.of(finding(FindingType.MISSED_PAYMENT)));

        assertThat(out.getFirst().explanation().writtenBy()).isEqualTo("template");
    }

    @Test
    void templateIsUsedWhenTheAiIsSwitchedOff() {
        List<Finding> out = service(false, 10).explainAll(List.of(finding(FindingType.ABANDONED_ORDER)));

        assertThat(out.getFirst().explanation().writtenBy()).isEqualTo("template");
        OLLAMA.verify(0, postRequestedFor(urlEqualTo("/api/chat")));
    }

    @Test
    void onlyTheFirstFewFindingsGoToTheAiSoAReportStaysFast() {
        ollamaAnswersWell();
        List<Finding> five = Arrays.stream(new FindingType[] {
                FindingType.PAID_WITHOUT_PROOF, FindingType.MISSED_PAYMENT, FindingType.MISSED_PAYMENT,
                FindingType.OLD_OPEN_REFUND, FindingType.ABANDONED_ORDER}).map(FindingExplanationServiceTest::finding).toList();

        List<Finding> out = service(true, 2).explainAll(five);

        assertThat(out).extracting(f -> f.explanation().writtenBy())
                .containsExactly("ai:ollama/test-model", "ai:ollama/test-model", "template", "template", "template");
        OLLAMA.verify(2, postRequestedFor(urlEqualTo("/api/chat")));
    }

    @Test
    void explanationsNeverChangeWhatTheCodeFound() {
        ollamaAnswersWell();
        Finding original = new Finding(FindingType.MISSED_PAYMENT, FindingType.Severity.HIGH, UUID.randomUUID(),
                "INV-X", "code summary", Map.of("btcPayStatus", "SETTLED"), null);

        Finding out = service(true, 10).explainAll(List.of(original)).getFirst();

        assertThat(out.type()).isEqualTo(original.type());
        assertThat(out.severity()).isEqualTo(original.severity());
        assertThat(out.orderId()).isEqualTo(original.orderId());
        assertThat(out.invoiceId()).isEqualTo(original.invoiceId());
        assertThat(out.summary()).isEqualTo(original.summary());
        assertThat(out.facts()).isEqualTo(original.facts());
    }
}

package com.ishita.payment.reconciliation.explain;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.ishita.payment.reconciliation.Finding;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks a LOCAL AI model (Ollama, running on this machine) to explain a finding in plain English.
 *
 * Safety rules:
 *  - The AI only writes text for a person to read. It never decides anything: the finding
 *    itself was already found by plain code.
 *  - Payment data never leaves this machine: Ollama runs locally.
 *  - The AI sees only what code produced (finding type, summary, ids, statuses, times).
 *    Text a customer typed (e.g. product names) is never sent, so nobody can hide
 *    instructions for the AI inside an order ("prompt injection").
 *  - The answer must be JSON with two short, non-empty fields. Anything else (bad JSON,
 *    too long, timeout, Ollama not running) -> no AI text, and the caller uses the template.
 */
@Component
public class OllamaExplainer implements FindingExplainer {

    private static final Logger log = LoggerFactory.getLogger(OllamaExplainer.class);

    static final String SYSTEM_PROMPT = """
            You explain findings from a payment reconciliation report to a shop owner who is not technical.
            The shop accepts Bitcoin through BTCPay Server. Each finding was found by exact code checks.
            Rules:
            - Use ONLY the facts given. Do not invent amounts, names, dates or causes.
            - Do not tell anyone to send or move money automatically; suggest what a person should check.
            - "explanation": 2 or 3 short sentences on what this finding means and why it matters.
            - "nextStep": 1 short sentence with what the shop owner could check or do next.
            Answer in JSON with exactly the keys "explanation" and "nextStep".""";

    /** JSON schema Ollama uses to force the answer's shape ("structured outputs"). */
    private static final Map<String, Object> ANSWER_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "explanation", Map.of("type", "string"),
                    "nextStep", Map.of("type", "string")),
            "required", List.of("explanation", "nextStep"));

    private final OllamaProperties properties;
    private final JsonMapper jsonMapper;
    private final RestClient restClient;

    public OllamaExplainer(OllamaProperties properties, JsonMapper jsonMapper) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.restClient = buildRestClient(properties);
    }

    private static RestClient buildRestClient(OllamaProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2)) // local: if it isn't there in 2 s, it isn't running
                .version(HttpClient.Version.HTTP_1_1)  // same reason as for BTCPay: no HTTP/2 upgrade on http://
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.timeout());
        return RestClient.builder()
                .requestFactory(requestFactory)
                .baseUrl(properties.baseUrl())
                .build();
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    public String writtenBy() {
        return "ai:ollama/" + properties.model();
    }

    @Override
    public Optional<Explanation> explain(Finding finding) {
        if (!properties.enabled()) {
            return Optional.empty();
        }
        try {
            String reply = restClient.post()
                    .uri("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request(finding))
                    .retrieve()
                    .body(String.class);
            return parse(reply);
        } catch (RestClientException | JacksonException e) {
            // Down, slow or confused: not an error for the report, just no AI text this time.
            log.warn("Local AI could not explain a {} finding: {}", finding.type(), e.getMessage());
            return Optional.empty();
        }
    }

    private Map<String, Object> request(Finding finding) {
        // Only values produced by our own code. No customer-typed text (see class comment).
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("type", finding.type().name());
        facts.put("severity", finding.severity().name());
        facts.put("summary", finding.summary());
        facts.put("facts", finding.facts());

        return Map.of(
                "model", properties.model(),
                "stream", false,
                "format", ANSWER_SCHEMA,
                "options", Map.of("temperature", 0), // as repeatable as a language model gets
                "messages", List.of(
                        Map.of("role", "system", "content", SYSTEM_PROMPT),
                        Map.of("role", "user", "content", jsonMapper.writeValueAsString(facts))));
    }

    /** Accept only a well-formed, short answer; anything else counts as "no AI text". */
    Optional<Explanation> parse(String reply) {
        if (reply == null) {
            return Optional.empty();
        }
        JsonNode content = jsonMapper.readTree(reply).path("message").path("content");
        if (!content.isString()) {
            log.warn("Local AI reply had no message content");
            return Optional.empty();
        }
        JsonNode answer = jsonMapper.readTree(content.asString());
        String text = answer.path("explanation").asString("").trim();
        String nextStep = answer.path("nextStep").asString("").trim();
        if (text.isEmpty() || nextStep.isEmpty()) {
            log.warn("Local AI answer was missing a field");
            return Optional.empty();
        }
        if (text.length() > properties.maxLength() || nextStep.length() > properties.maxLength()) {
            log.warn("Local AI answer was too long ({} / {} characters)", text.length(), nextStep.length());
            return Optional.empty();
        }
        return Optional.of(new Explanation(text, nextStep, writtenBy()));
    }
}

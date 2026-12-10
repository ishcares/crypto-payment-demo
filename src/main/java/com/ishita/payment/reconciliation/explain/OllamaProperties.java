package com.ishita.payment.reconciliation.explain;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed view of the "explainer.ollama.*" settings: a local AI (https://ollama.com) that writes
 * friendlier explanations. Off by default, so the app and its tests never need it.
 *
 * @param enabled     use the local AI at all
 * @param baseUrl     where Ollama listens
 * @param model       which installed model to use
 * @param timeout     how long to wait for one explanation (a local model can be slow,
 *                    especially the first call while it loads)
 * @param maxFindings at most this many findings per report get AI text; the rest use templates,
 *                    so one report can't take minutes
 * @param maxLength   longest accepted answer (characters per field); longer answers are rejected
 */
@ConfigurationProperties(prefix = "explainer.ollama")
public record OllamaProperties(boolean enabled, String baseUrl, String model, Duration timeout,
                               int maxFindings, int maxLength) {

    public OllamaProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "http://localhost:11434" : baseUrl;
        model = model == null || model.isBlank() ? "llama3.2:3b" : model;
        timeout = timeout == null ? Duration.ofSeconds(60) : timeout;
        maxFindings = maxFindings <= 0 ? 10 : maxFindings;
        maxLength = maxLength <= 0 ? 600 : maxLength;
    }
}

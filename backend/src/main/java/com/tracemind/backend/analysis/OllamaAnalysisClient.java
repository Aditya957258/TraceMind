package com.tracemind.backend.analysis;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public class OllamaAnalysisClient implements AiAnalysisClient {

    private final RestClient restClient;
    private final String model;
    private final boolean configured;

    OllamaAnalysisClient(
            RestClient restClient,
            String model,
            boolean configured) {
        this.restClient = restClient;
        this.model = model;
        this.configured = configured;
    }

    @Override
    public boolean isConfigured() {
        return configured;
    }

    public String getModel() {
        return model;
    }

    @Override
    public String generateStructuredText(
            String instructions,
            String input,
            String schemaName,
            Map<String, Object> schema) {

        if (!configured) {
            throw new IllegalStateException("Ollama is not configured.");
        }

        if (instructions == null || instructions.isBlank()
                || input == null || input.isBlank()
                || schema == null || schema.isEmpty()) {
            throw new IllegalArgumentException(
                    "Ollama instructions, input, and schema are required."
            );
        }

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("stream", false);
        request.put("format", schema);
        request.put("messages", List.of(
                Map.of("role", "system", "content", instructions),
                Map.of("role", "user", "content", input)
        ));
        request.put("options", Map.of("temperature", 0));

        try {
            Map<?, ?> response = restClient.post()
                    .uri("/api/chat")
                    .body(request)
                    .retrieve()
                    .body(Map.class);

            if (response == null) {
                throw new IllegalStateException(
                        "Ollama returned an empty response."
                );
            }

            Object messageObject = response.get("message");
            if (!(messageObject instanceof Map<?, ?> message)) {
                throw new IllegalStateException(
                        "Ollama response did not contain a message."
                );
            }

            Object content = message.get("content");
            if (!(content instanceof String text) || text.isBlank()) {
                throw new IllegalStateException(
                        "Ollama returned empty analysis content."
                );
            }

            return text;
        } catch (RestClientException exception) {
            throw new IllegalStateException(
                    "Ollama request failed: " +
                    exception.getClass().getSimpleName(),
                    exception
            );
        }
    }
}

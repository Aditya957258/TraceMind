package com.tracemind.backend.analysis;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

public class OpenAIAnalysisClient implements AiAnalysisClient {

    private static final int MAX_INPUT_CHARACTERS = 140_000;
    private static final int MAX_OUTPUT_CHARACTERS = 65_536;
    private static final int MAX_OUTPUT_TOKENS = 4_000;

    private final RestClient restClient;
    private final String model;
    private final boolean configured;

    OpenAIAnalysisClient(
            RestClient restClient,
            String model,
            boolean configured) {
        this.restClient = restClient;
        this.model = model;
        this.configured = configured;
    }

    public boolean isConfigured() {
        return configured;
    }

    public String getModel() {
        return model;
    }

    public String generateText(String instructions, String input) {
        validateRequest(instructions, input);

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("instructions", instructions);
        request.put("input", input);

        return sendRequest(request);
    }

    public String generateStructuredText(
            String instructions,
            String input,
            String schemaName,
            Map<String, Object> schema) {

        validateRequest(instructions, input);

        if (schemaName == null
                || !schemaName.matches("[a-zA-Z0-9_-]{1,64}")) {
            throw new IllegalArgumentException(
                    "A valid structured output schema name is required."
            );
        }

        if (schema == null || schema.isEmpty()) {
            throw new IllegalArgumentException(
                    "A structured output schema is required."
            );
        }

        Map<String, Object> format = new LinkedHashMap<>();
        format.put("type", "json_schema");
        format.put("name", schemaName);
        format.put("strict", true);
        format.put("schema", schema);

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("instructions", instructions);
        request.put("input", input);
        request.put("max_output_tokens", MAX_OUTPUT_TOKENS);
        request.put("text", Map.of("format", format));

        return sendRequest(request);
    }

    private void validateRequest(String instructions, String input) {
        if (!configured) {
            throw new OpenAIClientException(
                    "OpenAI is not configured. Set OPENAI_API_KEY.",
                    null
            );
        }

        if (instructions == null || instructions.isBlank()
                || input == null || input.isBlank()) {
            throw new IllegalArgumentException(
                    "OpenAI instructions and input must not be blank."
            );
        }

        if (input.length() > MAX_INPUT_CHARACTERS) {
            throw new IllegalArgumentException(
                    "OpenAI input exceeds the permitted character limit."
            );
        }
    }

    private String sendRequest(Map<String, Object> request) {
        try {
            Map<?, ?> response = restClient.post()
                    .uri("/responses")
                    .body(request)
                    .retrieve()
                    .body(Map.class);

            return extractText(response);

        } catch (RestClientResponseException ex) {
            HttpStatusCode status = ex.getStatusCode();

            throw new OpenAIClientException(
                    "OpenAI request failed with HTTP "
                            + status.value() + ".",
                    status
            );

        } catch (RestClientException ex) {
            throw new OpenAIClientException(
                    "Unable to connect to the OpenAI API.",
                    null
            );
        }
    }

    private String extractText(Map<?, ?> response) {
        if (response == null) {
            throw new OpenAIClientException(
                    "OpenAI returned an empty response.",
                    null
            );
        }

        if (!"completed".equals(response.get("status"))) {
            throw new OpenAIClientException(
                    "OpenAI response was not completed.",
                    null
            );
        }

        Object output = response.get("output");

        if (!(output instanceof List<?> items)) {
            throw new OpenAIClientException(
                    "OpenAI returned an unexpected response format.",
                    null
            );
        }

        StringBuilder text = new StringBuilder();

        for (Object item : items) {
            if (!(item instanceof Map<?, ?> itemMap)) {
                continue;
            }

            Object content = itemMap.get("content");

            if (!(content instanceof List<?> contentItems)) {
                continue;
            }

            for (Object contentItem : contentItems) {
                if (!(contentItem instanceof Map<?, ?> contentMap)) {
                    continue;
                }

                Object type = contentMap.get("type");

                if ("refusal".equals(type)) {
                    throw new OpenAIClientException(
                            "OpenAI refused the analysis request.",
                            null
                    );
                }

                Object value = contentMap.get("text");

                if ("output_text".equals(type)
                        && value instanceof String contentText
                        && !contentText.isBlank()) {

                    if (text.length() + contentText.length()
                            > MAX_OUTPUT_CHARACTERS) {
                        throw new OpenAIClientException(
                                "OpenAI response exceeded the permitted size.",
                                null
                        );
                    }

                    if (!text.isEmpty()) {
                        text.append('\n');
                    }

                    text.append(contentText);
                }
            }
        }

        String result = text.toString().trim();

        if (result.isEmpty()) {
            throw new OpenAIClientException(
                    "OpenAI returned no usable text output.",
                    null
            );
        }

        return result;
    }

    public static class OpenAIClientException extends RuntimeException {

        private final HttpStatusCode statusCode;

        public OpenAIClientException(
                String message,
                HttpStatusCode statusCode) {
            super(message);
            this.statusCode = statusCode;
        }

        public HttpStatusCode getStatusCode() {
            return statusCode;
        }
    }
}

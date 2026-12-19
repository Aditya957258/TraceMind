package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAIClientConfigurationTest {

    private final OpenAIClientConfiguration configuration =
            new OpenAIClientConfiguration();

    @Test
    void createsUnconfiguredClientWhenApiKeyIsMissing() {
        OpenAIAnalysisClient client =
                configuration.openAIAnalysisClient("", "test-model");

        assertFalse(client.isConfigured());
        assertEquals("test-model", client.getModel());
    }

    @Test
    void createsConfiguredClientWhenApiKeyIsPresent() {
        OpenAIAnalysisClient client =
                configuration.openAIAnalysisClient(
                        "test-secret",
                        "custom-model"
                );

        assertTrue(client.isConfigured());
        assertEquals("custom-model", client.getModel());
    }

    @Test
    void rejectsBlankModelConfiguration() {
        assertThrows(
                IllegalStateException.class,
                () -> configuration.openAIAnalysisClient("", " ")
        );
    }

    @Test
    void treatsWhitespaceOnlyApiKeyAsMissing() {
        OpenAIAnalysisClient client =
                configuration.openAIAnalysisClient("   ", "test-model");

        assertFalse(client.isConfigured());
    }
}

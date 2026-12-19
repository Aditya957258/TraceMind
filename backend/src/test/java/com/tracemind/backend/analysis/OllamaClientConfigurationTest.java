package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OllamaClientConfigurationTest {

    private final OllamaClientConfiguration configuration =
            new OllamaClientConfiguration();

    @Test
    void createsConfiguredClientWithSuppliedSettings() {
        OllamaAnalysisClient client =
                configuration.ollamaAnalysisClient(
                        "http://localhost:11434",
                        "qwen2.5-coder:7b"
                );

        assertTrue(client.isConfigured());
        assertEquals("qwen2.5-coder:7b", client.getModel());
    }

    @Test
    void trimsBaseUrlAndModelSettings() {
        OllamaAnalysisClient client =
                configuration.ollamaAnalysisClient(
                        " http://localhost:11434 ",
                        " qwen2.5-coder:7b "
                );

        assertEquals("qwen2.5-coder:7b", client.getModel());
    }

    @Test
    void rejectsBlankBaseUrl() {
        assertThrows(
                IllegalStateException.class,
                () -> configuration.ollamaAnalysisClient(
                        " ",
                        "qwen2.5-coder:7b"
                )
        );
    }

    @Test
    void rejectsBlankModel() {
        assertThrows(
                IllegalStateException.class,
                () -> configuration.ollamaAnalysisClient(
                        "http://localhost:11434",
                        " "
                )
        );
    }
}

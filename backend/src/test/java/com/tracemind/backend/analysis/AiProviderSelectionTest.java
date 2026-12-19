package com.tracemind.backend.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

class AiProviderSelectionTest {

    @Test
    void defaultsToOllamaWhenProviderIsMissing() {
        try (var context = createContext(Map.of())) {
            assertEquals(
                    1,
                    context.getBeansOfType(AiAnalysisClient.class).size()
            );
            assertInstanceOf(
                    OllamaAnalysisClient.class,
                    context.getBean(AiAnalysisClient.class)
            );
        }
    }

    @Test
    void selectsOllamaWhenExplicitlyConfigured() {
        try (var context = createContext(
                Map.of("tracemind.ai.provider", "ollama"))) {
            assertEquals(
                    1,
                    context.getBeansOfType(AiAnalysisClient.class).size()
            );
            assertInstanceOf(
                    OllamaAnalysisClient.class,
                    context.getBean(AiAnalysisClient.class)
            );
        }
    }

    @Test
    void selectsOpenAiWhenExplicitlyConfigured() {
        try (var context = createContext(
                Map.of("tracemind.ai.provider", "openai"))) {
            assertEquals(
                    1,
                    context.getBeansOfType(AiAnalysisClient.class).size()
            );
            assertInstanceOf(
                    OpenAIAnalysisClient.class,
                    context.getBean(AiAnalysisClient.class)
            );
        }
    }

    private AnnotationConfigApplicationContext createContext(
            Map<String, Object> properties) {

        var context = new AnnotationConfigApplicationContext();

        context.getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource("test", properties));

        context.register(
                OllamaClientConfiguration.class,
                OpenAIClientConfiguration.class
        );

        context.refresh();
        return context;
    }
}

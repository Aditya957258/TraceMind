package com.tracemind.backend.analysis;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "tracemind.ai",
        name = "provider",
        havingValue = "ollama",
        matchIfMissing = true
)
public class OllamaClientConfiguration {

    @Bean
    public OllamaAnalysisClient ollamaAnalysisClient(
            @Value("${OLLAMA_BASE_URL:http://localhost:11434}") String baseUrl,
            @Value("${OLLAMA_MODEL:qwen2.5-coder:7b}") String model) {

        if (baseUrl == null || baseUrl.isBlank()
                || model == null || model.isBlank()) {
            throw new IllegalStateException(
                    "Ollama base URL and model must not be blank."
            );
        }

        SimpleClientHttpRequestFactory factory =
                new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(180));

        RestClient client = RestClient.builder()
                .baseUrl(baseUrl.trim())
                .requestFactory(factory)
                .defaultHeader(
                        "Accept",
                        MediaType.APPLICATION_JSON_VALUE
                )
                .defaultHeader(
                        "Content-Type",
                        MediaType.APPLICATION_JSON_VALUE
                )
                .build();

        return new OllamaAnalysisClient(client, model.trim(), true);
    }
}

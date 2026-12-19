package com.tracemind.backend.analysis;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "tracemind.ai",
        name = "provider",
        havingValue = "openai"
)
public class OpenAIClientConfiguration {

    private static final String OPENAI_BASE_URL =
            "https://api.openai.com/v1";

    private static final Duration CONNECT_TIMEOUT =
            Duration.ofSeconds(5);

    private static final Duration READ_TIMEOUT =
            Duration.ofSeconds(60);

    @Bean
    public OpenAIAnalysisClient openAIAnalysisClient(
            @Value("${OPENAI_API_KEY:}") String apiKey,
            @Value("${OPENAI_MODEL:gpt-4.1-mini}") String model) {

        String normalizedKey = apiKey == null ? "" : apiKey.trim();
        String normalizedModel = model == null ? "" : model.trim();

        if (normalizedModel.isBlank()) {
            throw new IllegalStateException(
                    "OPENAI_MODEL must not be blank."
            );
        }

        SimpleClientHttpRequestFactory requestFactory =
                new SimpleClientHttpRequestFactory();

        requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
        requestFactory.setReadTimeout(READ_TIMEOUT);

        RestClient.Builder openAIBuilder = RestClient.builder()
                .baseUrl(OPENAI_BASE_URL)
                .requestFactory(requestFactory)
                .defaultHeader(
                        HttpHeaders.ACCEPT,
                        MediaType.APPLICATION_JSON_VALUE
                )
                .defaultHeader(
                        HttpHeaders.CONTENT_TYPE,
                        MediaType.APPLICATION_JSON_VALUE
                );

        boolean configured = !normalizedKey.isBlank();

        if (configured) {
            openAIBuilder.defaultHeader(
                    HttpHeaders.AUTHORIZATION,
                    "Bearer " + normalizedKey
            );
        }

        return new OpenAIAnalysisClient(
                openAIBuilder.build(),
                normalizedModel,
                configured
        );
    }
}

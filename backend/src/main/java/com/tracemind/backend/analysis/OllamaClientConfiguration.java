package com.tracemind.backend.analysis;

import java.net.InetSocketAddress;
import java.net.Proxy;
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
            @Value("${OLLAMA_MODEL:qwen2.5-coder:7b}") String model,
            @Value("${OLLAMA_SOCKS5_PROXY:}") String socks5Proxy) {

        return createClient(baseUrl, model, socks5Proxy);
    }

    // Retained for existing tests and callers.
    OllamaAnalysisClient ollamaAnalysisClient(String baseUrl, String model) {
        return createClient(baseUrl, model, "");
    }

    private OllamaAnalysisClient createClient(
            String baseUrl,
            String model,
            String socks5Proxy) {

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

        if (socks5Proxy != null && !socks5Proxy.isBlank()) {
            factory.setProxy(parseSocks5Proxy(socks5Proxy.trim()));
        }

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

    private Proxy parseSocks5Proxy(String proxySetting) {
        int separator = proxySetting.lastIndexOf(':');

        if (separator <= 0 || separator == proxySetting.length() - 1) {
            throw new IllegalStateException(
                    "OLLAMA_SOCKS5_PROXY must use host:port format."
            );
        }

        String host = proxySetting.substring(0, separator).trim();
        String portText = proxySetting.substring(separator + 1).trim();

        try {
            int port = Integer.parseInt(portText);

            if (host.isBlank() || port < 1 || port > 65535) {
                throw new IllegalArgumentException();
            }

            return new Proxy(
                    Proxy.Type.SOCKS,
                    new InetSocketAddress(host, port)
            );
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "OLLAMA_SOCKS5_PROXY must contain a valid host and port.",
                    exception
            );
        }
    }
}

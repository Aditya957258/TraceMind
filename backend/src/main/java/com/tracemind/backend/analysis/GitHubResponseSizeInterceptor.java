package com.tracemind.backend.analysis;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

final class GitHubResponseSizeInterceptor
        implements ClientHttpRequestInterceptor {

    static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    @Override
    public ClientHttpResponse intercept(
            HttpRequest request,
            byte[] body,
            ClientHttpRequestExecution execution)
            throws IOException {

        ClientHttpResponse response =
                execution.execute(request, body);

        try {
            if (response.getHeaders().getContentLength()
                    > MAX_RESPONSE_BYTES) {
                throw oversizedResponse();
            }

            byte[] payload = response.getBody()
                    .readNBytes(MAX_RESPONSE_BYTES + 1);

            if (payload.length > MAX_RESPONSE_BYTES) {
                throw oversizedResponse();
            }

            HttpStatusCode status = response.getStatusCode();
            String statusText = response.getStatusText();

            HttpHeaders headers = new HttpHeaders();
            headers.putAll(response.getHeaders());

            return new ClientHttpResponse() {

                private final InputStream input =
                        new ByteArrayInputStream(payload);

                @Override
                public HttpStatusCode getStatusCode() {
                    return status;
                }

                @Override
                public String getStatusText() {
                    return statusText;
                }

                @Override
                public HttpHeaders getHeaders() {
                    return headers;
                }

                @Override
                public InputStream getBody() {
                    return input;
                }

                @Override
                public void close() {
                    // Original upstream response is already closed.
                }
            };

        } finally {
            response.close();
        }
    }

    private IOException oversizedResponse() {
        return new IOException(
                "GitHub response exceeded the permitted size.");
    }
}

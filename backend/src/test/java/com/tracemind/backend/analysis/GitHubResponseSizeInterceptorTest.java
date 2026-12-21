package com.tracemind.backend.analysis;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GitHubResponseSizeInterceptorTest {

    private static final int LIMIT =
            GitHubResponseSizeInterceptor.MAX_RESPONSE_BYTES;

    private final GitHubResponseSizeInterceptor interceptor =
            new GitHubResponseSizeInterceptor();

    private ClientHttpResponse response(
            byte[] payload, long declaredLength)
            throws IOException {

        var response = mock(ClientHttpResponse.class);
        var headers = new HttpHeaders();

        if (declaredLength >= 0) {
            headers.setContentLength(declaredLength);
        }

        when(response.getHeaders()).thenReturn(headers);
        when(response.getStatusCode()).thenReturn(HttpStatus.OK);
        when(response.getStatusText()).thenReturn("OK");
        when(response.getBody()).thenReturn(
                new ByteArrayInputStream(payload));

        return response;
    }

    private ClientHttpResponse execute(ClientHttpResponse response)
            throws IOException {

        return interceptor.intercept(
                mock(HttpRequest.class),
                new byte[0],
                (request, body) -> response);
    }

    @Test
    void preservesNormalResponse() throws IOException {
        byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);
        var upstream = response(payload, payload.length);

        try (var result = execute(upstream)) {
            assertArrayEquals(payload,
                    result.getBody().readAllBytes());
            assertEquals(HttpStatus.OK, result.getStatusCode());
            assertEquals(payload.length,
                    result.getHeaders().getContentLength());
        }

        verify(upstream).close();
    }

    @Test
    void rejectsOversizedDeclaredLengthBeforeReading()
            throws IOException {

        var upstream = response(new byte[0], LIMIT + 1L);

        assertThrows(IOException.class,
                () -> execute(upstream));

        verify(upstream, never()).getBody();
        verify(upstream).close();
    }

    @Test
    void rejectsOversizedBodyWithoutContentLength()
            throws IOException {

        var upstream = response(new byte[LIMIT + 1], -1);

        assertThrows(IOException.class,
                () -> execute(upstream));

        verify(upstream).close();
    }

    @Test
    void acceptsExactSizeBoundary() throws IOException {
        var upstream = response(new byte[LIMIT], LIMIT);

        try (var result = execute(upstream)) {
            assertEquals(LIMIT,
                    result.getBody().readAllBytes().length);
        }

        verify(upstream).close();
    }

    @Test
    void rejectsUnderreportedContentLength()
            throws IOException {

        var upstream = response(new byte[LIMIT + 1], 100);

        assertThrows(IOException.class,
                () -> execute(upstream));

        verify(upstream).close();
    }

    @Test
    void closesResponseWhenReadingFails() throws IOException {
        var upstream = response(new byte[0], -1);

        when(upstream.getBody()).thenThrow(
                new IOException("Simulated upstream failure"));

        assertThrows(IOException.class,
                () -> execute(upstream));

        verify(upstream).close();
    }

    @Test
    void preservesUpstreamErrorStatus() throws IOException {
        var upstream = response(new byte[0], 0);

        when(upstream.getStatusCode())
                .thenReturn(HttpStatus.TOO_MANY_REQUESTS);

        try (var result = execute(upstream)) {
            assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                    result.getStatusCode());
        }

        verify(upstream).close();
    }
}

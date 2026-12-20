package com.tracemind.backend.analysis;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class OllamaAnalysisClientTest {

    private record Fixture(
            OllamaAnalysisClient client,
            MockRestServiceServer server) {}

    private Fixture createFixture(boolean configured) {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://localhost:11434");

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        OllamaAnalysisClient client = new OllamaAnalysisClient(
                builder.build(),
                "qwen2.5-coder:7b",
                configured
        );

        return new Fixture(client, server);
    }

    @Test
    void reportsConfigurationStateAndModel() {
        Fixture configured = createFixture(true);
        Fixture unconfigured = createFixture(false);

        assertTrue(configured.client().isConfigured());
        assertFalse(unconfigured.client().isConfigured());
        assertEquals("qwen2.5-coder:7b", configured.client().getModel());
    }

    @Test
    void sendsStructuredChatRequestAndExtractsContent() {
        Fixture fixture = createFixture(true);

        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "findings", Map.of("type", "array")
                )
        );

        fixture.server().expect(requestTo(
                        "http://localhost:11434/api/chat"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "model": "qwen2.5-coder:7b",
                          "stream": false,
                          "format": {
                            "type": "object",
                            "properties": {
                              "findings": {
                                "type": "array"
                              }
                            }
                          },
                          "messages": [
                            {
                              "role": "system",
                              "content": "Analyze safely"
                            },
                            {
                              "role": "user",
                              "content": "Review this change"
                            }
                          ],
                          "options": {
                            "temperature": 0
                          }
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "message": {
                            "role": "assistant",
                            "content": "{\\"findings\\":[]}"
                          },
                          "done": true
                        }
                        """, MediaType.APPLICATION_JSON));

        assertEquals(
                "{\"findings\":[]}",
                fixture.client().generateStructuredText(
                        "Analyze safely",
                        "Review this change",
                        "tracemind_change_risk",
                        schema
                )
        );

        fixture.server().verify();
    }

    @Test
    void rejectsRequestsWhenOllamaIsNotConfigured() {
        Fixture fixture = createFixture(false);

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        "Input",
                        "schema",
                        Map.of("type", "object")
                )
        );

        assertTrue(exception.getMessage().contains("not configured"));
        fixture.server().verify();
    }

    @Test
    void rejectsBlankInstructionsInputOrEmptySchema() {
        Fixture fixture = createFixture(true);
        Map<String, Object> schema = Map.of("type", "object");

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.client().generateStructuredText(
                        " ", "Input", "schema", schema)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions", "", "schema", schema)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions", "Input", "schema", Map.of())
        );

        fixture.server().verify();
    }

    @Test
    void rejectsNullResponse() {
        Fixture fixture = createFixture(true);

        fixture.server().expect(requestTo(
                        "http://localhost:11434/api/chat"))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));

        assertThrows(
                IllegalStateException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        "Input",
                        "schema",
                        Map.of("type", "object")
                )
        );

        fixture.server().verify();
    }

    @Test
    void rejectsResponseWithoutMessage() {
        Fixture fixture = createFixture(true);

        fixture.server().expect(requestTo(
                        "http://localhost:11434/api/chat"))
                .andRespond(withSuccess("""
                        {"done":true}
                        """, MediaType.APPLICATION_JSON));

        assertThrows(
                IllegalStateException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        "Input",
                        "schema",
                        Map.of("type", "object")
                )
        );

        fixture.server().verify();
    }

    @Test
    void rejectsEmptyMessageContent() {
        Fixture fixture = createFixture(true);

        fixture.server().expect(requestTo(
                        "http://localhost:11434/api/chat"))
                .andRespond(withSuccess("""
                        {
                          "message": {
                            "role": "assistant",
                            "content": " "
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        assertThrows(
                IllegalStateException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        "Input",
                        "schema",
                        Map.of("type", "object")
                )
        );

        fixture.server().verify();
    }

    @Test
    void doesNotExposeProviderErrorBody() {
        Fixture fixture = createFixture(true);

        fixture.server().expect(requestTo(
                        "http://localhost:11434/api/chat"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"error":"sensitive-provider-detail"}
                                """));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        "Input",
                        "schema",
                        Map.of("type", "object")
                )
        );

        assertTrue(exception.getMessage().contains("request failed"));
        assertFalse(exception.getMessage().contains(
                "sensitive-provider-detail"));
        assertTrue(exception.getCause() instanceof RestClientException);

        fixture.server().verify();
    }
}

package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import org.springframework.http.HttpMethod;

class OpenAIAnalysisClientTest {

    private record Fixture(
            OpenAIAnalysisClient client,
            MockRestServiceServer server) {}

    private Fixture createFixture(boolean configured) {
        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        OpenAIAnalysisClient client = new OpenAIAnalysisClient(
                builder.baseUrl("https://api.openai.com/v1").build(),
                "test-model",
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
        assertEquals("test-model", configured.client().getModel());
    }

    @Test
    void sendsAuthenticatedResponsesApiRequestAndExtractsText() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://api.openai.com/v1")
                .defaultHeader("Authorization", "Bearer test-token");

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        OpenAIAnalysisClient client = new OpenAIAnalysisClient(
                builder.build(),
                "test-model",
                true
        );

        server.expect(requestTo(
                        "https://api.openai.com/v1/responses"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(
                        "Authorization",
                        "Bearer test-token"
                ))
                .andExpect(content().json("""
                        {
                          "model": "test-model",
                          "instructions": "Analyze safely",
                          "input": "Review this change"
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "status": "completed",
                          "output": [
                            {
                              "type": "message",
                              "content": [
                                {
                                  "type": "output_text",
                                  "text": "Potential validation issue."
                                }
                              ]
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        assertEquals(
                "Potential validation issue.",
                client.generateText(
                        "Analyze safely",
                        "Review this change"
                )
        );

        server.verify();
    }

    @Test
    void rejectsRequestsWhenApiKeyIsNotConfigured() {
        Fixture fixture = createFixture(false);

        OpenAIAnalysisClient.OpenAIClientException exception =
                assertThrows(
                        OpenAIAnalysisClient.OpenAIClientException.class,
                        () -> fixture.client().generateText(
                                "Instructions",
                                "Input"
                        )
                );

        assertTrue(exception.getMessage().contains("OPENAI_API_KEY"));
        fixture.server().verify();
    }

    @Test
    void rejectsBlankInstructionsOrInput() {
        Fixture fixture = createFixture(true);

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.client().generateText("", "Input")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.client().generateText("Instructions", " ")
        );

        fixture.server().verify();
    }

    @Test
    void doesNotExposeProviderErrorBodyOrCredentials() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://api.openai.com/v1");

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        OpenAIAnalysisClient client = new OpenAIAnalysisClient(
                builder.build(),
                "test-model",
                true
        );

        server.expect(requestTo("https://api.openai.com/v1/responses"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {
                                  "error": {
                                    "message": "sensitive-provider-detail"
                                  }
                                }
                                """));

        OpenAIAnalysisClient.OpenAIClientException exception =
                assertThrows(
                        OpenAIAnalysisClient.OpenAIClientException.class,
                        () -> client.generateText("Instructions", "Input")
                );

        assertEquals(
                HttpStatus.TOO_MANY_REQUESTS,
                exception.getStatusCode()
        );
        assertTrue(exception.getMessage().contains("429"));
        assertFalse(exception.getMessage().contains("sensitive-provider-detail"));

        server.verify();
    }

    @Test
    void rejectsUnexpectedResponsesWithoutInventingText() {
        Fixture fixture = createFixture(true);

        fixture.server().expect(requestTo(
                        "https://api.openai.com/v1/responses"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "status": "completed",
                          "output": []
                        }
                        """, MediaType.APPLICATION_JSON));

        assertThrows(
                OpenAIAnalysisClient.OpenAIClientException.class,
                () -> fixture.client().generateText(
                        "Instructions",
                        "Input"
                )
        );

        fixture.server().verify();
    }

    @Test
    void rejectsIncompleteResponseEvenWhenTextIsPresent() {
        assertRejectedResponse("""
                {
                  "status": "incomplete",
                  "output": [
                    {
                      "type": "message",
                      "content": [
                        {
                          "type": "output_text",
                          "text": "Unverified partial result."
                        }
                      ]
                    }
                  ]
                }
                """);
    }

    @Test
    void rejectsFailedResponse() {
        assertRejectedResponse("""
                {
                  "status": "failed",
                  "output": []
                }
                """);
    }

    @Test
    void rejectsResponseWithMissingStatus() {
        assertRejectedResponse("""
                {
                  "output": [
                    {
                      "type": "message",
                      "content": [
                        {
                          "type": "output_text",
                          "text": "Unexpected result."
                        }
                      ]
                    }
                  ]
                }
                """);
    }

    @Test
    void rejectsRefusalContent() {
        assertRejectedResponse("""
                {
                  "status": "completed",
                  "output": [
                    {
                      "type": "message",
                      "content": [
                        {
                          "type": "refusal",
                          "refusal": "Request refused."
                        }
                      ]
                    }
                  ]
                }
                """);
    }

    private void assertRejectedResponse(String responseBody) {
        Fixture fixture = createFixture(true);

        fixture.server().expect(requestTo(
                        "https://api.openai.com/v1/responses"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        responseBody,
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(
                OpenAIAnalysisClient.OpenAIClientException.class,
                () -> fixture.client().generateText(
                        "Instructions",
                        "Input"
                )
        );

        fixture.server().verify();
    }


    @Test
    void structuredRequestUsesStrictJsonSchemaAndOutputTokenLimit() {
        Fixture fixture = createFixture(true);

        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "findings", Map.of(
                                "type", "array",
                                "items", Map.of("type", "string")
                        )
                ),
                "required", List.of("findings"),
                "additionalProperties", false
        );

        fixture.server().expect(requestTo(
                        "https://api.openai.com/v1/responses"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "model": "test-model",
                          "instructions": "Analyze safely",
                          "input": "Review this change",
                          "max_output_tokens": 4000,
                          "text": {
                            "format": {
                              "type": "json_schema",
                              "name": "tracemind_risk",
                              "strict": true,
                              "schema": {
                                "type": "object",
                                "properties": {
                                  "findings": {
                                    "type": "array",
                                    "items": {
                                      "type": "string"
                                    }
                                  }
                                },
                                "required": ["findings"],
                                "additionalProperties": false
                              }
                            }
                          }
                        }
                        """))
                .andRespond(withSuccess("""
                        {
                          "status": "completed",
                          "output": [
                            {
                              "type": "message",
                              "content": [
                                {
                                  "type": "output_text",
                                  "text": "{\\\"findings\\\":[]}"
                                }
                              ]
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        assertEquals(
                "{\"findings\":[]}",
                fixture.client().generateStructuredText(
                        "Analyze safely",
                        "Review this change",
                        "tracemind_risk",
                        schema
                )
        );

        fixture.server().verify();
    }

    @Test
    void rejectsInvalidStructuredSchemaArguments() {
        Fixture fixture = createFixture(true);

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        "Input",
                        "invalid schema name",
                        Map.of("type", "object")
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        "Input",
                        "valid_name",
                        Map.of()
                )
        );

        fixture.server().verify();
    }

    @Test
    void rejectsOversizedInputBeforeSendingRequest() {
        Fixture fixture = createFixture(true);

        String oversizedInput = "x".repeat(140_001);

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        oversizedInput,
                        "tracemind_risk",
                        Map.of("type", "object")
                )
        );

        fixture.server().verify();
    }

    @Test
    void rejectsOversizedProviderOutput() {
        Fixture fixture = createFixture(true);

        String oversizedText = "x".repeat(65_537);

        String responseBody = """
                {
                  "status": "completed",
                  "output": [
                    {
                      "type": "message",
                      "content": [
                        {
                          "type": "output_text",
                          "text": "%s"
                        }
                      ]
                    }
                  ]
                }
                """.formatted(oversizedText);

        fixture.server().expect(requestTo(
                        "https://api.openai.com/v1/responses"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        responseBody,
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(
                OpenAIAnalysisClient.OpenAIClientException.class,
                () -> fixture.client().generateStructuredText(
                        "Instructions",
                        "Input",
                        "tracemind_risk",
                        Map.of("type", "object")
                )
        );

        fixture.server().verify();
    }

}

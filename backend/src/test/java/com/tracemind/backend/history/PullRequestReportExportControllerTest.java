package com.tracemind.backend.history;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class PullRequestReportExportControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private final PullRequestReportExportController controller =
            new PullRequestReportExportController(
                    new PullRequestMarkdownReportService(),
                    mapper);

    private MockHttpServletRequest request(String body) {

        var request = new MockHttpServletRequest();

        request.setContentType("application/json");
        request.setContent(
                body.getBytes(StandardCharsets.UTF_8));

        return request;
    }

    @Test
    void exportsMarkdownWithoutAuthenticityClaim()
            throws Exception {

        var response = controller.export(request(
                mapper.writeValueAsString(
                        PullRequestMarkdownReportServiceTest.report())));

        assertEquals(200, response.getStatusCode().value());

        assertEquals("no-store",
                response.getHeaders().getCacheControl());

        var body = response.getBody();

        assertNotNull(body);
        assertEquals("MARKDOWN", body.get("format"));
        assertEquals(false, body.get("authenticityVerified"));

        assertTrue(body.get("markdown").toString()
                .contains("# TraceMind"));
    }

    @Test
    void rejectsMalformedJson() {

        var failure = assertThrows(
                ResponseStatusException.class,
                () -> controller.export(request("{invalid")));

        assertEquals(400, failure.getStatusCode().value());
    }

    @Test
    void rejectsUnsupportedReport() {

        var failure = assertThrows(
                ResponseStatusException.class,
                () -> controller.export(request("{}")));

        assertEquals(400, failure.getStatusCode().value());
    }

    @Test
    void rejectsOversizedRequest() {

        var failure = assertThrows(
                ResponseStatusException.class,
                () -> controller.export(request(
                        "x".repeat(2 * 1024 * 1024 + 1))));

        assertEquals(413, failure.getStatusCode().value());
    }

    @Test
    void releasesPermitAfterFailedExport()
            throws Exception {

        assertThrows(ResponseStatusException.class,
                () -> controller.export(request("{invalid")));

        var response = controller.export(request(
                mapper.writeValueAsString(
                        PullRequestMarkdownReportServiceTest.report())));

        assertEquals(200, response.getStatusCode().value());
    }
}

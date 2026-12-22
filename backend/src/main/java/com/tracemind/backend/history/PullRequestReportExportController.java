package com.tracemind.backend.history;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Semaphore;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/report-exports")
public class PullRequestReportExportController {

    private static final int MAX_REQUEST_BYTES =
            2 * 1024 * 1024;

    private final Semaphore exportPermit = new Semaphore(1);

    private final PullRequestMarkdownReportService generator;
    private final ObjectMapper mapper;

    public PullRequestReportExportController(
            PullRequestMarkdownReportService generator,
            ObjectMapper mapper) {

        this.generator = generator;
        this.mapper = mapper;
    }

    @PostMapping(
            value = "/pull-request",
            consumes = "application/json",
            produces = "application/json")
    public ResponseEntity<Map<String, Object>> export(
            HttpServletRequest request) throws IOException {

        if (request.getContentLengthLong() > MAX_REQUEST_BYTES) {

            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "Report input exceeds the export limit");
        }

        if (!exportPermit.tryAcquire()) {

            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Report export is busy. Please retry shortly.");
        }

        try {
            byte[] body = request.getInputStream()
                    .readNBytes(MAX_REQUEST_BYTES + 1);

            if (body.length > MAX_REQUEST_BYTES) {

                throw new ResponseStatusException(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "Report input exceeds the export limit");
            }

            Map<String, Object> report;

            try {
                report = mapper.readValue(
                        new String(body, StandardCharsets.UTF_8),
                        new tools.jackson.core.type.TypeReference<
                                Map<String, Object>>() {});
            } catch (RuntimeException failure) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid report input");
            }

            String markdown;

            try {
                markdown = generator.generate(report);
            } catch (IllegalArgumentException failure) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Report cannot be exported");
            }

            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of(
                            "format", "MARKDOWN",
                            "exportVersion", "1.0",
                            "authenticityVerified", false,
                            "markdown", markdown));

        } finally {
            exportPermit.release();
        }
    }
}

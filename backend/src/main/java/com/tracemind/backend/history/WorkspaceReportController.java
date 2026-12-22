package com.tracemind.backend.history;

import java.security.Principal;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
public class WorkspaceReportController {

    private final WorkspaceReportService reports;
    private final ObjectMapper mapper;

    public WorkspaceReportController(
            WorkspaceReportService reports,
            ObjectMapper mapper) {

        this.reports = reports;
        this.mapper = mapper;
    }

    public record PullRequestRequest(
            int pullRequestNumber,
            boolean includeAiReview) {}

    public record ComparisonRequest(
            UUID previousReportId,
            UUID currentReportId) {}

    @PostMapping("/projects/{projectId}/reports/pull-request")
    public ResponseEntity<Map<String, Object>> generate(
            Principal principal,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestBody PullRequestRequest request) {

        var result = reports.analyzePullRequest(
                actor(principal),
                workspaceId,
                projectId,
                request.pullRequestNumber(),
                request.includeAiReview());

        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(result);
    }

    @GetMapping("/reports")
    public ResponseEntity<Map<String, Object>> list(
            Principal principal,
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) String repository,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        var result = reports.list(
                actor(principal),
                workspaceId,
                repository,
                page,
                size);

        return response(Map.of(
                "content", result.getContent(),
                "page", result.getNumber(),
                "size", result.getSize(),
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages()));
    }

    @GetMapping("/reports/{reportId}")
    public ResponseEntity<Map<String, Object>> get(
            Principal principal,
            @PathVariable UUID workspaceId,
            @PathVariable UUID reportId) {

        var report = reports.get(
                actor(principal),
                workspaceId,
                reportId);

        var result = new java.util.LinkedHashMap<String, Object>();

        result.put("id", report.getId());
        result.put("workspaceId", report.getWorkspaceId());
        result.put("reportScope", report.getReportScope());
        result.put("analysisType", report.getAnalysisType());
        result.put("repository", report.getRepository());
        result.put("reportVersion", report.getReportVersion());
        result.put("createdAt", report.getCreatedAt());
        result.put("pullRequestNumber", report.getPullRequestNumber());
        result.put("baseSha", report.getBaseSha());
        result.put("headSha", report.getHeadSha());
        result.put("advisoryOnly", true);
        result.put("report", mapper.readTree(report.getReportJson()));

        return response(result);
    }

    @PostMapping("/reports/compare")
    public ResponseEntity<Map<String, Object>> compare(
            Principal principal,
            @PathVariable UUID workspaceId,
            @RequestBody ComparisonRequest request) {

        String account = actor(principal);

        if (request.previousReportId() == null
                || request.currentReportId() == null) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Both report IDs are required");
        }

        return response(reports.compare(
                account,
                workspaceId,
                request.previousReportId(),
                request.currentReportId()));
    }

    private static String actor(Principal principal) {

        if (principal == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED);
        }

        return principal.getName();
    }

    private static <T> ResponseEntity<T> response(T body) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(body);
    }
}

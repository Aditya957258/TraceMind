package com.tracemind.backend.history;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class AnalysisReportComparisonService {

    private final AnalysisReportService historyService;
    private final ObjectMapper mapper;

    public AnalysisReportComparisonService(
            AnalysisReportService historyService,
            ObjectMapper mapper) {

        this.historyService = historyService;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> compare(
            UUID workspaceId,
            UUID previousReportId,
            UUID currentReportId) {

        return compareScoped(
                workspaceId, ReportScope.PERSONAL,
                previousReportId, currentReportId);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> compareScoped(
            UUID workspaceId,
            ReportScope scope,
            UUID previousReportId,
            UUID currentReportId) {

        Objects.requireNonNull(scope, "Report scope is required");
        Objects.requireNonNull(workspaceId,
                "Workspace is required");

        Objects.requireNonNull(previousReportId,
                "Previous report is required");

        Objects.requireNonNull(currentReportId,
                "Current report is required");

        if (previousReportId.equals(currentReportId)) {
            throw new IllegalArgumentException(
                    "Two distinct reports are required");
        }

        AnalysisReport previous = historyService
                .findScoped(workspaceId, scope, previousReportId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Analysis report not found"));

        AnalysisReport current = historyService
                .findScoped(workspaceId, scope, currentReportId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Analysis report not found"));

        validateCompatibility(previous, current);

        JsonNode before = readReport(previous);
        JsonNode after = readReport(current);

        AnalysisType type = previous.getAnalysisType();

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("comparisonVersion", "1.0");
        result.put("repository", previous.getRepository());
        result.put("analysisType", type.name());
        result.put("reportVersion", previous.getReportVersion());

        result.put("previousReport", metadata(previous));
        result.put("currentReport", metadata(current));

        result.put("metrics",
                ReportMetricComparison.compare(
                        type, before, after));

        result.put("findings",
                ReportFindingComparison.compare(
                        type, before, after));

        result.put("coverage",
                ReportCoverageComparison.compare(
                        type, before, after));

        result.put("advisoryOnly", true);

        result.put("interpretation",
                "Comparison describes differences between "
                + "stored analysis results, not verified "
                + "changes in underlying software quality.");

        return result;
    }

    private static void validateCompatibility(
            AnalysisReport previous,
            AnalysisReport current) {

        if (!previous.getRepository()
                .equals(current.getRepository())) {

            throw new IllegalArgumentException(
                    "Reports must belong to the same repository");
        }

        if (previous.getAnalysisType()
                != current.getAnalysisType()) {

            throw new IllegalArgumentException(
                    "Reports must have the same analysis type");
        }

        if (!previous.getReportVersion()
                .equals(current.getReportVersion())) {

            throw new IllegalArgumentException(
                    "Report versions are incompatible");
        }

        if (!"1.0".equals(previous.getReportVersion())) {
            throw new IllegalArgumentException(
                    "Unsupported report version");
        }

        if (previous.getCreatedAt()
                .isAfter(current.getCreatedAt())) {

            throw new IllegalArgumentException(
                    "Previous report must not be newer "
                    + "than the current report");
        }

        if (previous.getAnalysisType()
                == AnalysisType.PULL_REQUEST_INTELLIGENCE
                && !Objects.equals(
                        previous.getPullRequestNumber(),
                        current.getPullRequestNumber())) {

            throw new IllegalArgumentException(
                    "Reports must belong to the same pull request");
        }
    }

    private JsonNode readReport(AnalysisReport report) {

        JsonNode parsed;

        try {
            parsed = mapper.readTree(report.getReportJson());
        } catch (RuntimeException ex) {
            throw new IllegalStateException(
                    "Stored analysis report cannot be read", ex);
        }

        if (parsed == null || !parsed.isObject()) {
            throw new IllegalStateException(
                    "Stored analysis report has an invalid format");
        }

        return parsed;
    }

    private static Map<String, Object> metadata(
            AnalysisReport report) {

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("id", report.getId());
        result.put("createdAt", report.getCreatedAt());
        result.put("reference", report.getReference());
        result.put("baseSha", report.getBaseSha());
        result.put("headSha", report.getHeadSha());
        result.put("pullRequestNumber",
                report.getPullRequestNumber());

        return result;
    }
}

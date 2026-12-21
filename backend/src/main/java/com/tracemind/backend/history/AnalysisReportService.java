package com.tracemind.backend.history;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
public class AnalysisReportService {

    private static final int MAX_REPORT_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PAGE_SIZE = 50;
    private static final int MAX_PAGE_NUMBER = 1000;

    private final AnalysisReportRepository repository;
    private final ObjectMapper mapper;

    public AnalysisReportService(
            AnalysisReportRepository repository,
            ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Transactional
    public AnalysisReport save(
            UUID workspaceId,
            AnalysisType type,
            String repositoryName,
            String reference,
            String baseSha,
            String headSha,
            Integer pullRequestNumber,
            String reportVersion,
            Map<String, Object> report) {

        Objects.requireNonNull(workspaceId, "Workspace is required");
        Objects.requireNonNull(type, "Analysis type is required");

        String normalizedRepository =
                normalizeRepository(repositoryName);

        if (reference != null &&
                (reference.isBlank() || reference.length() > 255
                || reference.chars().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("Invalid reference");
        }

        validateSha(baseSha);
        validateSha(headSha);

        if (type == AnalysisType.PULL_REQUEST_INTELLIGENCE) {
            if (pullRequestNumber == null || pullRequestNumber <= 0) {
                throw new IllegalArgumentException(
                        "Valid pull request number is required");
            }
        } else if (pullRequestNumber != null) {
            throw new IllegalArgumentException(
                    "Unexpected pull request number");
        }

        if (type != AnalysisType.REPOSITORY_INTELLIGENCE
                && (baseSha == null || headSha == null)) {
            throw new IllegalArgumentException(
                    "Base and head revisions are required");
        }

        if (reportVersion == null ||
                !reportVersion.matches("[0-9]+(\\.[0-9]+){0,2}")
                || reportVersion.length() > 20) {
            throw new IllegalArgumentException("Invalid report version");
        }

        if (report == null || report.isEmpty()) {
            throw new IllegalArgumentException("Report is required");
        }

        AnalysisReportMetadataValidator.validate(
                type,
                normalizedRepository,
                reference,
                baseSha,
                headSha,
                pullRequestNumber,
                reportVersion,
                report);

        String json = mapper.writeValueAsString(report);

        if (json.getBytes(StandardCharsets.UTF_8).length
                > MAX_REPORT_BYTES) {
            throw new IllegalArgumentException(
                    "Report exceeds permitted storage size");
        }

        return repository.save(new AnalysisReport(
                workspaceId,
                type,
                normalizedRepository,
                reference,
                baseSha,
                headSha,
                pullRequestNumber,
                reportVersion,
                json));
    }

    @Transactional(readOnly = true)
    public Optional<AnalysisReport> find(
            UUID workspaceId, UUID reportId) {

        Objects.requireNonNull(workspaceId);
        Objects.requireNonNull(reportId);

        return repository.findByIdAndWorkspaceId(
                reportId, workspaceId);
    }

    @Transactional(readOnly = true)
    public Page<AnalysisReportSummary> list(
            UUID workspaceId,
            String repositoryName,
            int page,
            int size) {

        Objects.requireNonNull(workspaceId);

        if (page < 0 || page > MAX_PAGE_NUMBER
                || size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException(
                    "Invalid pagination");
        }

        var pageable = PageRequest.of(page, size);

        if (repositoryName == null) {
            return repository
                    .findByWorkspaceIdOrderByCreatedAtDescIdDesc(
                            workspaceId, pageable);
        }

        return repository
                .findByWorkspaceIdAndRepositoryOrderByCreatedAtDescIdDesc(
                        workspaceId,
                        normalizeRepository(repositoryName),
                        pageable);
    }

    private static String normalizeRepository(String value) {

        if (value == null ||
                !value.matches(
                    "[A-Za-z0-9-]{1,100}/[A-Za-z0-9_.-]{1,100}")) {
            throw new IllegalArgumentException(
                    "Invalid repository identifier");
        }

        String name = value.substring(value.indexOf('/') + 1);

        if (name.equals(".") || name.equals("..")) {
            throw new IllegalArgumentException(
                    "Invalid repository name");
        }

        return value.toLowerCase(Locale.ROOT);
    }

    private static void validateSha(String sha) {
        if (sha != null && !sha.matches("[a-fA-F0-9]{40}")) {
            throw new IllegalArgumentException(
                    "Invalid commit SHA");
        }
    }


    @Transactional(readOnly = true)
    public Page<AnalysisReportSummary> listPullRequestHistory(
            UUID workspaceId,
            String repositoryName,
            int pullRequestNumber,
            int page,
            int size) {

        Objects.requireNonNull(
                workspaceId, "Workspace is required");

        if (pullRequestNumber <= 0) {
            throw new IllegalArgumentException(
                    "Invalid pull request number");
        }

        if (page < 0 || page > MAX_PAGE_NUMBER
                || size < 1 || size > MAX_PAGE_SIZE) {

            throw new IllegalArgumentException(
                    "Invalid pagination");
        }

        return repository
                .findByWorkspaceIdAndRepositoryAndAnalysisTypeAndPullRequestNumberOrderByCreatedAtDescIdDesc(
                        workspaceId,
                        normalizeRepository(repositoryName),
                        AnalysisType.PULL_REQUEST_INTELLIGENCE,
                        pullRequestNumber,
                        PageRequest.of(page, size));
    }

}

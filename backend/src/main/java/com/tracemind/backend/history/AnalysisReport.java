package com.tracemind.backend.history;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "analysis_reports",
    indexes = {
        @Index(
            name = "idx_reports_workspace_created",
            columnList = "workspace_id, created_at"
        ),
        @Index(
            name = "idx_reports_workspace_repository",
            columnList = "workspace_id, repository"
        )
    }
)
public class AnalysisReport {

    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "report_scope", length = 16, updatable = false)
    private ReportScope reportScope;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40, updatable = false)
    private AnalysisType analysisType;

    @Column(nullable = false, length = 201, updatable = false)
    private String repository;

    @Column(length = 255, updatable = false)
    private String reference;

    @Column(length = 40, updatable = false)
    private String baseSha;

    @Column(length = 40, updatable = false)
    private String headSha;

    @Column(updatable = false)
    private Integer pullRequestNumber;

    @Column(nullable = false, length = 20, updatable = false)
    private String reportVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, columnDefinition = "TEXT", updatable = false)
    private String reportJson;

    protected AnalysisReport() {
    }

    AnalysisReport(
            UUID workspaceId,
            AnalysisType analysisType,
            String repository,
            String reference,
            String baseSha,
            String headSha,
            Integer pullRequestNumber,
            String reportVersion,
            String reportJson) {

        this(workspaceId, ReportScope.PERSONAL,
                analysisType, repository, reference,
                baseSha, headSha, pullRequestNumber,
                reportVersion, reportJson);
    }

    AnalysisReport(
            UUID workspaceId,
            ReportScope reportScope,
            AnalysisType analysisType,
            String repository,
            String reference,
            String baseSha,
            String headSha,
            Integer pullRequestNumber,
            String reportVersion,
            String reportJson) {

        this.id = UUID.randomUUID();
        this.workspaceId = workspaceId;
        this.reportScope = java.util.Objects.requireNonNull(reportScope);
        this.analysisType = analysisType;
        this.repository = repository;
        this.reference = reference;
        this.baseSha = baseSha;
        this.headSha = headSha;
        this.pullRequestNumber = pullRequestNumber;
        this.reportVersion = reportVersion;
        this.reportJson = reportJson;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }

    public UUID getWorkspaceId() { return workspaceId; }

    public ReportScope getReportScope() {
        return reportScope == null
                ? ReportScope.PERSONAL : reportScope;
    }

    public AnalysisType getAnalysisType() { return analysisType; }

    public String getRepository() { return repository; }

    public String getReference() { return reference; }

    public String getBaseSha() { return baseSha; }

    public String getHeadSha() { return headSha; }

    public Integer getPullRequestNumber() { return pullRequestNumber; }

    public String getReportVersion() { return reportVersion; }

    public Instant getCreatedAt() { return createdAt; }

    public String getReportJson() { return reportJson; }
}

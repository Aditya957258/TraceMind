package com.tracemind.backend.history;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface AnalysisReportRepository
        extends JpaRepository<AnalysisReport, UUID> {

    Optional<AnalysisReport> findByIdAndWorkspaceId(
            UUID id, UUID workspaceId);

    Page<AnalysisReportSummary>
            findByWorkspaceIdOrderByCreatedAtDescIdDesc(
                    UUID workspaceId, Pageable pageable);

    Page<AnalysisReportSummary>
            findByWorkspaceIdAndRepositoryOrderByCreatedAtDescIdDesc(
                    UUID workspaceId,
                    String repository,
                    Pageable pageable);


    Page<AnalysisReportSummary>
            findByWorkspaceIdAndRepositoryAndAnalysisTypeAndPullRequestNumberOrderByCreatedAtDescIdDesc(
                    UUID workspaceId,
                    String repository,
                    AnalysisType analysisType,
                    Integer pullRequestNumber,
                    Pageable pageable);

}

package com.tracemind.backend.history;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface AnalysisReportRepository
        extends JpaRepository<AnalysisReport, UUID> {

    @org.springframework.data.jpa.repository.Query("""
        select r from AnalysisReport r
        where r.id = :id
          and r.workspaceId = :workspaceId
          and (r.reportScope = :scope
               or (r.reportScope is null
                   and :scope = com.tracemind.backend.history.ReportScope.PERSONAL))
        """)
    Optional<AnalysisReport> findScoped(
            UUID id,
            UUID workspaceId,
            ReportScope scope);

    @org.springframework.data.jpa.repository.Query("""
        select r from AnalysisReport r
        where r.workspaceId = :workspaceId
          and (r.reportScope = :scope
               or (r.reportScope is null
                   and :scope = com.tracemind.backend.history.ReportScope.PERSONAL))
          and (:repository is null or r.repository = :repository)
        order by r.createdAt desc, r.id desc
        """)
    Page<AnalysisReportSummary> listScoped(
            UUID workspaceId,
            ReportScope scope,
            String repository,
            Pageable pageable);

    @org.springframework.data.jpa.repository.Query("""
        select r from AnalysisReport r
        where r.workspaceId = :workspaceId
          and (r.reportScope = :scope
               or (r.reportScope is null
                   and :scope = com.tracemind.backend.history.ReportScope.PERSONAL))
          and r.repository = :repository
          and r.analysisType = com.tracemind.backend.history.AnalysisType.PULL_REQUEST_INTELLIGENCE
          and r.pullRequestNumber = :pullRequestNumber
        order by r.createdAt desc, r.id desc
        """)
    Page<AnalysisReportSummary> listScopedPullRequests(
            UUID workspaceId,
            ReportScope scope,
            String repository,
            Integer pullRequestNumber,
            Pageable pageable);

}

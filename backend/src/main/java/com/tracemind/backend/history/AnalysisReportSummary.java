package com.tracemind.backend.history;

import java.time.Instant;
import java.util.UUID;

public interface AnalysisReportSummary {

    UUID getId();

    AnalysisType getAnalysisType();

    String getRepository();

    String getReference();

    String getBaseSha();

    String getHeadSha();

    Integer getPullRequestNumber();

    String getReportVersion();

    Instant getCreatedAt();
}

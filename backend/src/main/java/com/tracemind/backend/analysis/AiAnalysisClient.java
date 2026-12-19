package com.tracemind.backend.analysis;

import java.util.Map;

public interface AiAnalysisClient {
    boolean isConfigured();

    String generateStructuredText(
            String instructions,
            String input,
            String schemaName,
            Map<String, Object> schema
    );
}

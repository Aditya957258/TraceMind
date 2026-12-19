
package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ChangeRiskAnalysisService {

    private static final Logger log =
            LoggerFactory.getLogger(ChangeRiskAnalysisService.class);

    private static final Pattern REPOSITORY_NAME =
            Pattern.compile("[A-Za-z0-9_.-]{1,100}");

    private static final Pattern SAFE_REF =
            Pattern.compile("[A-Za-z0-9_./-]{1,200}");

    private final RestClient github;
    private final RiskScoringService riskScoringService;
    private final DependencyAnalysisService dependencyAnalysisService;
    private final GitHubPatchPreparationService patchPreparationService;
    private final AiChangeRiskAnalysisService aiChangeRiskAnalysisService;

    public ChangeRiskAnalysisService() {
        this(
                RestClient.builder(),
                new RiskScoringService(),
                new DependencyAnalysisService(),
                System.getenv("GITHUB_TOKEN"),
                new GitHubPatchPreparationService()
        );
    }

    @Autowired
    public ChangeRiskAnalysisService(
            RiskScoringService riskScoringService,
            DependencyAnalysisService dependencyAnalysisService,
            GitHubPatchPreparationService patchPreparationService,
            AiChangeRiskAnalysisService aiChangeRiskAnalysisService) {
        this(
                RestClient.builder(),
                riskScoringService,
                dependencyAnalysisService,
                System.getenv("GITHUB_TOKEN"),
                patchPreparationService,
                aiChangeRiskAnalysisService
        );
    }

    // Retained for compatibility with the existing tests.
    ChangeRiskAnalysisService(
            RestClient.Builder builder,
            RiskScoringService riskScoringService) {
        this(
                builder,
                riskScoringService,
                new DependencyAnalysisService()
        );
    }

    ChangeRiskAnalysisService(
            RestClient.Builder builder,
            RiskScoringService riskScoringService,
            DependencyAnalysisService dependencyAnalysisService) {
        this(
                builder,
                riskScoringService,
                dependencyAnalysisService,
                System.getenv("GITHUB_TOKEN")
        );
    }

    // Token overload allows the GitHub authentication header to be tested
    // without exposing or depending on the real environment token.
    ChangeRiskAnalysisService(
            RestClient.Builder builder,
            RiskScoringService riskScoringService,
            DependencyAnalysisService dependencyAnalysisService,
            String githubToken) {
        this(
                builder,
                riskScoringService,
                dependencyAnalysisService,
                githubToken,
                new GitHubPatchPreparationService()
        );
    }

    ChangeRiskAnalysisService(
            RestClient.Builder builder,
            RiskScoringService riskScoringService,
            DependencyAnalysisService dependencyAnalysisService,
            String githubToken,
            GitHubPatchPreparationService patchPreparationService) {
        this(
                builder,
                riskScoringService,
                dependencyAnalysisService,
                githubToken,
                patchPreparationService,
                disabledAiAnalyzer()
        );
    }

    ChangeRiskAnalysisService(
            RestClient.Builder builder,
            RiskScoringService riskScoringService,
            DependencyAnalysisService dependencyAnalysisService,
            String githubToken,
            GitHubPatchPreparationService patchPreparationService,
            AiChangeRiskAnalysisService aiChangeRiskAnalysisService) {

        this.riskScoringService = riskScoringService;
        this.dependencyAnalysisService = dependencyAnalysisService;
        this.patchPreparationService = patchPreparationService;
        this.aiChangeRiskAnalysisService = aiChangeRiskAnalysisService;

        RestClient.Builder configuredBuilder = builder
                .baseUrl("https://api.github.com")
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28");

        if (githubToken != null && !githubToken.isBlank()) {
            configuredBuilder.defaultHeader(
                    "Authorization",
                    "Bearer " + githubToken.trim()
            );
        }

        this.github = configuredBuilder.build();
    }

    private static AiChangeRiskAnalysisService disabledAiAnalyzer() {
        AiAnalysisClient disabledClient = new AiAnalysisClient() {
            @Override
            public boolean isConfigured() {
                return false;
            }

            @Override
            public String generateStructuredText(
                    String instructions,
                    String input,
                    String schemaName,
                    Map<String, Object> schema) {
                throw new IllegalStateException(
                        "AI analysis is disabled for this compatibility constructor."
                );
            }
        };

        return new AiChangeRiskAnalysisService(
                disabledClient,
                new AiFindingEvidenceValidator()
        );
    }

    public Map<String, Object> analyze(
            String owner, String repo, String base, String head) {

        validateName(owner, "owner");
        validateName(repo, "repository");
        validateRef(base, "base");
        validateRef(head, "head");

        try {
            Map<?, ?> comparison = github.get()
                    .uri("/repos/{owner}/{repo}/compare/{base}...{head}",
                            owner, repo, base, head)
                    .retrieve()
                    .body(Map.class);

            if (comparison == null
                    || !(comparison.get("files") instanceof List<?> files)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "GitHub returned an invalid commit comparison.");
            }

            GitHubPatchPreparationService.PreparationResult patchPreparation =
                    patchPreparationService.prepare(files);

            Map<String, String> patchStatuses = new LinkedHashMap<>();

            for (GitHubPatchPreparationService.PreparedPatch preparedPatch
                    : patchPreparation.patches()) {
                patchStatuses.put(
                        preparedPatch.file(),
                        preparedPatch.status()
                );
            }

            List<Map<String, Object>> changedFiles = new ArrayList<>();
            List<Map<String, Object>> dependencyChangedFiles = new ArrayList<>();
            List<Map<String, Object>> findings = new ArrayList<>();

            int totalAdditions = 0;
            int totalDeletions = 0;

            for (Object item : files) {
                if (!(item instanceof Map<?, ?> file)
                        || !(file.get("filename") instanceof String path)) {
                    continue;
                }

                int additions = number(file.get("additions"));
                int deletions = number(file.get("deletions"));
                int changes = number(file.get("changes"));
                String status = String.valueOf(file.get("status"));

                String dependencyPath = path;
                if ("renamed".equalsIgnoreCase(status)
                        && file.get("previous_filename") instanceof String previousPath
                        && !previousPath.isBlank()) {
                    dependencyPath = previousPath;
                }

                totalAdditions += additions;
                totalDeletions += deletions;

                Map<String, Object> changed = new LinkedHashMap<>();
                changed.put("file", path);
                changed.put("status", status);
                changed.put("additions", additions);
                changed.put("deletions", deletions);
                changed.put("changes", changes);
                changed.put(
                        "patchStatus",
                        patchStatuses.getOrDefault(path, "MISSING")
                );

                changedFiles.add(changed);

                Map<String, Object> dependencyChanged = new LinkedHashMap<>(changed);
                dependencyChanged.put("dependencyPath", dependencyPath);
                dependencyChangedFiles.add(dependencyChanged);

                classifyChange(path, status, changes, findings);
            }

            // AI analysis uses sanitized patches and validates every finding
            // against exact added-line evidence before accepting it.
            AiChangeRiskAnalysisService.AnalysisResult aiResult =
                    aiChangeRiskAnalysisService.analyze(
                            patchPreparation.patches()
                    );
            findings.addAll(aiResult.findings());

            // Analyze dependencies on the PR base branch.
            Map<String, Object> dependencyImpact =
                    buildDependencyImpact(
                            owner,
                            repo,
                            base,
                            dependencyChangedFiles
                    );

            Map<String, Object> result = new LinkedHashMap<>();

            result.put("repository", owner + "/" + repo);
            result.put("base", base);
            result.put("head", head);
            result.put("comparisonStatus", comparison.get("status"));
            result.put("changedFileCount", changedFiles.size());
            result.put("totalAdditions", totalAdditions);
            result.put("totalDeletions", totalDeletions);
            result.put("changedFiles", changedFiles);
            result.put("patchCoverage", patchPreparation.coverage());

            // Score deterministic and evidence-validated AI findings together.
            result.put("findingCount", findings.size());
            result.putAll(riskScoringService.calculate(findings));
            result.put("findings", findings);
            result.put("aiAnalysis", Map.of(
                    "status", aiResult.status(),
                    "acceptedFindingCount", aiResult.findings().size(),
                    "rejectedFindingCount", aiResult.rejectedFindingCount()
            ));

            // New dependency-impact information.
            result.put("dependencyImpact", dependencyImpact);

            result.put(
                    "note",
                    "Change-risk assessment combines deterministic heuristics and evidence-validated AI findings. Review findings before merging."
            );

            return result;

        } catch (ResponseStatusException ex) {
            throw ex;

        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            String requestId = ex.getResponseHeaders() != null
                    ? ex.getResponseHeaders().getFirst("X-GitHub-Request-Id")
                    : null;
            String responseBody = ex.getResponseBodyAsString();
            if (responseBody.length() > 500) {
                responseBody = responseBody.substring(0, 500);
            }

            log.warn(
                    "GitHub comparison failed: status={}, requestId={}, response={}",
                    code,
                    requestId,
                    responseBody
            );

            if (code == 404) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Repository or comparison reference not found, or not publicly accessible.");
            }

            if (code == 403 || code == 429) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GitHub API rate limit or access restriction reached.");
            }

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "GitHub commit comparison failed.");

        } catch (RestClientException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Unable to connect to GitHub.");
        }
    }

    /**
     * Calculates dependency impact for files changed in the PR.
     * Dependency analysis uses the base branch.
     *
     * Failure of dependency analysis does not prevent the
     * existing PR risk assessment from being returned.
     */
    private Map<String, Object> buildDependencyImpact(
            String owner,
            String repo,
            String base,
            List<Map<String, Object>> changedFiles) {

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("status", "UNAVAILABLE");
        result.put("analyzedRef", base);

        try {
            Map<String, Object> dependencyResult =
                    dependencyAnalysisService.analyze(
                            owner,
                            repo,
                            base
                    );

            if (dependencyResult == null) {
                result.put(
                        "reason",
                        "Dependency analysis returned an empty response."
                );
                return result;
            }

            Object rawSourceFiles = dependencyResult.get("sourceFiles");

            if (!(rawSourceFiles instanceof List<?>)) {
                result.put(
                        "reason",
                        "Dependency analysis returned an unexpected source-file response."
                );
                return result;
            }

            Set<String> sourceFiles =
                    new LinkedHashSet<>(stringList(rawSourceFiles));

            Set<String> analyzedFiles =
                    new LinkedHashSet<>(
                            stringList(dependencyResult.get("analyzedFiles"))
                    );

            boolean treeTruncated =
                    Boolean.TRUE.equals(dependencyResult.get("truncated"));

            Object rawImpact = dependencyResult.get("impactAnalysis");

            if (!(rawImpact instanceof Map<?, ?> impactAnalysis)) {
                result.put(
                        "reason",
                        "Dependency analysis returned an unexpected response."
                );
                return result;
            }

            List<Map<String, Object>> impactedFiles = new ArrayList<>();

            Set<String> allDirectDependents = new LinkedHashSet<>();
            Set<String> allTransitiveDependents = new LinkedHashSet<>();

            int changedFilesWithImpact = 0;
            int changedSourceFileCount = 0;
            int analyzedChangedFileCount = 0;

            for (Map<String, Object> changedFile : changedFiles) {

                String path = String.valueOf(changedFile.get("file"));
                String dependencyPath = String.valueOf(
                        changedFile.getOrDefault("dependencyPath", path)
                );

                // Dependency analysis runs against the base branch, so renamed
                // files must be matched using their previous path.
                if (!sourceFiles.contains(dependencyPath)) {
                    continue;
                }

                changedSourceFileCount++;

                // A discovered source file may have been skipped by analysis limits.
                if (!analyzedFiles.contains(dependencyPath)) {
                    continue;
                }

                Object rawFileImpact = impactAnalysis.get(dependencyPath);

                if (!(rawFileImpact instanceof Map<?, ?> fileImpact)) {
                    result.put(
                            "reason",
                            "Dependency analysis returned an incomplete impact graph."
                    );
                    return result;
                }

                analyzedChangedFileCount++;

                List<String> directDependents =
                        stringList(fileImpact.get("directDependents"));

                List<String> transitiveDependents =
                        stringList(fileImpact.get("transitiveDependents"));

                allDirectDependents.addAll(directDependents);
                allTransitiveDependents.addAll(transitiveDependents);

                int impactCount =
                        directDependents.size()
                                + transitiveDependents.size();

                if (impactCount > 0) {
                    changedFilesWithImpact++;
                }

                Map<String, Object> fileResult = new LinkedHashMap<>();

                fileResult.put("file", path);
                if (!path.equals(dependencyPath)) {
                    fileResult.put("baseFile", dependencyPath);
                }
                fileResult.put("directDependents", directDependents);
                fileResult.put(
                        "transitiveDependents",
                        transitiveDependents
                );
                fileResult.put("impactCount", impactCount);

                impactedFiles.add(fileResult);
            }

            result.put("status", "AVAILABLE");
            result.put("changedSourceFileCount", changedSourceFileCount);
            result.put(
                    "analyzedChangedFileCount",
                    analyzedChangedFileCount
            );
            result.put(
                    "changedFileCoverageComplete",
                    !treeTruncated
                            && changedSourceFileCount == analyzedChangedFileCount
            );
            result.put("changedFilesWithImpact", changedFilesWithImpact);

            result.put(
                    "totalDirectDependents",
                    allDirectDependents.size()
            );

            result.put(
                    "totalTransitiveDependents",
                    allTransitiveDependents.size()
            );

            result.put("files", impactedFiles);

            for (String coverageField : List.of(
                    "sourceFileCount",
                    "analyzedFileCount",
                    "skippedFileCount"
            )) {
                Object coverageValue = dependencyResult.get(coverageField);

                if (coverageValue instanceof Number) {
                    result.put(coverageField, coverageValue);
                }
            }

            result.put(
                    "truncated",
                    dependencyResult.get("truncated")
            );
            result.put("note", dependencyResult.get("note"));

        } catch (ResponseStatusException ex) {
            result.put(
                    "reason",
                    ex.getReason() != null
                            ? ex.getReason()
                            : "Dependency analysis could not be completed."
            );

        } catch (RuntimeException ex) {
            log.warn(
                    "Dependency impact analysis failed for {}/{} at ref {}",
                    owner,
                    repo,
                    base,
                    ex
            );
            result.put(
                    "reason",
                    "Dependency analysis could not be completed."
            );
        }

        return result;
    }

    /**
     * Safely converts a response value into a list of strings.
     */
    private List<String> stringList(Object value) {

        if (!(value instanceof List<?> values)) {
            return List.of();
        }

        List<String> result = new ArrayList<>();

        for (Object item : values) {
            if (item instanceof String path) {
                result.add(path);
            }
        }

        return result;
    }

    private void classifyChange(
            String path,
            String status,
            int changes,
            List<Map<String, Object>> findings) {

        String lower = path.toLowerCase(Locale.ROOT);

        String severity = null;
        String rule = null;
        String explanation = null;
        String recommendation = null;

        if (lower.matches(".*(^|/)(security|auth|authentication|authorization)(/|\\.|$).*")
                || lower.matches(".*(securityconfig|securityfilter|authconfig).*")) {

            severity = "HIGH";
            rule = "Security-sensitive file changed";
            explanation = "The changed path appears related to authentication, authorization, or security.";
            recommendation = "Review access-control behavior and add or run security-focused tests.";

        } else if (lower.startsWith(".github/workflows/")
                || lower.contains("/.github/workflows/")) {

            severity = "MEDIUM";
            rule = "CI workflow changed";
            explanation = "Changes to CI workflows can alter build, test, or release automation.";
            recommendation = "Review workflow permissions and commands, then run the affected CI pipeline.";

        } else if (lower.matches(".*(^|/)(application|application-[^/]+)\\.(properties|yml|yaml)$")
                || lower.endsWith(".env")
                || lower.endsWith(".env.example")
                || lower.contains("dockerfile")
                || lower.endsWith("pom.xml")
                || lower.endsWith("package.json")
                || lower.endsWith("build.gradle")
                || lower.endsWith("build.gradle.kts")
                || lower.endsWith("settings.gradle")
                || lower.endsWith("settings.gradle.kts")) {

            severity = "MEDIUM";
            rule = "Configuration or dependency file changed";
            explanation = "Configuration or dependency changes can affect runtime behavior across the application.";
            recommendation = "Review configuration differences and run relevant integration or build checks.";

        } else if ("removed".equalsIgnoreCase(status)) {

            severity = "MEDIUM";
            rule = "File removed";
            explanation = "Removing a file may break references or functionality elsewhere in the repository.";
            recommendation = "Check references and run tests covering the removed file's responsibilities.";

        } else if (changes >= 300) {

            severity = "MEDIUM";
            rule = "Large change";
            explanation = "This file contains a large number of changed lines, increasing review complexity.";
            recommendation = "Review the change in smaller logical sections and ensure relevant tests cover it.";
        }

        if (severity == null) {
            return;
        }

        Map<String, Object> finding = new LinkedHashMap<>();

        finding.put("file", path);
        finding.put("severity", severity);
        finding.put("rule", rule);
        finding.put("explanation", explanation);
        finding.put("recommendation", recommendation);

        findings.add(finding);
    }

    private int number(Object value) {
        return value instanceof Number n ? Math.max(0, n.intValue()) : 0;
    }

    private void validateName(String value, String label) {

        if (value == null
                || !REPOSITORY_NAME.matcher(value).matches()
                || ".".equals(value)
                || "..".equals(value)) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid GitHub " + label + " name."
            );
        }
    }

    private void validateRef(String value, String label) {

        if (value == null
                || !SAFE_REF.matcher(value).matches()
                || value.startsWith("/")
                || value.endsWith("/")
                || value.contains("..")
                || value.contains("//")) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid comparison " + label + " reference."
            );
        }
    }
}

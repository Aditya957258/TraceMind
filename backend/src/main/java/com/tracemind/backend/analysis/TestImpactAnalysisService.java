package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.springframework.stereotype.Service;

@Service
public class TestImpactAnalysisService {

    private static final int MAX_RECOMMENDATIONS = 100;

    private static final Map<String, Integer> PRIORITIES = Map.of(
            "CHANGED_TEST", 1,
            "DIRECT_DEPENDENCY", 2,
            "TRANSITIVE_DEPENDENCY", 3,
            "NAMING_MATCH", 4
    );

    private final TestFileDiscoveryService discoveryService;

    public TestImpactAnalysisService(
            TestFileDiscoveryService discoveryService) {
        this.discoveryService = discoveryService;
    }

    Map<String, Object> analyze(
            List<String> discoveredTests,
            List<?> changedFiles,
            Map<?, ?> dependencyImpact,
            boolean testInventoryComplete,
            boolean changedFileCoverageComplete) {

        Set<String> candidates = new TreeSet<>();
        Set<String> removedTests = new TreeSet<>();

        Map<String, Recommendation> recommendations =
                new TreeMap<>();

        Map<String, Set<String>> namingIndex =
                new TreeMap<>();

        for (String test : discoveredTests) {
            if (discoveryService.isTestFile(test)) {
                candidates.add(test);
            }
        }

        Map<String, String> changedSources = new TreeMap<>();
        Map<String, String> renamedTests = new TreeMap<>();

        Set<String> addedSourceFiles = new TreeSet<>();
        Set<String> unsupportedSourceFiles = new TreeSet<>();
        Set<String> graphEligibleChanges = new TreeSet<>();
        Set<String> graphAnalyzedChanges = new TreeSet<>();

        for (Object item : changedFiles) {
            if (!(item instanceof Map<?, ?> change)
                    || !(change.get("file") instanceof String file)
                    || file.isBlank()) {
                continue;
            }

            String status = String.valueOf(change.get("status"));

            String previous = change.get("baseFile")
                    instanceof String old ? old : file;

            if ("renamed".equals(status)
                    && discoveryService.isTestFile(previous)) {

                removedTests.add(previous);

                if (discoveryService.isTestFile(file)) {
                    renamedTests.put(previous, file);
                }
            }

            if (discoveryService.isTestFile(file)) {
                if ("removed".equals(status)) {
                    removedTests.add(file);
                } else {
                    candidates.add(file);

                    addRecommendation(
                            recommendations,
                            file, file, "CHANGED_TEST"
                    );
                }
            } else {
                changedSources.put(file, previous);

                if (namingKey(file, false) != null
                        || namingKey(previous, false) != null) {

                    if ("added".equals(status)) {
                        addedSourceFiles.add(file);
                    }

                    if (supportsDependencyGraph(previous)
                            && supportsDependencyGraph(file)) {
                        if (!"added".equals(status)) {
                            graphEligibleChanges.add(file);
                        }
                    } else {
                        unsupportedSourceFiles.add(file);
                    }
                }
            }
        }

        candidates.removeAll(removedTests);

        for (String test : removedTests) {
            recommendations.remove(test);
        }

        for (String test : candidates) {
            String key = namingKey(test, true);

            if (key != null) {
                namingIndex.computeIfAbsent(
                        key, ignored -> new TreeSet<>()
                ).add(test);
            }
        }

        for (var source : changedSources.entrySet()) {
            Set<String> keys = new TreeSet<>();

            String currentKey = namingKey(source.getKey(), false);
            String previousKey = namingKey(source.getValue(), false);

            if (currentKey != null) {
                keys.add(currentKey);
            }

            if (previousKey != null) {
                keys.add(previousKey);
            }

            for (String key : keys) {
                for (String test : namingIndex.getOrDefault(
                        key, Set.of())) {

                    addRecommendation(
                            recommendations,
                            test, source.getKey(), "NAMING_MATCH"
                    );
                }
            }
        }

        boolean graphAvailable = dependencyImpact != null
                && "AVAILABLE".equals(
                        dependencyImpact.get("status"))
                && dependencyImpact.get("files") instanceof List<?>;

        if (graphAvailable
                && dependencyImpact != null
                && dependencyImpact.get("files")
                        instanceof List<?> impacts) {

            for (Object item : impacts) {
                if (!(item instanceof Map<?, ?> impact)
                        || !(impact.get("file") instanceof String source)
                        || !changedSources.containsKey(source)) {
                    continue;
                }

                graphAnalyzedChanges.add(source);

                addDependencyTests(
                        recommendations, candidates, renamedTests,
                        source, impact.get("directDependents"),
                        "DIRECT_DEPENDENCY"
                );

                addDependencyTests(
                        recommendations, candidates, renamedTests,
                        source, impact.get("transitiveDependents"),
                        "TRANSITIVE_DEPENDENCY"
                );
            }
        }

        List<Recommendation> ranked =
                new ArrayList<>(recommendations.values());

        ranked.sort(
                Comparator.comparingInt(
                        (Recommendation recommendation) -> recommendation.priority()
                ).thenComparing(r -> r.file)
        );

        List<Map<String, Object>> recommendedTests =
                new ArrayList<>();

        for (Recommendation recommendation : ranked) {
            if (recommendedTests.size() >= MAX_RECOMMENDATIONS) {
                break;
            }

            Map<String, Object> test = new LinkedHashMap<>();

            test.put("file", recommendation.file);
            test.put("priority", recommendation.priority());
            test.put("reasons",
                    new ArrayList<>(recommendation.reasons));
            test.put("relatedChangedFiles",
                    new ArrayList<>(recommendation.sources));

            recommendedTests.add(test);
        }

        Set<String> unanalyzedSourceFiles =
                new TreeSet<>(graphEligibleChanges);

        unanalyzedSourceFiles.removeAll(graphAnalyzedChanges);

        boolean graphCoverageComplete = graphAvailable
                && dependencyImpact != null
                && addedSourceFiles.isEmpty()
                && unsupportedSourceFiles.isEmpty()
                && unanalyzedSourceFiles.isEmpty()
                && Boolean.TRUE.equals(
                        dependencyImpact.get("graphCoverageComplete"))
                && Boolean.TRUE.equals(
                        dependencyImpact.get("changedFileCoverageComplete"));

        boolean recommendationsTruncated =
                ranked.size() > MAX_RECOMMENDATIONS;

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("status",
                testInventoryComplete
                        && changedFileCoverageComplete
                        && graphCoverageComplete
                        && !recommendationsTruncated
                        ? "AVAILABLE" : "PARTIAL");

        result.put("analysisScope",
                "BASE_STATIC_DEPENDENCIES_AND_TEST_CONVENTIONS");

        result.put("candidateTestCount", candidates.size());
        result.put("recommendedTestCount", ranked.size());
        result.put("returnedTestCount", recommendedTests.size());
        result.put("recommendedTests", recommendedTests);
        result.put("removedOrRenamedBaseTests",
                new ArrayList<>(removedTests));

        result.put("testInventoryComplete", testInventoryComplete);
        result.put("changedFileCoverageComplete",
                changedFileCoverageComplete);
        result.put("graphCoverageComplete", graphCoverageComplete);
        result.put("addedSourceFiles",
                new ArrayList<>(addedSourceFiles));
        result.put("unsupportedSourceFiles",
                new ArrayList<>(unsupportedSourceFiles));
        result.put("unanalyzedSourceFiles",
                new ArrayList<>(unanalyzedSourceFiles));
        result.put("recommendationsTruncated",
                recommendationsTruncated);

        result.put("note",
                "Recommended tests are advisory candidates. "
                + "Static dependencies and naming conventions "
                + "do not establish runtime test coverage.");

        return result;
    }

    private void addDependencyTests(
            Map<String, Recommendation> recommendations,
            Set<String> candidates,
            Map<String, String> renamedTests,
            String source,
            Object rawDependents,
            String reason) {

        if (!(rawDependents instanceof List<?> dependents)) {
            return;
        }

        for (Object item : dependents) {
            if (item instanceof String baseTest) {
                String test = renamedTests.getOrDefault(
                        baseTest, baseTest);

                if (candidates.contains(test)) {
                    addRecommendation(
                            recommendations, test, source, reason
                    );
                }
            }
        }
    }

    private void addRecommendation(
            Map<String, Recommendation> recommendations,
            String test,
            String source,
            String reason) {

        Recommendation recommendation =
                recommendations.computeIfAbsent(
                        test, Recommendation::new
                );

        recommendation.reasons.add(reason);
        recommendation.sources.add(source);
    }

    private String namingKey(String path, boolean test) {
        String normalized = path.replace('\\', '/');

        String filename = normalized.substring(
                normalized.lastIndexOf('/') + 1);

        int dot = filename.lastIndexOf('.');

        if (dot <= 0) {
            return null;
        }

        String extension = filename.substring(dot + 1);
        String stem = filename.substring(0, dot);

        String language = switch (extension) {
            case "java" -> "java";
            case "js", "jsx", "ts", "tsx",
                 "mjs", "cjs", "mts", "cts" -> "javascript";
            case "py" -> "python";
            case "go" -> "go";
            default -> null;
        };

        if (language == null) {
            return null;
        }

        if (test) {
            stem = switch (language) {
                case "java" ->
                        stem.replaceFirst("(Tests|Test|IT)$", "");
                case "javascript" ->
                        stem.replaceFirst("\\.(test|spec)$", "");
                case "python" ->
                        stem.replaceFirst("^test_", "")
                                .replaceFirst("_test$", "");
                case "go" ->
                        stem.replaceFirst("_test$", "");
                default -> stem;
            };
        }

        if (stem.isBlank()) {
            return null;
        }

        String directory = normalized.substring(
                0, normalized.lastIndexOf('/') + 1);

        String scope = switch (language) {
            case "java" -> directory.replaceFirst(
                    "(^|/)src/(main|test)/java/", "$1");
            case "javascript", "python" -> directory.replaceFirst(
                    "(^|/)(src|lib|test|tests|__tests__)/", "$1");
            default -> directory;
        };

        return language + ":" + scope + ":" + stem;
    }

    private boolean supportsDependencyGraph(String path) {
        return path.matches(".*\\.(java|js|jsx|ts|tsx)$");
    }

    private static final class Recommendation {

        private final String file;

        private final Set<String> reasons =
                new TreeSet<>();

        private final Set<String> sources =
                new TreeSet<>();

        private Recommendation(String file) {
            this.file = file;
        }

        private int priority() {
            return reasons.stream()
                    .mapToInt(PRIORITIES::get)
                    .min()
                    .orElse(4);
        }
    }
}

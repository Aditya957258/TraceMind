package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class RepositoryObservationCatalog {

    private RepositoryObservationCatalog() {}

    static List<Map<String, Object>> build(Map<String, Object> report) {

        List<Map<String, Object>> result = new ArrayList<>();

        Map<?, ?> architecture = map(report.get("architecture"));
        Map<?, ?> technology = map(report.get("technologyStack"));
        Map<?, ?> health = map(report.get("repositoryHealth"));

        List<String> folders = strings(
                architecture.get("topLevelFolders"));

        List<String> areas = strings(
                architecture.get("detectedAreas"));

        List<String> files = strings(
                architecture.get("importantFiles"));

        List<String> technologies = strings(
                technology.get("detectedTechnologies"));

        add(result, "OBS-ARCH-1", "ARCHITECTURE",
                "Repository organization",
                "These top-level directories provide entry points "
                + "for exploring the project organization.",
                folders);

        add(result, "OBS-ARCH-2", "ARCHITECTURE",
                "Responsibility indicators",
                "Repository paths suggest these responsibility areas. "
                + "Their actual behavior requires source verification.",
                areas);

        add(result, "OBS-ARCH-3", "ARCHITECTURE",
                "Build and configuration entry points",
                "These important files are starting points for "
                + "understanding project setup and configuration.",
                files);

        add(result, "OBS-TECH-1", "TECHNOLOGY",
                "Technology indicators",
                "File names and extensions suggest these technologies. "
                + "Framework usage and versions are not confirmed.",
                technologies);

        if (technology.get("primaryLanguage") instanceof String language
                && !language.isBlank()) {

            add(result, "OBS-TECH-2", "TECHNOLOGY",
                    "Primary repository language",
                    "GitHub reports this primary language for the "
                    + "repository, not necessarily the selected reference.",
                    List.of(language));
        }

        if (health.get("findingCount") instanceof Number count
                && count.longValue() > 0) {

            add(result, "OBS-HEALTH-1", "HEALTH",
                    "Static analysis review",
                    "Review the detected heuristic findings before "
                    + "treating them as confirmed defects.",
                    List.of("Findings: " + count));
        }

        if (health.get("unresolvedImportCount") instanceof Number count
                && count.longValue() > 0) {

            add(result, "OBS-HEALTH-2", "HEALTH",
                    "Dependency resolution review",
                    "Unresolved imports warrant investigation but may "
                    + "reflect limitations of static resolution.",
                    List.of("Unresolved imports: " + count));
        }

        if (health.get("dependencyCount") instanceof Number count
                && count.longValue() > 0) {

            add(result, "OBS-HEALTH-3", "HEALTH",
                    "Dependency relationships",
                    "Review detected dependency relationships when "
                    + "planning changes to shared source files.",
                    List.of("Detected relationships: " + count));
        }

        return List.copyOf(result);
    }

    static List<Map<String, Object>> select(
            Map<String, Object> report,
            List<String> ids) {

        Map<String, Map<String, Object>> available =
                new LinkedHashMap<>();

        for (var observation : build(report)) {
            available.put(
                    (String) observation.get("evidenceId"),
                    observation);
        }

        List<Map<String, Object>> selected = new ArrayList<>();

        for (String id : ids) {
            var observation = available.remove(id);

            if (observation != null && selected.size() < 5) {
                selected.add(observation);
            }
        }

        return List.copyOf(selected);
    }

    private static void add(
            List<Map<String, Object>> result,
            String id,
            String category,
            String title,
            String description,
            List<String> evidence) {

        if (!evidence.isEmpty()) {
            result.add(Map.of(
                    "evidenceId", id,
                    "category", category,
                    "title", title,
                    "description", description,
                    "evidence", evidence
            ));
        }
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    private static List<String> strings(Object value) {

        if (!(value instanceof List<?> list)) {
            return List.of();
        }

        return list.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(text -> !text.isBlank())
                .filter(text -> text.length() <= 500)
                .distinct()
                .limit(12)
                .toList();
    }
}

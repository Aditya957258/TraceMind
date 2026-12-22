package com.tracemind.backend.analysis;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DependencyAnalysisService {

    private static final int MAX_FILES = 100;
    private static final int MAX_FILE_BYTES = 200_000;

    private static final Set<String> SOURCE_EXTENSIONS = Set.of(
            ".java", ".js", ".jsx", ".ts", ".tsx"
    );

    private static final List<String> RESOLUTION_EXTENSIONS = List.of(
            ".js", ".jsx", ".ts", ".tsx", ".java",
            ".json", ".css", ".scss"
    );



    private static final Pattern JS_IMPORT_PATTERN = Pattern.compile(
            "(?m)^\\s*(?:import\\s+(?:[\\s\\S]*?\\s+from\\s+)?"
                    + "|export\\s+[\\s\\S]*?\\s+from\\s+)"
                    + "[\"']([^\"']+)[\"']"
    );

    private static final Pattern JS_REQUIRE_PATTERN = Pattern.compile(
            "\\brequire\\s*\\(\\s*[\"']([^\"']+)[\"']\\s*\\)"
    );

    private static final Pattern JAVA_IMPORT_PATTERN = Pattern.compile(
            "(?m)^\\s*import\\s+(static\\s+)?"
                    + "([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*\\.\\*"
                    + "|[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+)"
                    + "\\s*;"
    );

    private static final Pattern JAVA_PACKAGE_PATTERN = Pattern.compile(
            "(?m)^\\s*package\\s+"
                    + "([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*)\\s*;"
    );

    private static final Pattern JAVA_TYPE_PATTERN = Pattern.compile(
            "\\b(?:class|interface|enum|record)\\s+"
                    + "([A-Za-z_$][\\w$]*)\\b"
    );

    private final RestClient github;

    public DependencyAnalysisService() {
        this(RestClient.builder());
    }

    DependencyAnalysisService(RestClient.Builder builder) {
        RestClient.Builder configuredBuilder = builder
                .baseUrl("https://api.github.com")
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28");

        String githubToken = System.getenv("GITHUB_TOKEN");

        if (githubToken != null && !githubToken.isBlank()) {
            configuredBuilder.defaultHeader(
                    "Authorization",
                    "Bearer " + githubToken.trim()
            );
        }

        this.github = configuredBuilder.build();
    }

    /**
     * Preserves the original API behavior by analyzing the default branch.
     */
    public Map<String, Object> analyze(String owner, String repo) {
        return analyze(owner, repo, null);
    }

    /**
     * Analyzes dependencies and impact for a specified branch, tag, or commit.
     * If ref is null, the repository's default branch is used.
     */
    public Map<String, Object> analyze(
            String owner,
            String repo,
            String requestedRef) {
        return analyzeInternal(owner, repo, requestedRef, null);
    }

    Map<String, Object> analyze(RepositorySnapshot snapshot) {
        return analyzeInternal(
                snapshot.owner(),
                snapshot.repo(),
                snapshot.analyzedRef(),
                snapshot
        );
    }

    private Map<String, Object> analyzeInternal(
            String owner,
            String repo,
            String requestedRef,
            RepositorySnapshot snapshot) {

        validateRepositoryName(owner, "owner");
        validateRepositoryName(repo, "repository");

        if (requestedRef != null) {
            validateRef(requestedRef);
        }

        try {
            Map<?, ?> metadata = snapshot != null
                    ? snapshot.metadata()
                    : github.get()
                    .uri("/repos/{owner}/{repo}", owner, repo)
                    .retrieve()
                    .body(Map.class);

            if (metadata == null
                    || !(metadata.get("default_branch") instanceof String defaultBranch)
                    || defaultBranch.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "GitHub returned invalid repository metadata."
                );
            }

            String branch = requestedRef == null
                    ? defaultBranch
                    : requestedRef;

            Map<?, ?> treeResponse = snapshot != null
                    ? snapshot.tree()
                    : github.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/repos/{owner}/{repo}/git/trees/{branch}")
                            .queryParam("recursive", "1")
                            .build(owner, repo, branch))
                    .retrieve()
                    .body(Map.class);

            if (treeResponse == null
                    || !(treeResponse.get("tree") instanceof List<?> tree)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "GitHub returned an invalid repository tree."
                );
            }

            Set<String> repositoryFiles = new LinkedHashSet<>();
            Set<String> sourceFiles = new LinkedHashSet<>();
            List<Map<String, Object>> fileEntries = new ArrayList<>();

            for (Object item : tree) {
                if (!(item instanceof Map<?, ?> entry)
                        || !"blob".equals(entry.get("type"))
                        || !(entry.get("path") instanceof String path)
                        || isExcludedPath(path)) {
                    continue;
                }

                if (isResolvablePath(path)) {
                    repositoryFiles.add(path);
                }

                if (!isSupportedSource(path)) {
                    continue;
                }

                sourceFiles.add(path);
                fileEntries.add(toFileEntry(entry, path));
            }

            fileEntries.sort(Comparator.comparing(
                    entry -> String.valueOf(entry.get("path"))
            ));

            List<String> analyzedFiles = new ArrayList<>();
            Map<String, String> analyzedSources = new LinkedHashMap<>();

            Map<String, String> javaTypes = new LinkedHashMap<>();
            Map<String, String> javaPackages = new LinkedHashMap<>();

            int skippedFiles = 0;

            // Pass 1: fetch source files and index Java types.
            for (Map<String, Object> entry : fileEntries) {
                if (analyzedSources.size() >= MAX_FILES) {
                    skippedFiles++;
                    continue;
                }

                Object sizeValue = entry.get("size");

                if (sizeValue instanceof Number size
                        && size.longValue() > MAX_FILE_BYTES) {
                    skippedFiles++;
                    continue;
                }

                String path = String.valueOf(entry.get("path"));
                Object shaValue = entry.get("sha");

                if (!(shaValue instanceof String sha) || sha.isBlank()) {
                    skippedFiles++;
                    continue;
                }

                Map<?, ?> blob = snapshot != null
                        ? snapshot.blob(sha)
                        : github.get()
                        .uri("/repos/{owner}/{repo}/git/blobs/{sha}",
                                owner, repo, sha)
                        .retrieve()
                        .body(Map.class);

                if (blob == null
                        || !(blob.get("content") instanceof String content)) {
                    skippedFiles++;
                    continue;
                }

                byte[] bytes = Base64.getMimeDecoder().decode(content);

                if (bytes.length > MAX_FILE_BYTES) {
                    skippedFiles++;
                    continue;
                }

                String source = new String(bytes, StandardCharsets.UTF_8);

                analyzedSources.put(path, source);
                analyzedFiles.add(path);

                if (".java".equals(extensionOf(path))) {
                    indexJavaTypes(path, source, javaPackages, javaTypes);
                }
            }

            List<Map<String, Object>> dependencies = new ArrayList<>();
            List<Map<String, Object>> unresolvedImports = new ArrayList<>();

            // Pass 2: resolve imports using the complete source index.
            for (Map.Entry<String, String> sourceEntry
                    : analyzedSources.entrySet()) {

                extractDependencies(
                        sourceEntry.getKey(),
                        sourceEntry.getValue(),
                        repositoryFiles,
                        javaTypes,
                        javaPackages,
                        dependencies,
                        unresolvedImports
                );
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("repository", metadata.get("full_name"));
            response.put("defaultBranch", defaultBranch);
            response.put("analyzedRef", branch);
            response.put("sourceFileCount", sourceFiles.size());
            response.put("analyzedFileCount", analyzedFiles.size());
            response.put("skippedFileCount", skippedFiles);
            response.put(
                    "truncated",
                    Boolean.TRUE.equals(treeResponse.get("truncated"))
            );
            response.put("dependencyCount", dependencies.size());
            response.put("unresolvedImportCount", unresolvedImports.size());
            response.put("sourceFiles", new ArrayList<>(sourceFiles));
            response.put("analyzedFiles", analyzedFiles);
            response.put("dependencies", dependencies);

            response.put(
                    "impactAnalysis",
                    calculateImpactAnalysis(analyzedFiles, dependencies)
            );

            response.put("unresolvedImports", unresolvedImports);
            response.put(
                    "note",
                    "Static import analysis only. Dynamic imports, aliases, "
                            + "and language-specific resolution rules may be incomplete."
            );

            return response;

        } catch (ResponseStatusException ex) {
            throw ex;

        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();

            if (code == 404) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Repository, reference, or source file not found, "
                                + "or not publicly accessible."
                );
            }

            if (code == 403 || code == 429) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GitHub API rate limit or access restriction reached."
                );
            }

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "GitHub source retrieval failed."
            );

        } catch (RestClientException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Unable to connect to GitHub."
            );

        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "A source file could not be decoded."
            );
        }
    }

    /**
     * Calculates direct and transitive source-file dependents.
     *
     * If A imports B, changing B may affect A. The reverse graph
     * makes this traversal efficient.
     */
    private Map<String, Object> calculateImpactAnalysis(
            List<String> analyzedFiles,
            List<Map<String, Object>> dependencies) {

        Map<String, Set<String>> reverseGraph = new LinkedHashMap<>();

        for (String file : analyzedFiles) {
            reverseGraph.put(file, new LinkedHashSet<>());
        }

        for (Map<String, Object> dependency : dependencies) {
            if (!"internal".equals(dependency.get("kind"))) {
                continue;
            }

            Object sourceValue = dependency.get("source");
            Object targetValue = dependency.get("target");

            if (!(sourceValue instanceof String source)
                    || !(targetValue instanceof String target)
                    || !reverseGraph.containsKey(source)
                    || !reverseGraph.containsKey(target)) {
                continue;
            }

            reverseGraph.get(target).add(source);
        }

        Map<String, Object> impactAnalysis = new LinkedHashMap<>();

        for (String changedFile : analyzedFiles) {
            Set<String> visited = new LinkedHashSet<>();
            List<String> directDependents = new ArrayList<>();
            List<String> transitiveDependents = new ArrayList<>();
            List<String> frontier = new ArrayList<>();

            visited.add(changedFile);
            frontier.add(changedFile);

            boolean firstLevel = true;
            int depth = 1;
            int maxImpactDepth = 0;
            boolean participatesInCycle = false;

            Map<String, Integer> dependentDistances =
                    new java.util.TreeMap<>();

            while (!frontier.isEmpty()) {
                List<String> nextLevel = new ArrayList<>();

                for (String current : frontier) {
                    for (String dependent :
                            reverseGraph.getOrDefault(current, Set.of())) {

                        if (changedFile.equals(dependent)) {
                            participatesInCycle = true;
                        }

                        if (!visited.add(dependent)) {
                            continue;
                        }

                        dependentDistances.put(dependent, depth);
                        maxImpactDepth = Math.max(maxImpactDepth, depth);

                        nextLevel.add(dependent);

                        if (firstLevel) {
                            directDependents.add(dependent);
                        } else {
                            transitiveDependents.add(dependent);
                        }
                    }
                }

                frontier = nextLevel;
                firstLevel = false;
                depth++;
            }

            directDependents.sort(java.util.Comparator.naturalOrder());
            transitiveDependents.sort(java.util.Comparator.naturalOrder());

            Map<String, Object> fileImpact = new LinkedHashMap<>();
            fileImpact.put("directDependents", directDependents);
            fileImpact.put("transitiveDependents", transitiveDependents);
            fileImpact.put(
                    "impactCount",
                    directDependents.size() + transitiveDependents.size()
            );

            fileImpact.put("dependentDistances", dependentDistances);
            fileImpact.put("maxImpactDepth", maxImpactDepth);
            fileImpact.put("participatesInCycle", participatesInCycle);

            impactAnalysis.put(changedFile, fileImpact);
        }

        return impactAnalysis;
    }

    private Map<String, Object> toFileEntry(
            Map<?, ?> entry,
            String path) {

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("path", path);
        result.put("sha", entry.get("sha"));
        result.put("size", entry.get("size"));
        return result;
    }

    private String maskJavaNonCode(String source) {
        char[] masked = source.toCharArray();

        final int NORMAL = 0;
        final int LINE_COMMENT = 1;
        final int BLOCK_COMMENT = 2;
        final int STRING = 3;
        final int CHARACTER = 4;
        final int TEXT_BLOCK = 5;

        int state = NORMAL;
        int index = 0;

        while (index < masked.length) {
            char current = masked[index];
            char next = index + 1 < masked.length ? masked[index + 1] : '\0';

            if (state == NORMAL) {
                if (current == '/' && next == '/') {
                    maskJavaRange(masked, index, 2);
                    index += 2;
                    state = LINE_COMMENT;
                } else if (current == '/' && next == '*') {
                    maskJavaRange(masked, index, 2);
                    index += 2;
                    state = BLOCK_COMMENT;
                } else if (current == '"' && index + 2 < masked.length
                        && masked[index + 1] == '"' && masked[index + 2] == '"') {
                    maskJavaRange(masked, index, 3);
                    index += 3;
                    state = TEXT_BLOCK;
                } else if (current == '"') {
                    maskJavaRange(masked, index, 1);
                    index++;
                    state = STRING;
                } else if (current == '\'') {
                    maskJavaRange(masked, index, 1);
                    index++;
                    state = CHARACTER;
                } else {
                    index++;
                }
            } else if (state == LINE_COMMENT) {
                if (current == '\n' || current == '\r') {
                    state = NORMAL;
                    index++;
                } else {
                    maskJavaRange(masked, index, 1);
                    index++;
                }
            } else if (state == BLOCK_COMMENT) {
                if (current == '*' && next == '/') {
                    maskJavaRange(masked, index, 2);
                    index += 2;
                    state = NORMAL;
                } else {
                    maskJavaRange(masked, index, 1);
                    index++;
                }
            } else if (state == STRING || state == CHARACTER) {
                char delimiter = state == STRING ? '"' : '\'';

                if (current == '\\') {
                    maskJavaRange(masked, index, Math.min(2, masked.length - index));
                    index += Math.min(2, masked.length - index);
                } else if (current == delimiter) {
                    maskJavaRange(masked, index, 1);
                    index++;
                    state = NORMAL;
                } else {
                    maskJavaRange(masked, index, 1);
                    index++;
                }
            } else {
                if (current == '\\') {
                    maskJavaRange(masked, index, Math.min(2, masked.length - index));
                    index += Math.min(2, masked.length - index);
                } else if (current == '"' && index + 2 < masked.length
                        && masked[index + 1] == '"' && masked[index + 2] == '"') {
                    maskJavaRange(masked, index, 3);
                    index += 3;
                    state = NORMAL;
                } else {
                    maskJavaRange(masked, index, 1);
                    index++;
                }
            }
        }

        return new String(masked);
    }

    private void maskJavaRange(char[] source, int start, int length) {
        for (int offset = start; offset < start + length; offset++) {
            if (source[offset] != '\n' && source[offset] != '\r') {
                source[offset] = ' ';
            }
        }
    }

    private void indexJavaTypes(
            String path,
            String source,
            Map<String, String> javaPackages,
            Map<String, String> javaTypes) {

        String indexableSource = maskJavaNonCode(source);

        Matcher packageMatcher = JAVA_PACKAGE_PATTERN.matcher(indexableSource);

        String packageName = packageMatcher.find()
                ? packageMatcher.group(1)
                : "";

        javaPackages.put(path, packageName);

        Matcher typeMatcher = JAVA_TYPE_PATTERN.matcher(indexableSource);

        while (typeMatcher.find()) {
            String typeName = typeMatcher.group(1);

            String qualifiedName = packageName.isEmpty()
                    ? typeName
                    : packageName + "." + typeName;

            javaTypes.putIfAbsent(qualifiedName, path);
        }
    }

    private void extractDependencies(
            String sourcePath,
            String source,
            Set<String> repositoryFiles,
            Map<String, String> javaTypes,
            Map<String, String> javaPackages,
            List<Map<String, Object>> dependencies,
            List<Map<String, Object>> unresolvedImports) {

        String extension = extensionOf(sourcePath);
        Set<ImportReference> imports = new LinkedHashSet<>();

        if (".java".equals(extension)) {
            Matcher matcher = JAVA_IMPORT_PATTERN.matcher(source);

            while (matcher.find()) {
                String importPath = matcher.group(2);
                String resolutionPath = importPath;

                if (matcher.group(1) != null) {
                    int lastDot = resolutionPath.lastIndexOf('.');

                    if (lastDot > 0) {
                        resolutionPath = resolutionPath.substring(0, lastDot);
                    }
                }

                imports.add(new ImportReference(importPath, resolutionPath));
            }

        } else {
            Matcher importsMatcher = JS_IMPORT_PATTERN.matcher(source);

            while (importsMatcher.find()) {
                String importPath = importsMatcher.group(1);
                imports.add(new ImportReference(importPath, importPath));
            }

            Matcher requireMatcher = JS_REQUIRE_PATTERN.matcher(source);

            while (requireMatcher.find()) {
                String importPath = requireMatcher.group(1);
                imports.add(new ImportReference(importPath, importPath));
            }
        }

        for (ImportReference reference : imports) {
            String importPath = reference.importPath();

            if (".java".equals(extension)) {
                List<String> resolvedPaths = resolveJavaImport(
                        sourcePath,
                        reference.resolutionPath(),
                        javaTypes,
                        javaPackages
                );

                if (resolvedPaths.isEmpty()) {
                    addJavaDependency(
                            sourcePath,
                            importPath,
                            null,
                            dependencies
                    );
                } else {
                    for (String resolvedPath : resolvedPaths) {
                        addJavaDependency(
                                sourcePath,
                                importPath,
                                resolvedPath,
                                dependencies
                        );
                    }
                }

            } else if (importPath.startsWith(".")) {
                String resolved = resolveRelativeImport(
                        sourcePath,
                        importPath,
                        repositoryFiles
                );

                addDependency(
                        sourcePath,
                        importPath,
                        resolved,
                        dependencies,
                        unresolvedImports
                );

            } else {
                Map<String, Object> dependency = new LinkedHashMap<>();
                dependency.put("source", sourcePath);
                dependency.put("import", importPath);
                dependency.put("kind", "external");
                dependencies.add(dependency);
            }
        }
    }

    private record ImportReference(
            String importPath,
            String resolutionPath) {
    }

    private void addJavaDependency(
            String sourcePath,
            String importPath,
            String resolvedPath,
            List<Map<String, Object>> dependencies) {

        Map<String, Object> dependency = new LinkedHashMap<>();
        dependency.put("source", sourcePath);
        dependency.put("import", importPath);

        if (resolvedPath != null) {
            dependency.put("target", resolvedPath);
            dependency.put("kind", "internal");
        } else {
            dependency.put("kind", "external");
        }

        dependencies.add(dependency);
    }

    private List<String> resolveJavaImport(
            String sourcePath,
            String importPath,
            Map<String, String> javaTypes,
            Map<String, String> javaPackages) {

        if (importPath.endsWith(".*")) {
            String wildcardBase = importPath.substring(
                    0, importPath.length() - 2
            );

            String enclosingType = javaTypes.get(wildcardBase);

            if (enclosingType != null && !enclosingType.equals(sourcePath)) {
                return List.of(enclosingType);
            }

            return javaPackages.entrySet().stream()
                    .filter(entry -> wildcardBase.equals(entry.getValue()))
                    .map(entry -> entry.getKey())
                    .filter(path -> !path.equals(sourcePath))
                    .sorted()
                    .toList();
        }

        String exactMatch = javaTypes.get(importPath);

        if (exactMatch != null && !exactMatch.equals(sourcePath)) {
            return List.of(exactMatch);
        }

        String candidate = importPath;

        while (candidate.contains(".")) {
            int lastDot = candidate.lastIndexOf('.');
            candidate = candidate.substring(0, lastDot);

            String resolved = javaTypes.get(candidate);

            if (resolved != null && !resolved.equals(sourcePath)) {
                return List.of(resolved);
            }
        }

        return List.of();
    }

    private void addDependency(
            String source,
            String importPath,
            String resolvedPath,
            List<Map<String, Object>> dependencies,
            List<Map<String, Object>> unresolvedImports) {

        Map<String, Object> dependency = new LinkedHashMap<>();
        dependency.put("source", source);
        dependency.put("import", importPath);

        if (resolvedPath != null) {
            dependency.put("target", resolvedPath);
            dependency.put("kind", "internal");
            dependencies.add(dependency);

        } else if (!importPath.startsWith(".")) {
            dependency.put("kind", "external");
            dependencies.add(dependency);

        } else {
            Map<String, Object> unresolved = new LinkedHashMap<>();
            unresolved.put("source", source);
            unresolved.put("import", importPath);
            unresolvedImports.add(unresolved);
        }
    }

    private String resolveRelativeImport(
            String sourcePath,
            String importPath,
            Set<String> repositoryFiles) {

        int lastSlash = sourcePath.lastIndexOf('/');

        String directory = lastSlash >= 0
                ? sourcePath.substring(0, lastSlash + 1)
                : "";

        String normalized = normalizePath(directory + importPath);

        if (normalized == null) {
            return null;
        }

        if (repositoryFiles.contains(normalized)) {
            return normalized;
        }

        for (String extension : RESOLUTION_EXTENSIONS) {
            String candidate = normalized + extension;

            if (repositoryFiles.contains(candidate)) {
                return candidate;
            }
        }

        for (String extension : RESOLUTION_EXTENSIONS) {
            String candidate = normalized + "/index" + extension;

            if (repositoryFiles.contains(candidate)) {
                return candidate;
            }
        }

        return null;
    }

    private String normalizePath(String path) {
        List<String> segments = new ArrayList<>();

        for (String segment : path.replace('\\', '/').split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }

            if ("..".equals(segment)) {
                if (segments.isEmpty()) {
                    return null;
                }

                segments.remove(segments.size() - 1);
            } else {
                segments.add(segment);
            }
        }

        return String.join("/", segments);
    }

    private boolean isSupportedSource(String path) {
        return SOURCE_EXTENSIONS.contains(extensionOf(path));
    }

    private boolean isResolvablePath(String path) {
        String extension = extensionOf(path);

        return SOURCE_EXTENSIONS.contains(extension)
                || RESOLUTION_EXTENSIONS.contains(extension);
    }

    private String extensionOf(String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');

        if (dot <= slash) {
            return "";
        }

        return path.substring(dot).toLowerCase(Locale.ROOT);
    }

    private boolean isExcludedPath(String path) {
        String lower = "/" + path.toLowerCase(Locale.ROOT) + "/";

        return lower.contains("/node_modules/")
                || lower.contains("/vendor/")
                || lower.contains("/.git/")
                || lower.contains("/build/")
                || lower.contains("/dist/")
                || lower.contains("/target/")
                || lower.contains("/.next/");
    }

    private void validateRepositoryName(String value, String label) {
        if (value == null
                || !value.matches("[A-Za-z0-9_.-]{1,100}")
                || ".".equals(value)
                || "..".equals(value)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid GitHub " + label + " name."
            );
        }
    }

    private void validateRef(String ref) {
        RepositoryReferenceValidator.validate(
                ref, "Invalid dependency analysis reference."
        );
    }
}

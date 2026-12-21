package com.tracemind.backend.analysis;

import java.time.Duration;
import java.util.HashMap;

import org.springframework.web.client.RestClientException;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * Request-local repository evidence shared by analysis services.
 * Instances must not be reused across independent reports.
 */
final class RepositorySnapshot {

    private static final int MAX_BLOB_REQUESTS = 130;
    private static final int MAX_CACHED_BLOBS = 130;
    private static final int MAX_CACHED_CONTENT_CHARS = 300_000;

    private final RestClient github;
    private final String owner;
    private final String repo;
    private final Map<?, ?> metadata;
    private final Map<?, ?> tree;
    private final String defaultBranch;
    private final String analyzedRef;

    private final Map<String, Map<?, ?>> blobs = new HashMap<>();

    private final int blobRequestLimit;
    private final java.util.function.LongSupplier nanoTime;
    private final long startedAt;

    private String blobRetrievalStopReason = "NONE";

    private int blobRequestCount;


    int blobRequestCount() {
        return blobRequestCount;
    }

    boolean blobBudgetExhausted() {
        return !"NONE".equals(blobRetrievalStopReason);
    }

    String blobRetrievalStopReason() {
        return blobRetrievalStopReason;
    }

    RepositorySnapshot(
            RestClient github,
            String owner,
            String repo,
            String requestedRef) {
        this(github, owner, repo, requestedRef,
                false, MAX_BLOB_REQUESTS);
    }

    RepositorySnapshot(
            RestClient github,
            String owner,
            String repo,
            String requestedRef,
            boolean enforcePublicAccess,
            int blobRequestLimit) {
        this(github, owner, repo, requestedRef,
                enforcePublicAccess, blobRequestLimit,
                System::nanoTime);
    }

    RepositorySnapshot(
            RestClient github,
            String owner,
            String repo,
            String requestedRef,
            boolean enforcePublicAccess,
            int blobRequestLimit,
            java.util.function.LongSupplier nanoTime) {

        this.nanoTime = nanoTime;
        this.startedAt = nanoTime.getAsLong();
        this.blobRequestLimit = blobRequestLimit;
        this.github = github;
        this.owner = owner;
        this.repo = repo;

        this.metadata = github.get()
                .uri("/repos/{owner}/{repo}", owner, repo)
                .retrieve()
                .body(Map.class);

        if (metadata == null
                || !(metadata.get("default_branch") instanceof String branch)
                || branch.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "GitHub returned invalid repository metadata."
            );
        }

        if (enforcePublicAccess
                && (!Boolean.FALSE.equals(metadata.get("private"))
                || !"public".equals(metadata.get("visibility")))) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Repository not found or not publicly accessible."
            );
        }

        this.defaultBranch = branch;
        this.analyzedRef = requestedRef == null
                ? defaultBranch
                : requestedRef;

        this.tree = github.get()
                .uri(builder -> builder
                        .path("/repos/{owner}/{repo}/git/trees/{ref}")
                        .queryParam("recursive", "1")
                        .build(owner, repo, analyzedRef))
                .retrieve()
                .body(Map.class);

        if (tree == null
                || !(tree.get("tree") instanceof List<?>)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "GitHub returned an invalid repository tree."
            );
        }
    }

    Map<?, ?> metadata() {
        return metadata;
    }

    Map<?, ?> tree() {
        return tree;
    }

    String defaultBranch() {
        return defaultBranch;
    }

    String analyzedRef() {
        return analyzedRef;
    }

    String owner() {
        return owner;
    }

    String repo() {
        return repo;
    }

    String treeSha() {
        return tree.get("sha") instanceof String sha
                ? sha
                : null;
    }

    Map<?, ?> languages() {
        return github.get()
                .uri("/repos/{owner}/{repo}/languages", owner, repo)
                .retrieve()
                .body(Map.class);
    }

    Map<?, ?> blob(String sha) {
        if (sha == null || sha.isBlank()) {
            throw new IllegalArgumentException("Blob SHA is required.");
        }

        if (blobs.containsKey(sha)) {
            return blobs.get(sha);
        }

        if (!"NONE".equals(blobRetrievalStopReason)) {
            return null;
        }

        if (blobRequestCount >= blobRequestLimit) {
            blobRetrievalStopReason = "REQUEST_LIMIT";
            return null;
        }

        if (nanoTime.getAsLong() - startedAt
                >= Duration.ofSeconds(60).toNanos()) {
            blobRetrievalStopReason = "DEADLINE";
            return null;
        }

        blobRequestCount++;

        Map<?, ?> response;

        try {
            response = github.get()
                    .uri("/repos/{owner}/{repo}/git/blobs/{sha}",
                            owner, repo, sha)
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientException ex) {
            blobRetrievalStopReason = "UPSTREAM_FAILURE";

            var logger = org.slf4j.LoggerFactory
                    .getLogger(RepositorySnapshot.class);

            if (ex instanceof
                    org.springframework.web.client.RestClientResponseException responseError) {
                logger.warn(
                        "Repository blob retrieval stopped: HTTP status={}, requests={}",
                        responseError.getStatusCode().value(),
                        blobRequestCount);
            } else {
                logger.warn(
                        "Repository blob retrieval stopped: cause={}, requests={}",
                        ex.getClass().getSimpleName(),
                        blobRequestCount);
            }

            return null;
        }

        if (blobs.size() < MAX_CACHED_BLOBS
                && (response == null
                || !(response.get("content") instanceof String content)
                || content.length() <= MAX_CACHED_CONTENT_CHARS)) {
            blobs.put(sha, response);
        }
        return response;
    }
}

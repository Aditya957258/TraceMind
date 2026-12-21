package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PullRequestEvidenceService {

    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 3;

    private final RestClient github;

    record Evidence(
            String repository,
            int number,
            String title,
            String state,
            boolean draft,
            String baseSha,
            String headSha,
            int reportedChangedFileCount,
            List<Map<?, ?>> files,
            boolean fileCoverageComplete,
            Boolean merged,
            Boolean mergeable,
            String mergeableState,
            boolean draftStatusKnown) {

        Evidence(
                String repository,
                int number,
                String title,
                String state,
                boolean draft,
                String baseSha,
                String headSha,
                int reportedChangedFileCount,
                List<Map<?, ?>> files,
                boolean fileCoverageComplete) {

            this(repository, number, title, state, draft,
                    baseSha, headSha,
                    reportedChangedFileCount, files,
                    fileCoverageComplete,
                    null, null, null, true);
        }
    }

    public PullRequestEvidenceService() {
        this(RepositorySnapshotFactory.publicGitHubClient());
    }

    PullRequestEvidenceService(RestClient.Builder builder) {
        this.github = builder
                .baseUrl("https://api.github.com")
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    Evidence collect(String owner, String repo, int number) {
        validateName(owner);
        validateName(repo);

        if (number <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid pull request number.");
        }

        try {
            Map<?, ?> repository = github.get()
                    .uri("/repos/{owner}/{repo}", owner, repo)
                    .retrieve()
                    .body(Map.class);

            if (repository == null
                    || !Boolean.FALSE.equals(repository.get("private"))
                    || !"public".equals(repository.get("visibility"))) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Repository not found or not publicly accessible.");
            }

            Map<?, ?> before = metadata(owner, repo, number);

            String baseSha = commitSha(before, "base");
            String headSha = commitSha(before, "head");

            int reportedCount = changedFileCount(before);

            List<Map<?, ?>> files = new ArrayList<>();
            Set<String> paths = new HashSet<>();

            for (int page = 1;
                    page <= MAX_PAGES && files.size() < reportedCount;
                    page++) {

                List<?> response = github.get()
                        .uri(
                            "/repos/{owner}/{repo}/pulls/{number}/files"
                            + "?per_page={size}&page={page}",
                            owner, repo, number, PAGE_SIZE, page)
                        .retrieve()
                        .body(List.class);

                if (response == null || response.size() > PAGE_SIZE) {
                    throw invalidEvidence();
                }

                for (Object item : response) {
                    if (!(item instanceof Map<?, ?> file)
                            || !(file.get("filename") instanceof String name)
                            || name.isBlank()
                            || !paths.add(name)) {
                        throw invalidEvidence();
                    }

                    files.add(file);
                }

                if (response.size() < PAGE_SIZE) {
                    break;
                }
            }

            Map<?, ?> after = metadata(owner, repo, number);

            if (!baseSha.equals(commitSha(after, "base"))
                    || !headSha.equals(commitSha(after, "head"))
                    || reportedCount != changedFileCount(after)
                    || files.size() > reportedCount) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Pull request changed during analysis. Please retry.");
            }

            return new Evidence(
                    owner + "/" + repo,
                    number,
                    requiredString(after, "title"),
                    requiredString(after, "state"),
                    Boolean.TRUE.equals(after.get("draft")),
                    baseSha,
                    headSha,
                    reportedCount,
                    List.copyOf(files),
                    files.size() == reportedCount,
                    optionalBoolean(after, "merged"),
                    optionalBoolean(after, "mergeable"),
                    optionalMergeableState(after),
                    after.get("draft") instanceof Boolean
            );

        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();

            if (status == 403 || status == 429) {
                var headers = ex.getResponseHeaders();

                org.slf4j.LoggerFactory
                        .getLogger(PullRequestEvidenceService.class)
                        .warn(
                            "GitHub PR retrieval rejected: "
                            + "status={}, remaining={}, reset={}, "
                            + "retryAfter={}",
                            status,
                            headers == null ? null :
                                headers.getFirst("X-RateLimit-Remaining"),
                            headers == null ? null :
                                headers.getFirst("X-RateLimit-Reset"),
                            headers == null ? null :
                                headers.getFirst("Retry-After")
                        );
            }

            if (status == 404) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Repository or pull request not found.");
            }

            if (status == 403 || status == 429) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GitHub rate limit or access restriction reached.");
            }

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "GitHub pull request retrieval failed.");

        } catch (RestClientException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Unable to connect to GitHub.");
        }
    }

    private Map<?, ?> metadata(
            String owner, String repo, int number) {

        Map<?, ?> response = github.get()
                .uri("/repos/{owner}/{repo}/pulls/{number}",
                        owner, repo, number)
                .retrieve()
                .body(Map.class);

        if (response == null
                || !Integer.valueOf(number).equals(response.get("number"))) {
            throw invalidEvidence();
        }

        return response;
    }

    private String commitSha(Map<?, ?> metadata, String side) {
        if (!(metadata.get(side) instanceof Map<?, ?> reference)
                || !(reference.get("sha") instanceof String sha)
                || !sha.matches("[a-fA-F0-9]{40}")) {
            throw invalidEvidence();
        }

        return sha;
    }

    private int changedFileCount(Map<?, ?> metadata) {
        if (!(metadata.get("changed_files") instanceof Integer count)
                || count < 0) {
            throw invalidEvidence();
        }

        return count;
    }

    private Boolean optionalBoolean(
            Map<?, ?> data, String key) {

        return data.get(key) instanceof Boolean value
                ? value : null;
    }

    private String optionalMergeableState(Map<?, ?> data) {

        if (!(data.get("mergeable_state") instanceof String state)) {
            return null;
        }

        return Set.of(
                "clean",
                "dirty",
                "blocked",
                "behind",
                "unstable",
                "draft",
                "unknown",
                "has_hooks"
        ).contains(state) ? state : null;
    }

    private String requiredString(Map<?, ?> data, String key) {
        if (!(data.get(key) instanceof String value)) {
            throw invalidEvidence();
        }

        return value;
    }

    private void validateName(String value) {
        if (value == null
                || !value.matches("[A-Za-z0-9_.-]{1,100}")
                || ".".equals(value)
                || "..".equals(value)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid GitHub repository identifier.");
        }
    }

    private ResponseStatusException invalidEvidence() {
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "GitHub returned invalid pull request evidence.");
    }
}

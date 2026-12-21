package com.tracemind.backend.analysis;

import java.time.Duration;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.client.RestClient;

@Service
public class RepositorySnapshotFactory {

    private final RestClient github;
    private final boolean enforcePublicAccess;
    private final int blobRequestLimit;

    public RepositorySnapshotFactory() {
        this(publicGitHubClient(),
                null, true);
    }

    static RestClient.Builder publicGitHubClient() {
        return publicGitHubClient(System.getenv("GITHUB_TOKEN"));
    }

    static RestClient.Builder publicGitHubClient(String githubToken) {

        SimpleClientHttpRequestFactory requestFactory =
                new SimpleClientHttpRequestFactory();

        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(10));

        RestClient.Builder builder = RestClient.builder()
                .requestFactory(requestFactory)
                .requestInterceptor(
                        new GitHubResponseSizeInterceptor());

        if (githubToken != null && !githubToken.isBlank()) {
            builder.defaultHeader(
                    "Authorization",
                    "Bearer " + githubToken.trim());
        }

        return builder;
    }

    RepositorySnapshotFactory(
            RestClient.Builder builder,
            String githubToken) {
        this(builder, githubToken, false);
    }

    RepositorySnapshotFactory(
            RestClient.Builder builder,
            String githubToken,
            boolean enforcePublicAccess) {

        this.enforcePublicAccess = enforcePublicAccess;
        this.blobRequestLimit =
                enforcePublicAccess
                && (githubToken == null || githubToken.isBlank())
                        ? 40 : 130;

        builder.baseUrl("https://api.github.com")
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28");

        if (githubToken != null && !githubToken.isBlank()) {
            builder.defaultHeader(
                    "Authorization",
                    "Bearer " + githubToken.trim()
            );
        }

        this.github = builder.build();
    }

    RepositorySnapshot create(
            String owner,
            String repo,
            String ref) {
        validateName(owner, "owner");
        validateName(repo, "repository");

        if (ref != null) {
            RepositoryReferenceValidator.validate(
                    ref, "Invalid repository reference."
            );
        }

        try {
            return new RepositorySnapshot(
                    github, owner, repo, ref,
                    enforcePublicAccess, blobRequestLimit);
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();

            if (status == 404) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Repository or reference not found."
                );
            }

            if (status == 403 || status == 429) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GitHub rate limit or access restriction reached."
                );
            }

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "GitHub repository retrieval failed."
            );
        } catch (RestClientException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Unable to connect to GitHub."
            );
        }
    }

    private void validateName(String value, String label) {
        if (value == null
                || !value.matches("[A-Za-z0-9_.-]{1,100}")
                || ".".equals(value)
                || "..".equals(value)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid GitHub " + label + "."
            );
        }
    }
}

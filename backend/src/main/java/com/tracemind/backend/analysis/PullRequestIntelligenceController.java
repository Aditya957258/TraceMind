package com.tracemind.backend.analysis;

import java.util.Map;
import java.util.concurrent.Semaphore;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/pull-request-intelligence")
public class PullRequestIntelligenceController {

    private final PullRequestIntelligenceService service;

    private final Semaphore analysisPermit = new Semaphore(1);

    public PullRequestIntelligenceController(
            PullRequestIntelligenceService service) {

        this.service = service;
    }

    public ResponseEntity<Map<String, Object>> analyze(
            String owner, String repo, int number) {

        return analyze(owner, repo, number, false);
    }

    @GetMapping("/{owner}/{repo}/{number}")
    public ResponseEntity<Map<String, Object>> analyze(
            @PathVariable String owner,
            @PathVariable String repo,
            @PathVariable int number,
            @RequestParam(
                    name = "includeAiReview",
                    defaultValue = "false")
            boolean includeAiReview) {

        if (!analysisPermit.tryAcquire()) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Pull request intelligence is busy. "
                    + "Please retry shortly."
            );
        }

        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(service.analyze(
                            owner, repo, number, includeAiReview));

        } finally {
            analysisPermit.release();
        }
    }
}

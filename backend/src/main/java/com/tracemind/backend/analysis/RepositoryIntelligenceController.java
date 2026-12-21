package com.tracemind.backend.analysis;

import java.util.Map;
import java.util.concurrent.Semaphore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/repository-intelligence")
public class RepositoryIntelligenceController {

    private final RepositoryIntelligenceOrchestrator orchestrator;

    private final Semaphore analysisPermit = new Semaphore(1);

    public RepositoryIntelligenceController(
            RepositoryIntelligenceOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @GetMapping("/{owner}/{repo}")
    public ResponseEntity<Map<String, Object>> analyze(
            @PathVariable String owner,
            @PathVariable String repo,
            @RequestParam(required = false) String ref,
            @RequestParam(defaultValue = "false") boolean includeAi) {

        if (!analysisPermit.tryAcquire()) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Repository intelligence is busy. Please retry shortly.");
        }

        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(orchestrator.analyze(
                            owner, repo, ref, includeAi));
        } finally {
            analysisPermit.release();
        }
    }
}

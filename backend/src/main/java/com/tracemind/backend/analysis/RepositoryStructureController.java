package com.tracemind.backend.analysis;

import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

@RestController
@RequestMapping("/api/v1/structure")
public class RepositoryStructureController {

    private final RepositoryStructureService structureService;

    @Autowired
    public RepositoryStructureController(
            RepositoryStructureService structureService) {
        this.structureService = structureService;
    }

    public RepositoryStructureController() {
        this(new RepositoryStructureService());
    }

    RepositoryStructureController(RestClient.Builder builder) {
        this(new RepositoryStructureService(builder));
    }

    @GetMapping("/{owner}/{repo}")
    public Map<String, Object> getRepositoryStructure(
            @PathVariable String owner,
            @PathVariable String repo) {

        return structureService.getRepositoryStructure(owner, repo);
    }
}

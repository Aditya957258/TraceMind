
package com.tracemind.backend.project;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    boolean existsByRepositoryUrlIgnoreCaseIn(List<String> repositoryUrls);
}

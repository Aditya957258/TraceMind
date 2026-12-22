
package com.tracemind.backend.project;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.transaction.annotation.Transactional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    List<Project> findAllByOwnerId(UUID ownerId);

    Optional<Project> findByIdAndOwnerId(
            Long id, UUID ownerId);

    boolean existsByOwnerIdAndRepositoryUrlIgnoreCaseIn(
            UUID ownerId, List<String> repositoryUrls);

    @Transactional
    long deleteByIdAndOwnerId(Long id, UUID ownerId);
}

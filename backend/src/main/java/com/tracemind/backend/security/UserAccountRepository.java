package com.tracemind.backend.security;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface UserAccountRepository
        extends JpaRepository<UserAccount, UUID> {

    Optional<UserAccount> findByEmail(String email);

    @org.springframework.data.jpa.repository.Lock(
            jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query(
            "select a from UserAccount a where a.id = :id")
    Optional<UserAccount> findForCredentialUpdate(
            @org.springframework.data.repository.query.Param("id")
            UUID id);

    boolean existsByEmail(String email);
}

package com.tracemind.backend.workspace;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface UserNotificationRepository
        extends JpaRepository<UserNotification, UUID> {

    Page<UserNotification>
            findAllByRecipientIdOrderByCreatedAtDescIdDesc(
                    UUID recipientId,
                    Pageable pageable);

    @org.springframework.data.jpa.repository.Lock(
            jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<UserNotification> findByIdAndRecipientId(
            UUID id,
            UUID recipientId);

    long countByRecipientIdAndReadAtIsNull(UUID recipientId);
}

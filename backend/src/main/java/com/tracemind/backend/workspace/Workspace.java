package com.tracemind.backend.workspace;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import java.util.Objects;

@Entity
@Table(name = "workspaces")
public class Workspace {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private Long version;

    protected Workspace() {
    }

    Workspace(String name) {
        this.id = UUID.randomUUID();
        this.name = validateName(name);
        this.createdAt = Instant.now();
    }

    static String validateName(String name) {
        String value = Objects.requireNonNull(name).strip();

        if (value.isBlank()
                || value.length() > 100
                || value.codePoints().anyMatch(c ->
                    Character.isISOControl(c)
                    || Character.getType(c) == Character.FORMAT
                    || Character.getType(c) == Character.SURROGATE
                    || Character.getType(c) == Character.LINE_SEPARATOR
                    || Character.getType(c) == Character.PARAGRAPH_SEPARATOR)) {
            throw new IllegalArgumentException(
                    "Invalid workspace name");
        }

        return value;
    }

    void rename(String name) {
        this.name = validateName(name);
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

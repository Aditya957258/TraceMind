package com.tracemind.backend.project;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:project_concurrency;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
class ProjectConcurrencyIntegrationTest {

    @Autowired
    private ProjectRepository repository;

    private Project project(UUID owner, String url) {
        return new Project(owner, "Test repository", null, url);
    }

    @Test
    void rejectsDuplicateRepositoryForSameAccount() {
        UUID owner = UUID.randomUUID();

        repository.saveAndFlush(project(
                owner, "https://github.com/example/TraceMind"));

        assertThrows(DataIntegrityViolationException.class,
                () -> repository.saveAndFlush(project(
                    owner, "https://github.com/example/TraceMind")));

        assertEquals(1, repository.findAllByOwnerId(owner).size());
    }

    @Test
    void rejectsCaseInsensitiveDuplicate() {
        UUID owner = UUID.randomUUID();

        repository.saveAndFlush(project(
                owner, "https://github.com/Example/TraceMind"));

        assertThrows(DataIntegrityViolationException.class,
                () -> repository.saveAndFlush(project(
                    owner, "https://github.com/example/tracemind")));

        assertEquals(1, repository.findAllByOwnerId(owner).size());
    }

    @Test
    void allowsSameRepositoryForDifferentAccounts() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        String url = "https://github.com/example/TraceMind";

        repository.saveAndFlush(project(first, url));
        repository.saveAndFlush(project(second, url));

        assertEquals(1, repository.findAllByOwnerId(first).size());
        assertEquals(1, repository.findAllByOwnerId(second).size());
    }

    @Test
    void preventsConcurrentDuplicateCreation() throws Exception {
        UUID owner = UUID.randomUUID();

        String url = "https://github.com/example/Concurrent";

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);

        try (var executor = Executors.newFixedThreadPool(2)) {

            var first = executor.submit(
                    () -> attempt(owner, url, ready, start));

            var second = executor.submit(
                    () -> attempt(owner, url, ready, start));

            try {
                assertTrue(ready.await(10, TimeUnit.SECONDS));
            } finally {
                start.countDown();
            }

            var results = List.of(
                    first.get(20, TimeUnit.SECONDS),
                    second.get(20, TimeUnit.SECONDS));

            assertEquals(1L, results.stream()
                    .filter(Boolean::booleanValue).count());

            assertEquals(1L, results.stream()
                    .filter(result -> !result).count());
        }

        assertEquals(1, repository.findAllByOwnerId(owner).size());
    }

    private boolean attempt(
            UUID owner,
            String url,
            CountDownLatch ready,
            CountDownLatch start) throws InterruptedException {

        ready.countDown();

        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Start timeout");
        }

        try {
            repository.saveAndFlush(project(owner, url));
            return true;
        } catch (DataIntegrityViolationException conflict) {
            return false;
        }
    }
}

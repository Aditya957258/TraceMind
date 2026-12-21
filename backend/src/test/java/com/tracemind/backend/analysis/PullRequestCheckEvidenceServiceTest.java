package com.tracemind.backend.analysis;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PullRequestCheckEvidenceServiceTest {

    private static final String SHA = "a".repeat(40);

    private static final String URL =
            "https://api.github.com/repos/acme/demo/commits/" + SHA;

    private static final String RUNS =
            URL + "/check-runs?per_page=100&filter=latest";

    private static final String STATUS =
            URL + "/status?per_page=100";

    private record Fixture(
            PullRequestCheckEvidenceService service,
            MockRestServiceServer server) {}

    private Fixture fixture() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();

        return new Fixture(
                new PullRequestCheckEvidenceService(builder), server);
    }

    private String runs(int count, String entries) {
        return """
                {"total_count":%d,"check_runs":[%s]}
                """.formatted(count, entries);
    }

    private String check(String status, String conclusion) {
        return """
                {"id":1,"head_sha":"%s","status":"%s","conclusion":"%s"}
                """.formatted(SHA, status, conclusion);
    }

    private String statuses(int count, String state, String entries) {
        return """
                {"sha":"%s","total_count":%d,
                 "state":"%s","statuses":[%s]}
                """.formatted(SHA, count, state, entries);
    }

    private String entry(String context, String state) {
        return """
                {"context":"%s","state":"%s"}
                """.formatted(context, state);
    }

    private String emptyStatuses() {
        return statuses(0, "pending", "");
    }

    private Map<String, Object> collect(
            String checks, String statuses) {

        var f = fixture();

        f.server().expect(requestTo(RUNS))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess(
                        checks, MediaType.APPLICATION_JSON));

        f.server().expect(requestTo(STATUS))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess(
                        statuses, MediaType.APPLICATION_JSON));

        var result = f.service().collect("acme", "demo", SHA);

        f.server().verify();

        assertEquals(SHA, result.get("headSha"));
        assertEquals(false, result.get("requiredChecksVerified"));
        assertEquals(false, result.get("branchProtectionVerified"));

        return result;
    }

    @Test
    void successfulChecks() {
        var result = collect(
                runs(1, check("completed", "success")),
                emptyStatuses());

        assertEquals("PASSED", result.get("status"));
        assertEquals(true, result.get("coverageComplete"));
    }

    @Test
    void failedChecks() {
        assertEquals("FAILED", collect(
                runs(1, check("completed", "failure")),
                emptyStatuses()).get("status"));
    }

    @Test
    void pendingChecks() {
        assertEquals("PENDING", collect(
                runs(1, check("in_progress", "")),
                emptyStatuses()).get("status"));
    }

    @Test
    void noChecksAreNotPassing() {
        assertEquals("NO_CHECKS", collect(
                runs(0, ""), emptyStatuses()).get("status"));
    }

    @Test
    void incompletePagination() {
        var result = collect(
                runs(101, check("completed", "success")),
                emptyStatuses());

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));
    }

    @Test
    void rejectsDifferentHeadSha() {
        String wrong = check("completed", "success")
                .replace(SHA, "b".repeat(40));

        assertEquals("PARTIAL", collect(
                runs(1, wrong),
                emptyStatuses()).get("status"));
    }

    @Test
    void neutralChecksCannotBeOverriddenBySuccess() {
        assertEquals("PARTIAL", collect(
                runs(1, check("completed", "neutral")),
                statuses(1, "success", entry("ci", "success"))
        ).get("status"));
    }

    @Test
    void successfulCommitStatus() {
        assertEquals("PASSED", collect(
                runs(0, ""),
                statuses(1, "success", entry("ci", "success"))
        ).get("status"));
    }

    @Test
    void detectsFailureDespiteSuccessfulAggregate() {
        assertEquals("FAILED", collect(
                runs(0, ""),
                statuses(1, "success", entry("ci", "failure"))
        ).get("status"));
    }

    @Test
    void rejectsMalformedStatusEntries() {
        assertEquals("PARTIAL", collect(
                runs(0, ""),
                statuses(1, "success", "{}")
        ).get("status"));
    }

    @Test
    void rejectsDuplicateStatusContexts() {
        String duplicate = entry("ci", "success");

        assertEquals("PARTIAL", collect(
                runs(0, ""),
                statuses(2, "success", duplicate + "," + duplicate)
        ).get("status"));
    }

    @Test
    void handlesUnavailableGitHubEvidence() {
        var f = fixture();

        f.server().expect(requestTo(RUNS))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        f.server().expect(requestTo(STATUS))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        var result = f.service().collect("acme", "demo", SHA);

        assertEquals("UNAVAILABLE", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));

        f.server().verify();
    }

    @Test
    void rejectsInvalidShaBeforeNetworkAccess() {
        var f = fixture();

        assertThrows(IllegalArgumentException.class,
                () -> f.service().collect("acme", "demo", "main"));

        f.server().verify();
    }

    @Test
    void rejectsDuplicateCheckRunIds() {

        String check = check("completed", "success");

        var result = collect(
                runs(2, check + "," + check),
                emptyStatuses());

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));
    }

    @Test
    void rejectsMissingCheckRunId() {

        String check = check("completed", "success")
                .replace("\"id\":1,", "");

        var result = collect(
                runs(1, check),
                emptyStatuses());

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));
    }

    @Test
    void acceptsDistinctLargeCheckRunIds() {

        String first = check("completed", "success")
                .replace("\"id\":1", "\"id\":5000000001");

        String second = check("completed", "success")
                .replace("\"id\":1", "\"id\":5000000002");

        var result = collect(
                runs(2, first + "," + second),
                emptyStatuses());

        assertEquals("PASSED", result.get("status"));
        assertEquals(true, result.get("coverageComplete"));
    }


    @Test
    void pendingRunsPreserveIncompleteCoverage() {
        var result = collect(
                runs(101, check("in_progress", "")),
                emptyStatuses());

        assertEquals("PENDING", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));
    }

    @Test
    void pendingCommitStatusesPreserveIncompleteCoverage() {
        var result = collect(
                runs(0, ""),
                statuses(101, "pending",
                        entry("ci", "pending")));

        assertEquals("PENDING", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));
    }

    @Test
    void failedChecksPreserveIncompleteCoverage() {
        var result = collect(
                runs(101, check("completed", "failure")),
                emptyStatuses());

        assertEquals("FAILED", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));
    }

    @Test
    void malformedAggregateStatusCannotBecomeNoChecks() {
        var result = collect(
                runs(0, ""),
                statuses(0, "invalid", ""));

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));

        assertEquals("UNAVAILABLE",
                ((Map<?, ?>) result.get("commitStatuses"))
                        .get("status"));
    }

    @Test
    void malformedAggregateCannotBeOverriddenByPassingRuns() {
        var result = collect(
                runs(1, check("completed", "success")),
                statuses(0, "invalid", ""));

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));
    }

    @Test
    void failedChecksTakePrecedenceOverPendingChecks() {
        var result = collect(
                runs(1, check("completed", "failure")),
                statuses(101, "pending",
                        entry("ci", "pending")));

        assertEquals("FAILED", result.get("status"));
        assertEquals(false, result.get("coverageComplete"));
    }

}

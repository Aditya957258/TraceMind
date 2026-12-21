import test from "node:test";
import assert from "node:assert/strict";

import {
  parsePullRequestReport,
  parsePullRequestUrl,
  buildPullRequestPath,
} from "../src/pullRequestApi.ts";

const SHA = "a".repeat(40);

function report() {
  return {
    pullRequest: {
      number: 1,
      title: "Example change",
      baseSha: "b".repeat(40),
      headSha: SHA,
    },
    coverage: { fileCoverageComplete: true },
    changeRisk: { riskLevel: "LOW" },
    testImpact: { status: "AVAILABLE" },
    review: { analysisMode: "DETERMINISTIC" },
    ciChecks: {
      headSha: SHA,
      status: "PASSED",
      coverageComplete: true,
    },
    mergeReadiness: {
      status: "READY_FOR_REVIEW",
      assessmentMode: "DETERMINISTIC",
      advisoryOnly: true,
      ciHeadVerified: true,
      evidenceComplete: true,
      blockers: [],
      reviewItems: [],
      evidenceGaps: [],
      limitations: [],
    },
  };
}

function staleReport() {
  const r = report();

  r.ciChecks.headSha = "c".repeat(40);

  Object.assign(r.mergeReadiness, {
    status: "INSUFFICIENT_EVIDENCE",
    ciHeadVerified: false,
    evidenceComplete: false,
    evidenceGaps: [{
      code: "CHECK_HEAD_MISMATCH",
      message: "CI evidence is stale.",
    }],
  });

  return r;
}

test("accepts consistent readiness evidence", () => {
  assert.doesNotThrow(() => parsePullRequestReport(report()));
});

test("accepts disclosed stale CI evidence", () => {
  assert.doesNotThrow(
    () => parsePullRequestReport(staleReport())
  );
});

test("rejects stale CI claiming readiness", () => {
  const r = staleReport();
  r.mergeReadiness.status = "READY_FOR_REVIEW";
  assert.throws(() => parsePullRequestReport(r));
});

test("rejects contradictory head verification", () => {
  const r = staleReport();
  r.mergeReadiness.ciHeadVerified = true;
  assert.throws(() => parsePullRequestReport(r));
});

test("rejects missing stale evidence warning", () => {
  const r = staleReport();
  r.mergeReadiness.evidenceGaps = [];
  assert.throws(() => parsePullRequestReport(r));
});

test("rejects false evidence completeness", () => {
  const r = staleReport();
  r.mergeReadiness.evidenceComplete = true;
  assert.throws(() => parsePullRequestReport(r));
});

test("rejects missing report section", () => {
  const r = report();
  delete r.ciChecks;
  assert.throws(() => parsePullRequestReport(r));
});

test("rejects non-string readiness status", () => {
  const r = report();
  r.mergeReadiness.status = ["READY_FOR_REVIEW"];
  assert.throws(() => parsePullRequestReport(r));
});

test("rejects readiness that contradicts blockers", () => {
  const r = report();
  r.mergeReadiness.status = "REVIEW_REQUIRED";
  r.mergeReadiness.blockers = [{ code: "CI_FAILED" }];
  assert.throws(() => parsePullRequestReport(r));
});

test("accepts blockers alongside incomplete evidence", () => {
  const r = staleReport();
  r.mergeReadiness.status = "BLOCKED";
  r.mergeReadiness.blockers = [{ code: "DRAFT_PR" }];
  assert.doesNotThrow(() => parsePullRequestReport(r));
});

test("rejects incomplete passing CI as ready", () => {
  const r = report();
  r.ciChecks.coverageComplete = false;
  assert.throws(() => parsePullRequestReport(r));
});

test("accepts valid GitHub PR URL", () => {
  assert.deepEqual(
    parsePullRequestUrl(
      "https://github.com/acme/demo/pull/123"
    ),
    { owner: "acme", repository: "demo", number: 123 }
  );
});

test("rejects malicious external hostname", () => {
  assert.throws(() => parsePullRequestUrl(
    "https://github.com.evil.example/acme/demo/pull/1"
  ));
});

test("rejects oversized PR number", () => {
  assert.throws(() => parsePullRequestUrl(
    "https://github.com/acme/demo/pull/2147483648"
  ));
});

test("rejects URL credentials", () => {
  assert.throws(() => parsePullRequestUrl(
    "https://user:password@github.com/acme/demo/pull/1"
  ));
});

test("rejects URL query parameters", () => {
  assert.throws(() => parsePullRequestUrl(
    "https://github.com/acme/demo/pull/1?token=example"
  ));
});

test("builds correct PR analysis endpoint", () => {
  assert.equal(
    buildPullRequestPath(
      { owner: "acme", repository: "demo", number: 1 },
      true
    ),
    "/pull-request-intelligence/acme/demo/1?includeAiReview=true"
  );
});

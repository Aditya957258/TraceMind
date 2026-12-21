export type Data = Record<string, unknown>;

export type PullRequestTarget = {
  owner: string;
  repository: string;
  number: number;
};

export type ReadinessStatus =
  | "READY_FOR_REVIEW"
  | "REVIEW_REQUIRED"
  | "BLOCKED"
  | "INSUFFICIENT_EVIDENCE";

export type PullRequestReport = Data & {
  pullRequest: Data;
  coverage: Data;
  changeRisk: Data;
  testImpact: Data;
  review: Data;
  ciChecks: Data;
  mergeReadiness: Data;
};

export function record(value: unknown): Data {
  return value !== null &&
    typeof value === "object" &&
    !Array.isArray(value)
    ? (value as Data)
    : {};
}

export function records(value: unknown): Data[] {
  return Array.isArray(value)
    ? value.map(record).filter(
        (item) => Object.keys(item).length > 0
      )
    : [];
}

export function strings(value: unknown): string[] {
  return Array.isArray(value)
    ? value.filter(
        (item): item is string => typeof item === "string"
      )
    : [];
}

export function display(value: unknown): string {
  return typeof value === "string" ||
    (typeof value === "number" && Number.isFinite(value))
    ? String(value)
    : "Unavailable";
}

export function parsePullRequestUrl(
  input: string
): PullRequestTarget {
  let url: URL;

  try {
    url = new URL(input.trim());
  } catch {
    throw new Error("Enter a valid GitHub pull request URL.");
  }

  if (
    url.protocol !== "https:" ||
    url.hostname !== "github.com" ||
    url.username ||
    url.password ||
    url.port ||
    url.search ||
    url.hash
  ) {
    throw new Error(
      "Use an HTTPS GitHub pull request URL without query parameters."
    );
  }

  const match = url.pathname.match(
    /^\/([A-Za-z0-9_.-]{1,100})\/([A-Za-z0-9_.-]{1,100})\/pull\/([1-9][0-9]*)\/?$/
  );

  if (!match) {
    throw new Error(
      "Expected: https://github.com/owner/repository/pull/123"
    );
  }

  const [, owner, repository, rawNumber] = match;
  const number = Number(rawNumber);

  if (
    [owner, repository].some(
      (part) => part === "." || part === ".."
    ) ||
    !Number.isSafeInteger(number) ||
    number < 1 ||
    number > 2147483647
  ) {
    throw new Error("Invalid pull request identifier.");
  }

  return { owner, repository, number };
}

export function buildPullRequestPath(
  target: PullRequestTarget,
  includeAiReview: boolean
): string {
  const params = new URLSearchParams({
    includeAiReview: String(includeAiReview),
  });

  return (
    `/pull-request-intelligence/` +
    `${encodeURIComponent(target.owner)}/` +
    `${encodeURIComponent(target.repository)}/` +
    `${target.number}?${params}`
  );
}

export function parsePullRequestReport(
  value: unknown
): PullRequestReport {
  const report = record(value);

  const sections = [
    "pullRequest",
    "coverage",
    "changeRisk",
    "testImpact",
    "review",
    "ciChecks",
    "mergeReadiness",
  ] as const;

  for (const section of sections) {
    if (!Object.keys(record(report[section])).length) {
      throw new Error(
        `Invalid pull request report: missing ${section}.`
      );
    }
  }

  const pr = record(report.pullRequest);
  const ci = record(report.ciChecks);
  const readiness = record(report.mergeReadiness);

  const shaPattern = /^[a-f0-9]{40}$/i;

  if (
    typeof pr.number !== "number" ||
    !Number.isSafeInteger(pr.number) ||
    pr.number < 1 ||
    typeof pr.title !== "string" ||
    typeof pr.baseSha !== "string" ||
    !shaPattern.test(pr.baseSha) ||
    typeof pr.headSha !== "string" ||
    !shaPattern.test(pr.headSha)
  ) {
    throw new Error("Invalid pull request metadata.");
  }

  if (
    typeof ci.headSha !== "string" ||
    ci.headSha.toLowerCase() !== pr.headSha.toLowerCase() ||
    readiness.ciHeadVerified !== true
  ) {
    throw new Error(
      "CI evidence does not match the pull request head."
    );
  }

  if (
    ![
      "READY_FOR_REVIEW",
      "REVIEW_REQUIRED",
      "BLOCKED",
      "INSUFFICIENT_EVIDENCE",
    ].includes(String(readiness.status)) ||
    readiness.advisoryOnly !== true ||
    readiness.assessmentMode !== "DETERMINISTIC" ||
    !Array.isArray(readiness.blockers) ||
    !Array.isArray(readiness.reviewItems) ||
    !Array.isArray(readiness.evidenceGaps) ||
    !Array.isArray(readiness.limitations)
  ) {
    throw new Error("Invalid merge readiness assessment.");
  }

  if (
    readiness.status === "READY_FOR_REVIEW" &&
    (
      ci.status !== "PASSED" ||
      ci.coverageComplete !== true ||
      readiness.blockers.length > 0 ||
      readiness.reviewItems.length > 0 ||
      readiness.evidenceGaps.length > 0
    )
  ) {
    throw new Error("Inconsistent merge readiness evidence.");
  }

  return report as PullRequestReport;
}

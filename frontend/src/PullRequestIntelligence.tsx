import { useRef, useState } from "react";
import type { FormEvent } from "react";

import {
  buildPullRequestPath,
  parsePullRequestUrl,
  parsePullRequestReport,
  display,
  record,
  records,
  strings,
} from "./pullRequestApi";

import type {
  PullRequestReport,
  PullRequestTarget,
} from "./pullRequestApi";

import "./PullRequestIntelligence.css";

type Props = {
  request: (path: string, init?: RequestInit) => Promise<unknown>;
};

function Metric({
  label,
  value,
  detail,
}: {
  label: string;
  value: unknown;
  detail?: unknown;
}) {
  return (
    <article className="pri-metric">
      <span>{label}</span>
      <strong>{display(value)}</strong>
      {detail !== undefined && (
        <small>{display(detail)}</small>
      )}
    </article>
  );
}


function ImpactPanel({ value }: { value: unknown }) {
  const impact = record(value);
  const files = records(impact.files);
  const affected = strings(impact.affectedFiles);
  const cycles = strings(impact.changedFilesInCycles);

  const [expanded, setExpanded] = useState<string | null>(null);
  const [showAll, setShowAll] = useState(false);

  const complete =
    impact.graphCoverageComplete === true &&
    impact.changedFileCoverageComplete === true;

  return (
    <article className="pri-card">
      <div className="pri-report-heading">
        <h3>Dependency impact</h3>
        <span className="pri-label">
          {impact.status === "AVAILABLE"
            ? complete ? "Complete coverage" : "Partial coverage"
            : display(impact.status)}
        </span>
      </div>

      <p>
        Explore files that may be affected by this pull request
        through static dependency relationships.
      </p>

      {impact.status !== "AVAILABLE" ? (
        <p>Dependency impact evidence is unavailable.</p>
      ) : (
        <>
          <div className="pri-metrics">
            <Metric
              label="Unique affected files"
              value={impact.uniqueAffectedFileCount}
            />
            <Metric
              label="Direct relationships"
              value={impact.totalDirectDependents}
            />
            <Metric
              label="Transitive relationships"
              value={impact.totalTransitiveDependents}
            />
            <Metric
              label="Maximum impact depth"
              value={impact.maxImpactDepth}
            />
            <Metric
              label="Affected outside changes"
              value={impact.affectedFilesOutsideChangeSetCount}
            />
            <Metric
              label="Changed files in cycles"
              value={cycles.length}
            />
          </div>

          {!complete && (
            <div className="pri-warning">
              Dependency coverage is incomplete.
              Additional affected files may not have been detected.
            </div>
          )}

          <h4>Impact by changed file</h4>

          {files.length === 0 && (
            <p>No file-level impact evidence was returned.</p>
          )}

          <div className="pri-impact-list">
            {files.map((file, index) => {
              const key = `${display(file.file)}-${index}`;
              const direct = strings(file.directDependents);
              const transitive = strings(file.transitiveDependents);
              const open = expanded === key;

              return (
                <div className="pri-impact-item" key={key}>
                  <button
                    type="button"
                    className="pri-impact-toggle"
                    aria-expanded={open}
                    onClick={() =>
                      setExpanded(open ? null : key)
                    }
                  >
                    <code>{display(file.file)}</code>
                    <span>
                      {direct.length} direct ·
                      {" "}{transitive.length} transitive
                      {" "}{open ? "−" : "+"}
                    </span>
                  </button>

                  {open && (
                    <div className="pri-impact-tree">
                      <div className="pri-impact-root">
                        {display(file.file)}
                      </div>

                      <div className="pri-impact-branch">
                        <strong>Direct dependents</strong>
                        {direct.length ? direct.map((path) => (
                          <code key={path}>{path}</code>
                        )) : <small>None returned</small>}
                      </div>

                      <div className="pri-impact-branch">
                        <strong>Transitive dependents</strong>
                        {transitive.length ? transitive.map((path) => (
                          <code key={path}>{path}</code>
                        )) : <small>None returned</small>}
                      </div>

                      <small>
                        Maximum depth: {display(file.maxImpactDepth)}
                      </small>

                      {file.participatesInCycle === true && (
                        <div className="pri-warning">
                          Circular dependency detected.
                        </div>
                      )}
                    </div>
                  )}
                </div>
              );
            })}
          </div>

          {cycles.length > 0 && (
            <>
              <h4>Circular dependencies</h4>
              <div className="pri-path-list">
                {cycles.map((path) => (
                  <code key={path}>{path}</code>
                ))}
              </div>
            </>
          )}

          <h4>Unique affected files</h4>

          <div className="pri-path-list">
            {(showAll ? affected : affected.slice(0, 10))
              .map((path) => (
                <code key={path}>{path}</code>
              ))}
          </div>

          {!affected.length && (
            <p>No affected files identified within available evidence.</p>
          )}

          {affected.length > 10 && (
            <button
              className="pri-secondary-button"
              type="button"
              onClick={() => setShowAll(!showAll)}
            >
              {showAll
                ? "Show fewer files"
                : `Show all ${affected.length} files`}
            </button>
          )}
        </>
      )}

      <p>
        Static base-reference analysis only.
        Runtime and newly introduced dependency relationships
        may not be represented.
      </p>
    </article>
  );
}


function EvidenceList({
  title,
  value,
  empty,
}: {
  title: string;
  value: unknown;
  empty: string;
}) {
  const items = records(value);

  return (
    <div className="pri-evidence-group">
      <h4>{title}</h4>

      {!items.length && <p>{empty}</p>}

      {items.map((item, index) => (
        <div
          className="pri-evidence-item"
          key={`${display(item.evidenceId ?? item.code)}-${index}`}
        >
          <div className="pri-report-heading">
            <strong>
              {display(item.title ?? item.rule ?? item.code)}
            </strong>

            {typeof item.severity === "string" && (
              <span className="pri-label">
                {item.severity}
              </span>
            )}
          </div>

          {typeof item.file === "string" && (
            <code>
              {item.file}
              {typeof item.line === "number"
                ? `:${item.line}`
                : ""}
            </code>
          )}

          {typeof item.message === "string" && (
            <p>{item.message}</p>
          )}

          {typeof item.explanation === "string" && (
            <p>{item.explanation}</p>
          )}

          {typeof item.action === "string" && (
            <p>{item.action}</p>
          )}

          {typeof item.recommendation === "string" && (
            <p>{item.recommendation}</p>
          )}

          {typeof item.evidenceId === "string" && (
            <small>Evidence: {item.evidenceId}</small>
          )}
        </div>
      ))}
    </div>
  );
}

function Limitations({ value }: { value: unknown }) {
  const items = Array.isArray(value)
    ? value.flatMap((entry) => {
        if (typeof entry === "string") {
          return entry.trim() ? [entry] : [];
        }
        if (!entry || typeof entry !== "object" ||
            Array.isArray(entry)) {
          return [];
        }
        const item = record(entry);
        const parts = [
          item.code,
          item.message,
          item.description,
        ].filter(
          (part): part is string =>
            typeof part === "string" && part.trim().length > 0
        );
        return parts.length ? [parts.join(" — ")] : [];
      })
    : [];

  if (!items.length) return null;

  return (
    <details className="pri-limitations">
      <summary>Analysis limitations ({items.length})</summary>
      <ul>
        {items.map((item, index) => (
          <li key={`${item}-${index}`}>{item}</li>
        ))}
      </ul>
    </details>
  );
}

function TestImpactPanel({ value }: { value: unknown }) {
  const tests = record(value);
  const recommended = records(tests.recommendedTests);

  return (
    <article className="pri-card">
      <div className="pri-report-heading">
        <h3>Test impact intelligence</h3>
        <span className="pri-label">
          {display(tests.status)}
        </span>
      </div>

      <p>
        Prioritized tests based on changed files,
        static dependencies and naming conventions.
      </p>

      <div className="pri-metrics">
        <Metric
          label="Candidate tests"
          value={tests.candidateTestCount}
        />
        <Metric
          label="Recommended tests"
          value={tests.recommendedTestCount}
        />
        <Metric
          label="Returned recommendations"
          value={recommended.length}
        />
      </div>

      {tests.status !== "AVAILABLE" && (
        <div className="pri-warning">
          Test impact evidence is incomplete.
          Additional tests may be necessary.
        </div>
      )}

      <h4>Recommended verification</h4>

      {!recommended.length && (
        <p>No test recommendations within available evidence.</p>
      )}

      <div className="pri-evidence-group">
        {recommended.map((test, index) => (
          <div
            className="pri-evidence-item"
            key={`${display(test.file)}-${index}`}
          >
            <div className="pri-report-heading">
              <code>{display(test.file)}</code>
              <span className="pri-label">
                Priority {display(test.priority)}
              </span>
            </div>

            <div className="pri-tags">
              {strings(test.reasons).map((reason, i) => (
                <span key={`${reason}-${i}`}>
                  {reason.replaceAll("_", " ")}
                </span>
              ))}
            </div>

            {strings(test.relatedChangedFiles).length > 0 && (
              <>
                <small>Related changed files</small>
                <div className="pri-path-list">
                  {strings(test.relatedChangedFiles)
                    .map((file, i) => (
                      <code key={`${file}-${i}`}>{file}</code>
                    ))}
                </div>
              </>
            )}
          </div>
        ))}
      </div>

      <p>
        Recommendations are not executed test results
        and do not establish runtime coverage.
      </p>

      {typeof tests.note === "string" && (
        <small>{tests.note}</small>
      )}
    </article>
  );
}

function ReviewPanel({ value }: { value: unknown }) {
  const review = record(value);
  const ai = record(review.aiAnalysis);
  const coverage = record(review.coverage);

  return (
    <article className="pri-card">
      <div className="pri-report-heading">
        <h3>Reviewer intelligence</h3>
        <span className="pri-label">
          {display(review.analysisMode)}
        </span>
      </div>

      <p>
        Review priorities selected from existing
        validated analysis evidence.
      </p>

      <div className="pri-metrics">
        <Metric label="AI status" value={ai.status} />
        <Metric
          label="Accepted selections"
          value={ai.acceptedSelectionCount}
        />
        <Metric
          label="Rejected selections"
          value={ai.rejectedSelectionCount}
        />
      </div>

      {coverage.catalogTruncated === true && (
        <div className="pri-warning">
          The review evidence catalog was truncated.
        </div>
      )}

      <EvidenceList
        title="High-severity findings"
        value={review.highSeverityFindings}
        empty="No high-severity findings in retained evidence."
      />

      <EvidenceList
        title="Prioritized review evidence"
        value={review.prioritizedEvidence}
        empty="No review priorities returned."
      />

      <EvidenceList
        title="Coverage warnings"
        value={review.coverageWarnings}
        empty="No coverage warnings returned."
      />

      <Limitations value={review.limitations} />
    </article>
  );
}

function CiPanel({
  value,
  headVerified,
}: {
  value: unknown;
  headVerified: boolean;
}) {
  const ci = record(value);
  const runs = record(ci.checkRuns);
  const statuses = record(ci.commitStatuses);

  return (
    <article className="pri-card">
      <div className="pri-report-heading">
        <h3>Continuous integration evidence</h3>
        <span className="pri-label">
          {headVerified ? display(ci.status) : "UNVERIFIED"}
        </span>
      </div>

      {!headVerified && (
        <div className="pri-warning" role="alert">
          CI evidence does not match the current pull request
          head. The reported counts below must not be treated
          as current verification results.
        </div>
      )}

      <div className="pri-metrics">
        <Metric
          label="Reported check runs"
          value={runs.reportedCount}
        />
        <Metric label="Passed" value={runs.passedCount} />
        <Metric label="Failed" value={runs.failedCount} />
        <Metric label="Pending" value={runs.pendingCount} />
        <Metric
          label="Neutral or skipped"
          value={runs.neutralOrSkippedCount}
        />
        <Metric label="Unknown" value={runs.unknownCount} />
      </div>

      <div className="pri-evidence-item">
        <strong>Commit status evidence</strong>
        <p>Status: {display(statuses.status)}</p>
        <small>
          Retrieved: {display(statuses.retrievedCount)}
          {" / "}{display(statuses.reportedCount)}
        </small>
      </div>

      <p>
        Head commit: <code>{display(ci.headSha)}</code>
      </p>

      {ci.coverageComplete !== true && (
        <div className="pri-warning">
          CI evidence coverage is incomplete.
        </div>
      )}

      <Limitations value={ci.limitations} />
    </article>
  );
}

function ReadinessPanel({ value }: { value: unknown }) {
  const readiness = record(value);

  const tone =
    readiness.status === "BLOCKED"
      ? "danger"
      : readiness.status === "READY_FOR_REVIEW"
        ? "review"
        : "warning";

  return (
    <article className={`pri-card pri-readiness-${tone}`}>
      <span className="pri-eyebrow">
        MERGE READINESS
      </span>

      <h3 className="pri-readiness">
        {display(readiness.status).replaceAll("_", " ")}
      </h3>

      <p>
        Deterministic advisory assessment.
        This does not authorize merging.
      </p>

      <div className="pri-metrics">
        <Metric
          label="Critical findings"
          value={readiness.criticalFindingCount}
        />
        <Metric
          label="High findings"
          value={readiness.highFindingCount}
        />
        <Metric
          label="Evaluated evidence"
          value={
            readiness.evidenceComplete === true
              ? "Complete"
              : "Incomplete"
          }
        />
      </div>

      <EvidenceList
        title="Merge blockers"
        value={readiness.blockers}
        empty="No blockers identified in evaluated evidence."
      />

      <EvidenceList
        title="Review requirements"
        value={readiness.reviewItems}
        empty="No review requirements returned."
      />

      <EvidenceList
        title="Evidence gaps"
        value={readiness.evidenceGaps}
        empty="No gaps reported in evaluated evidence."
      />

      <div className="pri-warning">
        Required checks, approvals and branch protection
        are not independently verified.
      </div>

      <Limitations value={readiness.limitations} />
    </article>
  );
}

export default function PullRequestIntelligence({
  request,
}: Props) {
  const [url, setUrl] = useState("");
  const [includeAi, setIncludeAi] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [exporting, setExporting] = useState(false);
  const [exportError, setExportError] = useState("");
  const exportBusy = useRef(false);
  const [report, setReport] =
    useState<PullRequestReport | null>(null);
  const [target, setTarget] =
    useState<PullRequestTarget | null>(null);

  const busy = useRef(false);

  async function analyze(
    event: FormEvent<HTMLFormElement>
  ) {
    event.preventDefault();

    if (busy.current || exportBusy.current) return;

    busy.current = true;
    setLoading(true);
    setError("");
    setExportError("");
    setReport(null);
    setTarget(null);

    try {
      const parsed = parsePullRequestUrl(url);

      const result = parsePullRequestReport(
        await request(
          buildPullRequestPath(parsed, includeAi)
        )
      );

      if (result.pullRequest.number !== parsed.number) {
        throw new Error(
          "The API returned a different pull request."
        );
      }

      setTarget(parsed);
      setReport(result);
    } catch (failure) {
      setError(
        failure instanceof Error
          ? failure.message
          : "Pull request analysis failed."
      );
    } finally {
      busy.current = false;
      setLoading(false);
    }
  }

  async function downloadReport() {
    if (!report || !target || exportBusy.current || busy.current) {
      return;
    }

    exportBusy.current = true;
    setExporting(true);
    setExportError("");

    try {
      const result = record(await request(
        "/report-exports/pull-request",
        {
          method: "POST",
          body: JSON.stringify(report),
        }
      ));

      if (
        typeof result.markdown !== "string" ||
        !result.markdown.startsWith(
          "# TraceMind — Pull Request Review"
        ) ||
        new TextEncoder().encode(result.markdown).length >
          512 * 1024
      ) {
        throw new Error("Invalid report export response.");
      }

      const filename =
        `${target.owner}-${target.repository}` +
        `-pr-${target.number}-review.md`;

      const blob = new Blob(
        [result.markdown],
        { type: "text/markdown;charset=utf-8" }
      );

      const objectUrl = URL.createObjectURL(blob);
      const link = document.createElement("a");

      try {
        link.href = objectUrl;
        link.download = filename;
        document.body.appendChild(link);
        link.click();
      } finally {
        link.remove();
        window.setTimeout(
          () => URL.revokeObjectURL(objectUrl),
          1000
        );
      }
    } catch (failure) {
      setExportError(
        failure instanceof Error
          ? failure.message
          : "Report export failed."
      );
    } finally {
      exportBusy.current = false;
      setExporting(false);
    }
  }

  const pr = record(report?.pullRequest);
  const coverage = record(report?.coverage);
  const risk = record(report?.changeRisk);
  const tests = record(report?.testImpact);
  const review = record(report?.review);
  const ci = record(report?.ciChecks);
  const readiness = record(report?.mergeReadiness);

  const checkRuns = record(ci.checkRuns);
  const reviewAi = record(review.aiAnalysis);
  const patch = record(coverage.patchCoverage);

  return (
    <section
      className="pri-section"
      id="pull-request-intelligence"
      aria-labelledby="pri-heading"
    >
      <header className="pri-header">
        <div>
          <span className="pri-eyebrow">
            DEVELOPER INTELLIGENCE
          </span>
          <h2 id="pri-heading">
            Pull Request Intelligence
          </h2>
          <p>
            Understand change risk, dependency impact,
            test requirements and CI evidence before merging.
          </p>
        </div>

        <span className="pri-label">
          Evidence-based analysis
        </span>
      </header>

      <form className="pri-form" onSubmit={analyze}>
        <label className="pri-url">
          GitHub pull request URL
          <input
            type="url"
            required
            value={url}
            disabled={loading}
            placeholder="https://github.com/owner/repo/pull/123"
            onChange={(event) => setUrl(event.target.value)}
          />
        </label>

        <button
          className="pri-button"
          type="submit"
          disabled={loading || exporting}
        >
          {loading ? "Analyzing..." : "Analyze pull request"}
        </button>

        <label className="pri-checkbox">
          <input
            type="checkbox"
            checked={includeAi}
            disabled={loading}
            onChange={(event) =>
              setIncludeAi(event.target.checked)
            }
          />
          Enable AI reviewer intelligence
        </label>
      </form>

      {error && (
        <div className="pri-error" role="alert">
          <strong>Analysis unavailable</strong>
          <p>{error}</p>
        </div>
      )}

      {loading && (
        <div className="pri-loading" role="status">
          <div className="pri-spinner" />
          <strong>Analyzing pull request evidence</strong>
          <p>
            Collecting GitHub metadata, changes, dependencies,
            test recommendations and CI results.
          </p>
          <small>
            Large repositories and AI analysis may take
            several minutes.
          </small>
        </div>
      )}

      {!report && !loading && !error && (
        <div className="pri-empty">
          <strong>Analyze your first pull request</strong>
          <p>
            Enter a public GitHub pull request URL
            to generate an intelligence report.
          </p>
        </div>
      )}

      {report && target && (
        <div className="pri-results">
          <article className="pri-card">
            <div className="pri-report-heading">
              <a
                href={`https://github.com/${target.owner}/${target.repository}/pull/${target.number}`}
                target="_blank"
                rel="noopener noreferrer"
              >
                {target.owner}/{target.repository}
                {" #"}{target.number}
              </a>

              <span className="pri-label">
                {display(pr.state)}
              </span>
            </div>

            <h3>{display(pr.title)}</h3>

            <button
              type="button"
              className="pri-secondary-button"
              disabled={exporting || loading}
              onClick={downloadReport}
            >
              {exporting
                ? "Preparing report..."
                : "Download Review Report (.md)"}
            </button>

            {exportError && (
              <div className="pri-error" role="alert">
                <strong>Report export unavailable</strong>
                <p>{exportError}</p>
              </div>
            )}

            <div className="pri-revisions">
              <span>
                Base: <code>{display(pr.baseSha).slice(0, 12)}</code>
              </span>
              <span>
                Head: <code>{display(pr.headSha).slice(0, 12)}</code>
              </span>
            </div>
          </article>

          <div className="pri-metrics">
            <Metric
              label="Change risk"
              value={`${display(risk.riskScore)} / 100`}
              detail={risk.riskLevel}
            />
            <Metric
              label="Changed files"
              value={coverage.retrievedChangedFileCount}
              detail={
                coverage.fileCoverageComplete === true
                  ? "Complete file coverage"
                  : "Incomplete file coverage"
              }
            />
            <Metric
              label="CI checks"
              value={
                  readiness.ciHeadVerified === true
                    ? ci.status
                    : "UNVERIFIED"
                }
              detail={`${display(checkRuns.passedCount)} check runs passed`}
            />
            <Metric
              label="Recommended tests"
              value={tests.recommendedTestCount}
              detail={tests.status}
            />
            <Metric
              label="AI reviewer"
              value={reviewAi.status}
              detail={review.analysisMode}
            />
            <Metric
              label="Patch coverage"
              value={patch.status}
              detail={`${display(patch.availableFileCount)} available patches`}
            />
          </div>

          <ImpactPanel value={risk.dependencyImpact} />

          <ReadinessPanel value={readiness} />

          <CiPanel
            value={ci}
            headVerified={readiness.ciHeadVerified === true}
          />

          <TestImpactPanel value={tests} />

          <ReviewPanel value={review} />

          <article className="pri-card">
            <h3>Change risk findings</h3>
            <EvidenceList
              title="Detected findings"
              value={risk.findings}
              empty="No findings identified within available analysis coverage."
            />
          </article>

          <Limitations value={report.limitations} />
        </div>
      )}
    </section>
  );
}

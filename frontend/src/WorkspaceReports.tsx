import { useCallback, useEffect, useRef, useState } from "react";
import {
  workspaceApi,
  type Workspace,
  type WorkspaceProject,
  type WorkspaceReport,
  type ReportSummary,
  type Page,
} from "./workspaceApi";

function message(error: unknown): string {
  return error instanceof Error
    ? error.message
    : "Report operation failed.";
}

function shortSha(value: string | null): string {
  return value ? value.slice(0, 8) : "Unavailable";
}

export default function WorkspaceReports({
  workspace,
}: {
  workspace: Workspace;
}) {
  const { id, role } = workspace;
  const canGenerate = role !== "VIEWER";

  const [projects, setProjects] =
    useState<Page<WorkspaceProject> | null>(null);

  const [reports, setReports] =
    useState<Page<ReportSummary> | null>(null);

  const [projectId, setProjectId] = useState("");
  const [pullRequest, setPullRequest] = useState("");
  const [includeAi, setIncludeAi] = useState(true);

  const [opened, setOpened] =
    useState<WorkspaceReport | null>(null);

  const [previous, setPrevious] =
    useState<ReportSummary | null>(null);

  const [current, setCurrent] =
    useState<ReportSummary | null>(null);

  const [comparison, setComparison] =
    useState<Record<string, unknown> | null>(null);

  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const lock = useRef(false);
  const request = useRef<AbortController | null>(null);

  const loadProjects = useCallback(async (
    page: number,
    signal: AbortSignal,
  ) => {
    const result = await workspaceApi.projects(
      id, page, 20, signal,
    );

    if (signal.aborted) return;

    if (!result || !Array.isArray(result.content)) {
      throw new Error("Invalid shared repository response.");
    }

    setProjects(result);

    setProjectId((value) =>
      result.content.some((project) => project.id === value)
        ? value
        : result.content[0]?.id ?? "",
    );
  }, [id]);

  const loadReports = useCallback(async (
    page: number,
    signal: AbortSignal,
  ) => {
    const result = await workspaceApi.reports(
      id, page, 20, signal,
    );

    if (signal.aborted) return;

    if (!result || !Array.isArray(result.content)) {
      throw new Error("Invalid report history response.");
    }

    setReports(result);
  }, [id]);

  useEffect(() => {
    const controller = new AbortController();
    request.current = controller;

    void Promise.resolve()
      .then(async () => {
        if (controller.signal.aborted) return;

        await Promise.all([
          loadProjects(0, controller.signal),
          loadReports(0, controller.signal),
        ]);
      })
      .catch((failure: unknown) => {
        if (!controller.signal.aborted) {
          setError(message(failure));
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoading(false);
        }
      });

    return () => request.current?.abort();
  }, [loadProjects, loadReports]);

  async function execute(
    label: string,
    action: (signal: AbortSignal) => Promise<void>,
  ) {
    if (lock.current) return;

    lock.current = true;
    request.current?.abort();

    const controller = new AbortController();
    request.current = controller;

    setBusy(label);
    setError("");
    setNotice("");

    try {
      await action(controller.signal);
    } catch (failure) {
      if (!controller.signal.aborted) {
        setError(message(failure));
      }
    } finally {
      lock.current = false;

      if (!controller.signal.aborted) {
        setBusy("");
        setLoading(false);
      }
    }
  }

  const disabled = loading || Boolean(busy);
  const prNumber = Number(pullRequest);

  const validPr =
    /^[1-9][0-9]*$/.test(pullRequest) &&
    Number.isSafeInteger(prNumber) &&
    prNumber <= 2147483647;

  const canCompare = Boolean(
    previous &&
    current &&
    previous.id !== current.id &&
    previous.repository === current.repository &&
    previous.analysisType === current.analysisType,
  );

  return (
    <article className="team-card">
      <div className="team-heading">
        <div>
          <h3>Shared PR intelligence</h3>
          <p>
            Generate and review persistent analysis reports
            for {workspace.name}.
          </p>
        </div>

        <button
          type="button"
          className="team-button"
          disabled={disabled}
          onClick={() => void execute(
            "Refreshing reports...",
            async (signal) => {
              await Promise.all([
                loadProjects(0, signal),
                loadReports(0, signal),
              ]);
            },
          )}
        >
          Refresh reports
        </button>
      </div>

      {error && (
        <div className="team-error" role="alert">{error}</div>
      )}

      {notice && (
        <div className="team-notice" role="status">{notice}</div>
      )}

      {(loading || busy) && (
        <p role="status">{busy || "Loading reports..."}</p>
      )}

      {canGenerate ? (
        <form
          className="team-form"
          onSubmit={(event) => {
            event.preventDefault();

            if (!projectId || !validPr) return;

            void execute(
              "Analyzing pull request. This may take several minutes...",
              async (signal) => {
                const result = await workspaceApi.generateReport(
                  id,
                  projectId,
                  prNumber,
                  includeAi,
                  signal,
                );

                if (signal.aborted) return;

                if (result.status !== "SAVED" || !result.reportId) {
                  throw new Error("Unexpected report generation response.");
                }

                setNotice("Shared analysis report saved.");
                setPullRequest("");

                const report = await workspaceApi.report(
                  id, result.reportId, signal,
                );

                if (!signal.aborted) setOpened(report);

                await loadReports(0, signal);
              },
            );
          }}
        >
          <label htmlFor="team-report-project">
            Shared repository
          </label>

          <select
            id="team-report-project"
            value={projectId}
            disabled={disabled}
            onChange={(event) => setProjectId(event.target.value)}
            required
          >
            <option value="">Select repository</option>

            {projects?.content.map((project) => (
              <option key={project.id} value={project.id}>
                {project.name} — {project.repositoryUrl}
              </option>
            ))}
          </select>

          {projects && projects.totalPages > 1 && (
            <div className="team-actions">
              <button
                type="button"
                className="team-button"
                disabled={disabled || projects.page === 0}
                onClick={() => void execute(
                  "Loading repositories...",
                  (signal) => loadProjects(projects.page - 1, signal),
                )}
              >
                Previous repositories
              </button>

              <span className="team-role">
                {projects.page + 1} / {projects.totalPages}
              </span>

              <button
                type="button"
                className="team-button"
                disabled={
                  disabled ||
                  projects.page + 1 >= projects.totalPages ||
                  projects.page >= 1000
                }
                onClick={() => void execute(
                  "Loading repositories...",
                  (signal) => loadProjects(projects.page + 1, signal),
                )}
              >
                Next repositories
              </button>
            </div>
          )}

          <label htmlFor="team-report-pr">Pull request number</label>

          <input
            id="team-report-pr"
            inputMode="numeric"
            value={pullRequest}
            onChange={(event) => setPullRequest(event.target.value)}
            placeholder="42"
            maxLength={10}
            disabled={disabled}
            required
          />

          <label className="team-checkbox">
            <input
              type="checkbox"
              checked={includeAi}
              disabled={disabled}
              onChange={(event) => setIncludeAi(event.target.checked)}
            />
            Include AI-powered review
          </label>

          <button
            type="submit"
            className="team-button team-primary"
            disabled={disabled || !projectId || !validPr}
          >
            Generate shared report
          </button>
        </form>
      ) : (
        <p className="team-empty">
          Viewer access: browse and compare saved reports.
        </p>
      )}

      <h3 className="team-subheading">Report history</h3>

      <p>{reports?.totalElements ?? 0} saved reports</p>

      {!loading && reports?.content.length === 0 && (
        <p className="team-empty">No shared reports yet.</p>
      )}

      <div className="team-list">
        {reports?.content.map((report) => (
          <div className="team-invitation" key={report.id}>
            <div>
              <strong>{report.repository}</strong>
              <p>
                PR #{report.pullRequestNumber ?? "—"}
                {" · "}{report.analysisType}
              </p>
              <small>
                {shortSha(report.baseSha)} → {shortSha(report.headSha)}
              </small>
              <p>{new Date(report.createdAt).toLocaleString()}</p>
            </div>

            <div className="team-actions">
              <button
                type="button"
                className="team-button"
                disabled={disabled}
                onClick={() => void execute(
                  "Opening report...",
                  async (signal) => {
                    const result = await workspaceApi.report(
                      id, report.id, signal,
                    );

                    if (!signal.aborted) setOpened(result);
                  },
                )}
              >
                Open report
              </button>

              <button
                type="button"
                className="team-button"
                disabled={disabled}
                aria-pressed={previous?.id === report.id}
                onClick={() => {
                  setPrevious(report);
                  setComparison(null);
                }}
              >
                Set baseline
              </button>

              <button
                type="button"
                className="team-button"
                disabled={disabled}
                aria-pressed={current?.id === report.id}
                onClick={() => {
                  setCurrent(report);
                  setComparison(null);
                }}
              >
                Set current
              </button>
            </div>
          </div>
        ))}
      </div>

      {reports && reports.totalPages > 1 && (
        <div className="team-actions team-subheading">
          <button
            type="button"
            className="team-button"
            disabled={disabled || reports.page === 0}
            onClick={() => void execute(
              "Loading reports...",
              (signal) => loadReports(reports.page - 1, signal),
            )}
          >
            Previous
          </button>

          <span className="team-role">
            Page {reports.page + 1} of {reports.totalPages}
          </span>

          <button
            type="button"
            className="team-button"
            disabled={
              disabled ||
              reports.page + 1 >= reports.totalPages ||
              reports.page >= 1000
            }
            onClick={() => void execute(
              "Loading reports...",
              (signal) => loadReports(reports.page + 1, signal),
            )}
          >
            Next
          </button>
        </div>
      )}

      <h3 className="team-subheading">Compare saved reports</h3>

      <div className="team-grid">
        <div className="team-empty">
          <strong>Baseline report</strong>
          <p>
            {previous
              ? `${previous.repository} · PR #${previous.pullRequestNumber ?? "—"}`
              : "Select a baseline report."}
          </p>
          {previous && (
            <small>{shortSha(previous.headSha)}</small>
          )}
        </div>

        <div className="team-empty">
          <strong>Current report</strong>
          <p>
            {current
              ? `${current.repository} · PR #${current.pullRequestNumber ?? "—"}`
              : "Select a current report."}
          </p>
          {current && (
            <small>{shortSha(current.headSha)}</small>
          )}
        </div>
      </div>

      <p>
        Select two different reports from the same repository
        and analysis type.
      </p>

      <div className="team-actions">
        <button
          type="button"
          className="team-button team-primary"
          disabled={disabled || !canCompare}
          onClick={() => {
            if (!previous || !current || !canCompare) return;

            void execute(
              "Comparing reports...",
              async (signal) => {
                const result = await workspaceApi.compareReports(
                  id, previous.id, current.id, signal,
                );

                if (!signal.aborted) setComparison(result);
              },
            );
          }}
        >
          Compare reports
        </button>

        <button
          type="button"
          className="team-button"
          disabled={disabled}
          onClick={() => {
            setPrevious(null);
            setCurrent(null);
            setComparison(null);
          }}
        >
          Clear selection
        </button>
      </div>

      {opened && (
        <section className="team-report-result">
          <div className="team-heading">
            <div>
              <h3>Saved report</h3>
              <p>
                {opened.repository} · PR #{opened.pullRequestNumber}
              </p>
            </div>

            <button
              type="button"
              className="team-button"
              disabled={disabled}
              onClick={() => setOpened(null)}
            >
              Close report
            </button>
          </div>

          <p>
            Advisory analysis — independently verify findings
            before merging.
          </p>

          <details open>
            <summary>Report details</summary>
            <pre>{JSON.stringify(opened.report, null, 2)}</pre>
          </details>
        </section>
      )}

      {comparison && (
        <section className="team-report-result">
          <div className="team-heading">
            <h3>Report comparison</h3>

            <button
              type="button"
              className="team-button"
              disabled={disabled}
              onClick={() => setComparison(null)}
            >
              Close comparison
            </button>
          </div>

          <p>
            Advisory comparison of saved analysis snapshots.
          </p>

          <details open>
            <summary>Comparison details</summary>
            <pre>{JSON.stringify(comparison, null, 2)}</pre>
          </details>
        </section>
      )}
    </article>
  );
}

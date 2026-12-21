import { useState } from "react";
import type { FormEvent } from "react";
import "./RepositoryIntelligence.css";

type Data = Record<string, unknown>;

type Props = {
  repositoryUrl: string;
  request: (path: string) => Promise<unknown>;
};

function record(value: unknown): Data {
  return value !== null &&
    typeof value === "object" &&
    !Array.isArray(value)
    ? (value as Data)
    : {};
}

function strings(value: unknown): string[] {
  return Array.isArray(value)
    ? value.filter((item): item is string => typeof item === "string")
    : [];
}

function records(value: unknown): Data[] {
  return Array.isArray(value)
    ? value.map(record).filter((item) => Object.keys(item).length > 0)
    : [];
}

function display(value: unknown): string {
  return typeof value === "string" || typeof value === "number"
    ? String(value)
    : "Unavailable";
}

function repositoryParts(value: string): string[] {
  const url = new URL(value.trim());

  if (
    url.protocol !== "https:" ||
    url.hostname !== "github.com" ||
    url.port ||
    url.username ||
    url.password ||
    url.search ||
    url.hash
  ) {
    throw new Error("Enter a valid HTTPS GitHub repository URL.");
  }

  const parts = url.pathname
    .replace(/\/$/, "")
    .replace(/\.git$/, "")
    .split("/")
    .slice(1);

  if (
    parts.length !== 2 ||
    parts.some(
      (part) =>
        !/^[A-Za-z0-9_.-]{1,100}$/.test(part) ||
        part === "." ||
        part === ".."
    )
  ) {
    throw new Error("Enter a GitHub repository URL containing an owner and repository.");
  }

  return parts;
}

function Metric({
  label,
  value,
}: {
  label: string;
  value: unknown;
}) {
  return (
    <div className="ri-metric">
      <span>{label}</span>
      <strong>{display(value)}</strong>
    </div>
  );
}

function Tags({ values }: { values: string[] }) {
  return values.length ? (
    <div className="ri-tags">
      {values.map((value, index) => (
        <span key={`${value}-${index}`}>{value}</span>
      ))}
    </div>
  ) : (
    <p className="ri-muted">No indicators available.</p>
  );
}

function Recommendations({ items }: { items: Data[] }) {
  if (!items.length) {
    return (
      <p className="ri-muted">
        No recommendations returned within the available coverage.
      </p>
    );
  }

  return (
    <div className="ri-recommendations">
      {items.map((item, index) => (
        <article
          className="ri-recommendation"
          key={`${display(item.evidenceId)}-${index}`}
        >
          <div className="ri-recommendation-heading">
            <strong>
              {typeof item.priority === "number"
                ? `${item.priority}. `
                : ""}
              {display(item.rule)}
            </strong>
            <span
              className={`ri-severity ri-${display(item.severity).toLowerCase()}`}
            >
              {display(item.severity)}
            </span>
          </div>

          <code>
            {display(item.file)}
            {typeof item.line === "number" ? `:${item.line}` : ""}
          </code>

          <p>{display(item.action ?? item.recommendation)}</p>

          <small>Evidence: {display(item.evidenceId)}</small>
        </article>
      ))}
    </div>
  );
}

function Observations({ items }: { items: Data[] }) {
  if (!items.length) {
    return <p className="ri-muted">No observations selected.</p>;
  }

  return (
    <div className="ri-recommendations">
      {items.map((item, index) => (
        <article
          className="ri-recommendation"
          key={`${display(item.evidenceId)}-${index}`}
        >
          <div className="ri-recommendation-heading">
            <strong>{display(item.title)}</strong>
            <span className="ri-label">{display(item.category)}</span>
          </div>
          <p>{display(item.description)}</p>
          <Tags values={strings(item.evidence)} />
          <small>Evidence: {display(item.evidenceId)}</small>
        </article>
      ))}
    </div>
  );
}

export default function RepositoryIntelligence({
  repositoryUrl,
  request,
}: Props) {
  const [customUrl, setCustomUrl] = useState<string | null>(null);
  const [ref, setRef] = useState("");
  const [includeAi, setIncludeAi] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [report, setReport] = useState<Data | null>(null);

  const url = customUrl ?? repositoryUrl;

  async function analyze(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();

    if (loading) return;

    setError("");
    setReport(null);
    setLoading(true);

    try {
      const [owner, repo] = repositoryParts(url);
      const params = new URLSearchParams({
        includeAi: String(includeAi),
      });

      if (ref.trim()) params.set("ref", ref.trim());

      const result = record(
        await request(
          `/repository-intelligence/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}?${params}`
        )
      );

      if (
        typeof result.repository !== "string" ||
        typeof result.analyzedRef !== "string" ||
        !["DETERMINISTIC", "AI_ASSISTED"].includes(
          String(result.analysisMode)
        ) ||
        !Array.isArray(result.recommendations) ||
        !Array.isArray(result.limitations) ||
        !Object.keys(record(result.coverage)).length
      ) {
        throw new Error("The API returned an invalid intelligence report.");
      }

      setReport(result);
    } catch (failure) {
      setError(
        failure instanceof Error
          ? failure.message
          : "Repository intelligence analysis failed."
      );
    } finally {
      setLoading(false);
    }
  }

  const architecture = record(report?.architecture);
  const technology = record(report?.technologyStack);
  const health = record(report?.repositoryHealth);
  const ai = record(report?.aiInsights);
  const coverage = record(report?.coverage);
  const languages = record(technology.repositoryLanguages);

  return (
    <section
      className="ri-section"
      id="repository-intelligence"
      aria-labelledby="ri-title"
    >
      <header className="ri-header">
        <div>
          <span className="ri-eyebrow">DEVELOPER INTELLIGENCE</span>
          <h2 id="ri-title">Repository intelligence</h2>
          <p>
            Understand architecture, technologies, maintainability
            and evidence-backed improvement opportunities.
          </p>
        </div>
        <span className="ri-label">Intelligence</span>
      </header>

      <form className="ri-form" onSubmit={analyze}>
        <label>
          GitHub repository
          <input
            type="url"
            value={url}
            onChange={(event) => setCustomUrl(event.target.value)}
            placeholder="https://github.com/owner/repository"
            required
            disabled={loading}
          />
        </label>

        <label>
          Branch, tag or commit
          <input
            value={ref}
            onChange={(event) => setRef(event.target.value)}
            placeholder="Default branch"
            disabled={loading}
          />
        </label>

        <label className="ri-checkbox">
          <input
            type="checkbox"
            checked={includeAi}
            onChange={(event) => setIncludeAi(event.target.checked)}
            disabled={loading}
          />
          Enable AI-assisted intelligence
        </label>

        <button
          className="primary-button"
          type="submit"
          disabled={loading}
        >
          {loading
            ? "Analyzing repository..."
            : "Generate intelligence report"}
        </button>
      </form>

      <p className="ri-muted">
        Public GitHub repositories only. AI is optional and may
        increase analysis time.
      </p>

      {error && (
        <div className="notice-error" role="alert">{error}</div>
      )}

      {loading && (
        <div className="ri-loading" role="status">
          Collecting repository evidence and preparing the report.
          Larger repositories may take longer.
        </div>
      )}

      {!report && !loading && !error && (
        <div className="ri-empty">
          <strong>Your codebase, explained.</strong>
          <p>Generate a report to explore repository intelligence.</p>
        </div>
      )}

      {report && (
        <div className="ri-results" aria-live="polite">
          <div className="ri-report-meta">
            <strong>{display(report.repository)}</strong>
            <span>Ref: {display(report.analyzedRef)}</span>
            <span>{display(report.analysisMode)}</span>
          </div>

          <div className="ri-grid">
            <article className="ri-card">
              <h3>Architecture</h3>
              <div className="ri-metrics">
                <Metric label="Files" value={architecture.fileCount} />
                <Metric label="Directories" value={architecture.directoryCount} />
              </div>
              <h4>Top-level folders</h4>
              <Tags values={strings(architecture.topLevelFolders)} />
              <h4>Detected areas</h4>
              <Tags values={strings(architecture.detectedAreas)} />
              <h4>Important files</h4>
              <Tags values={strings(architecture.importantFiles)} />
              <p className="ri-muted">{display(architecture.interpretation)}</p>
            </article>

            <article className="ri-card">
              <h3>Technology stack</h3>
              <Metric label="Primary language" value={technology.primaryLanguage} />
              <h4>Detected technology indicators</h4>
              <Tags values={strings(technology.detectedTechnologies)} />
              <h4>Repository language statistics</h4>
              {Object.entries(languages).map(([language, bytes]) => (
                <div className="ri-language" key={language}>
                  <span>{language}</span>
                  <span>
                    {typeof bytes === "number"
                      ? `${(bytes / 1024).toFixed(1)} KB`
                      : "Unavailable"}
                  </span>
                </div>
              ))}
              <p className="ri-muted">{display(technology.interpretation)}</p>
            </article>

            <article className="ri-card">
              <h3>Repository health</h3>
              <div className="ri-metrics">
                <Metric label="Finding-based risk" value={health.riskScore} />
                <Metric label="Risk level" value={health.riskLevel} />
                <Metric label="Static findings" value={health.findingCount} />
                <Metric label="Dependencies" value={health.dependencyCount} />
                <Metric label="Unresolved imports" value={health.unresolvedImportCount} />
                <Metric label="Source files scanned" value={health.codeAnalyzedFileCount} />
              </div>
              <p className="ri-muted">{display(health.interpretation)}</p>
            </article>

            <article className="ri-card">
              <h3>Technical debt</h3>
              <Metric
                label="Maintainability advisories"
                value={records(report.technicalDebt).length}
              />
              <Recommendations items={records(report.technicalDebt)} />
            </article>
          </div>

          <article className="ri-card">
            <h3>Repository observations</h3>
            <Observations items={records(report.observations)} />
          </article>

          <article className="ri-card">
            <div className="ri-recommendation-heading">
              <h3>AI-assisted intelligence</h3>
              <span className="ri-label">{display(ai.status)}</span>
            </div>

            <p className="ri-muted">{display(ai.interpretation)}</p>

            <div className="ri-metrics">
              <Metric label="Evidence submitted" value={ai.submittedEvidenceCount} />
              <Metric label="Accepted selections" value={ai.acceptedCount} />
              <Metric label="Rejected selections" value={ai.rejectedCount} />
            </div>

            <h4>Highlighted observations</h4>
            <Observations
              items={records(ai.highlightedObservations)}
            />

            <h4>Prioritized improvement roadmap</h4>
            <Recommendations
              items={records(ai.prioritizedRecommendations)}
            />
          </article>

          <article className="ri-card">
            <h3>Improvement recommendations</h3>
            <Recommendations items={records(report.recommendations)} />
          </article>

          <article className="ri-card">
            <h3>Analysis coverage and limitations</h3>

            <div className="ri-coverage">
              {Object.entries(coverage).map(([name, status]) => (
                <div key={name}>
                  <span>{name.replace(/([a-z])([A-Z])/g, "$1 $2")}</span>
                  <strong className={`ri-${String(status).toLowerCase()}`}>
                    {display(status)}
                  </strong>
                </div>
              ))}
            </div>

            <div className="ri-metrics">
              <Metric label="Blob requests" value={report.blobRequestCount} />
              <Metric
                label="Retrieval interruption"
                value={report.blobRetrievalStopReason ?? "Unknown"}
              />
              <Metric label="Code files skipped" value={health.codeSkippedFileCount} />
              <Metric label="Dependency files skipped" value={health.dependencySkippedFileCount} />
            </div>

            <p className="ri-muted">
              Tree revision: <code>{display(report.treeSha)}</code>
            </p>

            <ul className="ri-limitations">
              {strings(report.limitations).map((item, index) => (
                <li key={index}>{item}</li>
              ))}
            </ul>
          </article>
        </div>
      )}
    </section>
  );
}

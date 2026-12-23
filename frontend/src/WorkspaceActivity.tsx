import { useCallback, useEffect, useRef, useState } from "react";
import {
  workspaceApi,
  type Workspace,
  type WorkspaceActivity as Activity,
  type Page,
} from "./workspaceApi";
import "./WorkspaceActivity.css";

const labels: Record<string, string> = {
  WORKSPACE_CREATED: "Workspace created",
  WORKSPACE_RENAMED: "Workspace renamed",
  INVITATION_ACCEPTED: "New member joined",
  MEMBER_ROLE_CHANGED: "Member role updated",
  MEMBER_REMOVED: "Member removed",
  REPOSITORY_ADDED: "Repository added",
  REPOSITORY_REMOVED: "Repository removed",
  REPORT_GENERATED: "Shared analysis report generated",
};

export default function WorkspaceActivity({
  workspace,
}: {
  workspace: Workspace;
}) {
  const [data, setData] = useState<Page<Activity> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  const request = useRef<AbortController | null>(null);

  const load = useCallback(async (page = 0) => {
    request.current?.abort();

    const controller = new AbortController();
    request.current = controller;

    setLoading(true);
    setError("");

    try {
      const result = await workspaceApi.activity(
        workspace.id,
        page,
        20,
        controller.signal,
      );

      if (
        !Array.isArray(result.content) ||
        result.content.some((item) => item.workspaceId !== workspace.id)
      ) {
        throw new Error("Invalid workspace activity response.");
      }

      if (!controller.signal.aborted) {
        setData(result);
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        setData(null);
        setError(
          failure instanceof Error
            ? failure.message
            : "Unable to load workspace activity.",
        );
      }
    } finally {
      if (!controller.signal.aborted) {
        setLoading(false);
      }
    }
  }, [workspace.id]);

  useEffect(() => {
    let disposed = false;

    void Promise.resolve().then(() => {
      if (!disposed) return load(0);
    });

    return () => {
      disposed = true;
      request.current?.abort();
    };
  }, [load]);

  return (
    <article
      className="team-card tm-activity"
      aria-labelledby="tm-activity-heading"
    >
      <div className="team-heading">
        <div>
          <div className="team-eyebrow">WORKSPACE HISTORY</div>
          <h3 id="tm-activity-heading">Activity timeline</h3>
          <p>Recent collaboration and analysis events.</p>
        </div>

        <button
          type="button"
          className="team-button"
          disabled={loading}
          onClick={() => void load(0)}
        >
          Refresh
        </button>
      </div>

      {error && (
        <p className="team-error" role="alert">{error}</p>
      )}

      {loading && (
        <p role="status">Loading workspace activity...</p>
      )}

      {!loading && !error && data?.content.length === 0 && (
        <p className="team-empty">No workspace activity yet.</p>
      )}

      <ol className="tm-activity-list" aria-busy={loading}>
        {data?.content.map((item) => (
          <li className="tm-activity-item" key={item.id}>
            <span className="tm-activity-dot" aria-hidden="true" />

            <div className="tm-activity-content">
              <strong>
                {labels[item.eventType] ?? "Workspace updated"}
              </strong>

              <time dateTime={item.createdAt}>
                {new Date(item.createdAt).toLocaleString()}
              </time>

              <details>
                <summary>Event details</summary>
                <small>Actor ID: {item.actorId}</small>
                {item.resourceId && (
                  <small>Resource ID: {item.resourceId}</small>
                )}
              </details>
            </div>
          </li>
        ))}
      </ol>

      {data && data.totalPages > 1 && (
        <div className="tm-activity-pagination">
          <button
            type="button"
            className="team-button"
            disabled={loading || data.page === 0}
            onClick={() => void load(data.page - 1)}
          >
            Previous
          </button>

          <small>
            Page {data.page + 1} of {data.totalPages}
          </small>

          <button
            type="button"
            className="team-button"
            disabled={
              loading ||
              data.page + 1 >= data.totalPages ||
              data.page >= 1000
            }
            onClick={() => void load(data.page + 1)}
          >
            Next
          </button>
        </div>
      )}
    </article>
  );
}

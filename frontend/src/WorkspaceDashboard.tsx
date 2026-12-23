import { useCallback, useEffect, useRef, useState } from "react";
import {
  workspaceApi,
  type Workspace,
  type WorkspaceInvitation,
} from "./workspaceApi";
import WorkspaceMembers from "./WorkspaceMembers";
import WorkspaceRepositories from "./WorkspaceRepositories";
import WorkspaceReports from "./WorkspaceReports";
import WorkspaceActivity from "./WorkspaceActivity";
import "./WorkspaceDashboard.css";

type WorkspaceData = {
  workspaces: Workspace[];
  invitations: WorkspaceInvitation[];
};

function errorMessage(error: unknown): string {
  return error instanceof Error
    ? error.message
    : "Workspace operation failed.";
}

export default function WorkspaceDashboard() {
  const [data, setData] = useState<WorkspaceData>({
    workspaces: [],
    invitations: [],
  });

  const [selectedId, setSelectedId] = useState("");
  const [name, setName] = useState("");
  const [rename, setRename] = useState("");
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const activeRequest = useRef<AbortController | null>(null);
  const operationLock = useRef(false);

  const selected = data.workspaces.find(
    (workspace) => workspace.id === selectedId,
  );

  const load = useCallback(async (signal: AbortSignal) => {
    const [workspaces, invitations] = await Promise.all([
      workspaceApi.list(signal),
      workspaceApi.inbox(signal),
    ]);

    if (signal.aborted) return;

    if (!Array.isArray(workspaces) || !Array.isArray(invitations)) {
      throw new Error("Invalid workspace response.");
    }

    setData({ workspaces, invitations });

    setSelectedId((previous) =>
      workspaces.some((workspace) => workspace.id === previous)
        ? previous
        : workspaces[0]?.id ?? "",
    );
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    activeRequest.current = controller;

    void Promise.resolve()
      .then(() => {
        if (!controller.signal.aborted) {
          return load(controller.signal);
        }
      })
      .catch((failure: unknown) => {
        if (!controller.signal.aborted) {
          setError(errorMessage(failure));
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoading(false);
        }
      });

    return () => {
      activeRequest.current?.abort();
    };
  }, [load]);

  async function execute(
    action: (signal: AbortSignal) => Promise<unknown>,
    success: string,
  ) {
    if (operationLock.current) return;

    operationLock.current = true;
    activeRequest.current?.abort();

    const controller = new AbortController();
    activeRequest.current = controller;

    setBusy(true);
    setError("");
    setNotice("");

    try {
      await action(controller.signal);

      if (controller.signal.aborted) return;

      try {
        await load(controller.signal);
        if (!controller.signal.aborted) {
          setNotice(success);
        }
      } catch (failure) {
        if (!controller.signal.aborted) {
          setError(
            "Operation completed, but refreshing failed: " +
            errorMessage(failure),
          );
        }
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        setError(errorMessage(failure));
      }
    } finally {
      operationLock.current = false;

      if (!controller.signal.aborted) {
        setBusy(false);
        setLoading(false);
      }
    }
  }

  const disabled = busy || loading;

  return (
    <section
      id="team-workspaces"
      className="team-dashboard"
      aria-labelledby="team-workspace-heading"
    >
      <header className="team-heading">
        <div>
          <div className="team-eyebrow">COLLABORATION</div>
          <h2 id="team-workspace-heading">Team workspaces</h2>
          <p>
            Collaborate on shared repositories and analysis reports.
            Your personal repositories remain separate.
          </p>
        </div>

        <button
          type="button"
          className="team-button"
          disabled={disabled}
          onClick={() => void execute(
            async () => {},
            "Workspaces refreshed.",
          )}
        >
          Refresh
        </button>
      </header>

      {error && (
        <div className="team-error" role="alert">{error}</div>
      )}

      {notice && (
        <div className="team-notice" role="status">{notice}</div>
      )}

      {loading && <p role="status">Loading workspaces...</p>}

      <div className="team-grid">
        <article className="team-card">
          <h3>Create workspace</h3>
          <p>Organize repositories and collaborate with your team.</p>

          <form
            className="team-form"
            onSubmit={(event) => {
              event.preventDefault();

              const value = name.trim();
              if (!value) return;

              void execute(async (signal) => {
                const workspace = await workspaceApi.create(value, signal);

                if (!signal.aborted) {
                  setName("");
                  setSelectedId(workspace.id);
                }
              }, "Workspace created.");
            }}
          >
            <label htmlFor="team-create-name">Workspace name</label>
            <input
              id="team-create-name"
              value={name}
              onChange={(event) => setName(event.target.value)}
              maxLength={100}
              placeholder="Engineering team"
              disabled={disabled}
              required
            />

            <button
              className="team-button team-primary"
              type="submit"
              disabled={disabled || !name.trim()}
            >
              Create workspace
            </button>
          </form>
        </article>

        <article className="team-card">
          <h3>Your workspaces</h3>
          <p>{data.workspaces.length} team workspaces</p>

          {!loading && data.workspaces.length === 0 && (
            <p className="team-empty">
              Create a workspace or accept an invitation to get started.
            </p>
          )}

          <div className="team-list">
            {data.workspaces.map((workspace) => (
              <button
                key={workspace.id}
                type="button"
                className={
                  "team-workspace-item" +
                  (selectedId === workspace.id ? " is-selected" : "")
                }
                aria-pressed={selectedId === workspace.id}
                disabled={disabled}
                onClick={() => {
                  setSelectedId(workspace.id);
                  setRename("");
                  setError("");
                  setNotice("");
                }}
              >
                <strong>{workspace.name}</strong>
                <span className="team-role">{workspace.role}</span>
              </button>
            ))}
          </div>
        </article>
      </div>

      {selected && (
        <article className="team-card">
          <div className="team-heading">
            <div>
              <div className="team-eyebrow">SELECTED WORKSPACE</div>
              <h3>{selected.name}</h3>
              <p>Team workspace · {selected.role.toLowerCase()}</p>
            </div>

            <span className="team-role">{selected.role}</span>
          </div>

          {(selected.role === "OWNER" || selected.role === "ADMIN") && (
            <form
              className="team-form"
              onSubmit={(event) => {
                event.preventDefault();

                const value = rename.trim();
                if (!value) return;

                void execute(async (signal) => {
                  await workspaceApi.rename(selected.id, value, signal);
                  if (!signal.aborted) setRename("");
                }, "Workspace renamed.");
              }}
            >
              <label htmlFor="team-rename">Rename workspace</label>
              <input
                id="team-rename"
                value={rename}
                onChange={(event) => setRename(event.target.value)}
                placeholder={selected.name}
                maxLength={100}
                disabled={disabled}
                required
              />

              <button
                type="submit"
                className="team-button"
                disabled={disabled || !rename.trim()}
              >
                Save workspace name
              </button>
            </form>
          )}
        </article>
      )}

      {selected && (
        <WorkspaceMembers
          key={`members:${selected.id}:${selected.role}`}
          workspace={selected}
        />
      )}

      {selected && (
        <WorkspaceRepositories
          key={`repositories:${selected.id}:${selected.role}`}
          workspace={selected}
        />
      )}

      {selected && (
        <WorkspaceReports
          key={`reports:${selected.id}:${selected.role}`}
          workspace={selected}
        />
      )}

      {selected && (
        <WorkspaceActivity
          key={`activity:${selected.id}:${selected.role}`}
          workspace={selected}
        />
      )}

      <article className="team-card">
        <h3>Invitation inbox</h3>
        <p>Review invitations to join other team workspaces.</p>

        {!loading && data.invitations.length === 0 && (
          <p className="team-empty">No pending invitations.</p>
        )}

        <div className="team-list">
          {data.invitations.map((invitation) => (
            <div className="team-invitation" key={invitation.id}>
              <div>
                <strong>{invitation.workspaceName}</strong>
                <p>Invited as {invitation.role.toLowerCase()}</p>
                <small>
                  Expires {new Date(invitation.expiresAt).toLocaleString()}
                </small>
              </div>

              <div className="team-actions">
                <button
                  type="button"
                  className="team-button team-primary"
                  disabled={disabled}
                  onClick={() => void execute(
                    (signal) => workspaceApi.accept(invitation.id, signal),
                    "Invitation accepted.",
                  )}
                >
                  Accept
                </button>

                <button
                  type="button"
                  className="team-button"
                  disabled={disabled}
                  onClick={() => void execute(
                    (signal) => workspaceApi.decline(invitation.id, signal),
                    "Invitation declined.",
                  )}
                >
                  Decline
                </button>
              </div>
            </div>
          ))}
        </div>
      </article>
    </section>
  );
}

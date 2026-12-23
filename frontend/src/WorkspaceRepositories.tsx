import { useCallback, useEffect, useRef, useState } from "react";
import {
  workspaceApi,
  type Workspace,
  type WorkspaceProject,
  type Page,
} from "./workspaceApi";

function message(error: unknown): string {
  return error instanceof Error
    ? error.message
    : "Repository operation failed.";
}

export default function WorkspaceRepositories({
  workspace,
}: {
  workspace: Workspace;
}) {
  const { id, role } = workspace;
  const canWrite = role !== "VIEWER";
  const canRemove = role === "OWNER" || role === "ADMIN";

  const [data, setData] =
    useState<Page<WorkspaceProject> | null>(null);

  const [name, setName] = useState("");
  const [repositoryUrl, setRepositoryUrl] = useState("");
  const [description, setDescription] = useState("");

  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const lock = useRef(false);
  const request = useRef<AbortController | null>(null);

  const load = useCallback(async (
    page: number,
    signal: AbortSignal,
  ) => {
    const result = await workspaceApi.projects(
      id, page, 20, signal,
    );

    if (signal.aborted) return;

    if (
      !result ||
      !Array.isArray(result.content) ||
      !Number.isInteger(result.totalPages) ||
      !Number.isInteger(result.totalElements)
    ) {
      throw new Error("Invalid repository response.");
    }

    if (page > 0 && result.content.length === 0) {
      const previous = await workspaceApi.projects(
        id, Math.max(0, result.totalPages - 1), 20, signal,
      );

      if (!signal.aborted) setData(previous);
      return;
    }

    setData(result);
  }, [id]);

  useEffect(() => {
    const controller = new AbortController();
    request.current = controller;

    void Promise.resolve()
      .then(() => {
        if (!controller.signal.aborted) {
          return load(0, controller.signal);
        }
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
  }, [load]);

  async function execute(
    action: (signal: AbortSignal) => Promise<unknown>,
    page: number,
    success: string,
  ) {
    if (lock.current) return;

    lock.current = true;
    request.current?.abort();

    const controller = new AbortController();
    request.current = controller;

    setBusy(true);
    setError("");
    setNotice("");

    try {
      await action(controller.signal);

      if (controller.signal.aborted) return;

      if (success) setNotice(success);

      try {
        await load(page, controller.signal);
      } catch (failure) {
        if (!controller.signal.aborted) {
          setError("Repository refresh failed: " + message(failure));
        }
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        setError(message(failure));
      }
    } finally {
      lock.current = false;

      if (!controller.signal.aborted) {
        setBusy(false);
        setLoading(false);
      }
    }
  }

  const disabled = busy || loading;
  const page = data?.page ?? 0;

  return (
    <article className="team-card">
      <div className="team-heading">
        <div>
          <h3>Shared repositories</h3>
          <p>
            {data?.totalElements ?? 0} repositories · {workspace.name}
          </p>
        </div>

        <button
          type="button"
          className="team-button"
          disabled={disabled}
          onClick={() => void execute(
            async () => {}, page, "",
          )}
        >
          Refresh repositories
        </button>
      </div>

      {error && (
        <div className="team-error" role="alert">{error}</div>
      )}

      {notice && (
        <div className="team-notice" role="status">{notice}</div>
      )}

      {loading && <p role="status">Loading repositories...</p>}

      {canWrite ? (
        <form
          className="team-form"
          onSubmit={(event) => {
            event.preventDefault();

            const project = {
              name: name.trim(),
              description: description.trim(),
              repositoryUrl: repositoryUrl.trim(),
            };

            if (!project.name || !project.repositoryUrl) return;

            void execute(async (signal) => {
              await workspaceApi.addProject(id, project, signal);

              if (!signal.aborted) {
                setName("");
                setRepositoryUrl("");
                setDescription("");
              }
            }, 0, "Shared repository added.");
          }}
        >
          <label htmlFor="shared-project-name">
            Repository name
          </label>

          <input
            id="shared-project-name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            placeholder="TraceMind"
            maxLength={255}
            disabled={disabled}
            required
          />

          <label htmlFor="shared-project-url">
            Public GitHub repository URL
          </label>

          <input
            id="shared-project-url"
            type="url"
            value={repositoryUrl}
            onChange={(event) =>
              setRepositoryUrl(event.target.value)
            }
            placeholder="https://github.com/owner/repository"
            maxLength={2048}
            disabled={disabled}
            required
          />

          <label htmlFor="shared-project-description">
            Description (optional)
          </label>

          <input
            id="shared-project-description"
            value={description}
            onChange={(event) =>
              setDescription(event.target.value)
            }
            maxLength={2000}
            disabled={disabled}
            placeholder="Describe this repository"
          />

          <button
            type="submit"
            className="team-button team-primary"
            disabled={
              disabled ||
              !name.trim() ||
              !repositoryUrl.trim()
            }
          >
            Add shared repository
          </button>
        </form>
      ) : (
        <p className="team-empty">
          Viewer access: you can browse shared repositories.
        </p>
      )}

      <div className="team-list" style={{ marginTop: 20 }}>
        {!loading && data && data.content.length === 0 && (
          <p className="team-empty">
            No shared repositories in this workspace.
          </p>
        )}

        {data?.content.map((project) => (
          <div className="team-invitation" key={project.id}>
            <div>
              <strong>{project.name}</strong>
              <p>{project.repositoryUrl}</p>
              {project.description && (
                <p>{project.description}</p>
              )}
              <small>
                Added {new Date(
                  project.createdAt,
                ).toLocaleDateString()}
              </small>
            </div>

            <div className="team-actions">
              {/^https:\/\/github\.com\/[A-Za-z0-9-]+\/[A-Za-z0-9_.-]+$/
                .test(project.repositoryUrl) && (
                <a
                  className="team-button"
                  href={project.repositoryUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  GitHub ↗
                </a>
              )}

              {canRemove && (
                <button
                  type="button"
                  className="team-button"
                  disabled={disabled}
                  onClick={() => {
                    if (!window.confirm(
                      `Remove ${project.name} from this workspace? Saved reports will remain.`
                    )) return;

                    void execute(
                      (signal) => workspaceApi.removeProject(
                        id, project.id, signal,
                      ),
                      page,
                      "Shared repository removed.",
                    );
                  }}
                >
                  Remove
                </button>
              )}
            </div>
          </div>
        ))}
      </div>

      {data && data.totalPages > 1 && (
        <div className="team-actions" style={{ marginTop: 16 }}>
          <button
            type="button"
            className="team-button"
            disabled={disabled || page === 0}
            onClick={() => void execute(
              async () => {}, page - 1, "",
            )}
          >
            Previous
          </button>

          <span className="team-role">
            Page {page + 1} of {data.totalPages}
          </span>

          <button
            type="button"
            className="team-button"
            disabled={
              disabled ||
              page + 1 >= data.totalPages ||
              page >= 1000
            }
            onClick={() => void execute(
              async () => {}, page + 1, "",
            )}
          >
            Next
          </button>
        </div>
      )}
    </article>
  );
}

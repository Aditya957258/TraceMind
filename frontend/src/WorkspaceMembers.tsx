import { useCallback, useEffect, useRef, useState } from "react";
import {
  workspaceApi,
  type Workspace,
  type WorkspaceMember,
  type WorkspaceInvitation,
  type AssignableRole,
  type WorkspaceRole,
} from "./workspaceApi";

function message(error: unknown): string {
  return error instanceof Error
    ? error.message
    : "Team operation failed.";
}

function canManage(
  actor: WorkspaceRole,
  target: WorkspaceRole,
): boolean {
  return target !== "OWNER" && (
    actor === "OWNER" ||
    (actor === "ADMIN" &&
      (target === "MEMBER" || target === "VIEWER"))
  );
}

export default function WorkspaceMembers({
  workspace,
}: {
  workspace: Workspace;
}) {
  const { id, role } = workspace;
  const manager = role === "OWNER" || role === "ADMIN";

  const roles: AssignableRole[] = role === "OWNER"
    ? ["ADMIN", "MEMBER", "VIEWER"]
    : ["MEMBER", "VIEWER"];

  const [members, setMembers] = useState<WorkspaceMember[]>([]);
  const [invitations, setInvitations] =
    useState<WorkspaceInvitation[]>([]);
  const [email, setEmail] = useState("");
  const [inviteRole, setInviteRole] =
    useState<AssignableRole>("MEMBER");

  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const lock = useRef(false);
  const request = useRef<AbortController | null>(null);

  const load = useCallback(async (signal: AbortSignal) => {
    const [people, pending] = await Promise.all([
      workspaceApi.members(id, signal),
      manager
        ? workspaceApi.invitations(id, signal)
        : Promise.resolve([]),
    ]);

    if (signal.aborted) return;

    if (!Array.isArray(people) || !Array.isArray(pending)) {
      throw new Error("Invalid team response.");
    }

    setMembers(people);
    setInvitations(pending);
  }, [id, manager]);

  useEffect(() => {
    const controller = new AbortController();
    request.current = controller;

    void Promise.resolve()
      .then(() => {
        if (!controller.signal.aborted) {
          return load(controller.signal);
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

      setNotice(success);

      try {
        await load(controller.signal);
      } catch (failure) {
        if (!controller.signal.aborted) {
          setError("Refresh failed: " + message(failure));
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

  return (
    <article className="team-card">
      <div className="team-heading">
        <div>
          <h3>Team members</h3>
          <p>{members.length} members · {workspace.name}</p>
        </div>

        <button
          type="button"
          className="team-button"
          disabled={disabled}
          onClick={() => void execute(
            async () => {},
            "Team refreshed.",
          )}
        >
          Refresh team
        </button>
      </div>

      {error && (
        <div className="team-error" role="alert">{error}</div>
      )}

      {notice && (
        <div className="team-notice" role="status">{notice}</div>
      )}

      {loading && <p role="status">Loading team members...</p>}

      <div className="team-list">
        {members.map((member) => (
          <div className="team-invitation" key={member.userId}>
            <div>
              <strong>{member.displayName}</strong>
              <p>
                Joined {new Date(member.joinedAt).toLocaleDateString()}
              </p>
            </div>

            <div className="team-actions">
              <span className="team-role">{member.role}</span>

              {canManage(role, member.role) && (
                <>
                  {roles.map((nextRole) => (
                    nextRole !== member.role && (
                      <button
                        key={nextRole}
                        type="button"
                        className="team-button"
                        disabled={disabled}
                        onClick={() => {
                          if (!window.confirm(
                            `Change ${member.displayName}'s role to ${nextRole}?`
                          )) return;

                          void execute(
                            (signal) => workspaceApi.changeRole(
                              id, member.userId, nextRole, signal,
                            ),
                            "Member role updated.",
                          );
                        }}
                      >
                        Make {nextRole.toLowerCase()}
                      </button>
                    )
                  ))}

                  <button
                    type="button"
                    className="team-button"
                    disabled={disabled}
                    onClick={() => {
                      if (!window.confirm(
                        `Remove ${member.displayName} from this workspace?`
                      )) return;

                      void execute(
                        (signal) => workspaceApi.removeMember(
                          id, member.userId, signal,
                        ),
                        "Member removed.",
                      );
                    }}
                  >
                    Remove
                  </button>
                </>
              )}
            </div>
          </div>
        ))}
      </div>

      {manager && (
        <>
          <h3 style={{ marginTop: 24 }}>Invite a teammate</h3>
          <p>Invite an existing TraceMind account by email.</p>

          <form
            className="team-form"
            onSubmit={(event) => {
              event.preventDefault();

              const recipient = email.trim();
              if (!recipient || !roles.includes(inviteRole)) return;

              void execute(async (signal) => {
                await workspaceApi.invite(
                  id, recipient, inviteRole, signal,
                );

                if (!signal.aborted) setEmail("");
              }, "Workspace invitation created.");
            }}
          >
            <label htmlFor="team-invite-email">Email address</label>

            <input
              id="team-invite-email"
              type="email"
              value={email}
              onChange={(event) => setEmail(event.target.value)}
              placeholder="teammate@example.com"
              maxLength={254}
              disabled={disabled}
              required
            />

            <label htmlFor="team-invite-role">Workspace role</label>

            <select
              id="team-invite-role"
              value={inviteRole}
              disabled={disabled}
              onChange={(event) =>
                setInviteRole(event.target.value as AssignableRole)
              }
            >
              {roles.map((option) => (
                <option key={option} value={option}>
                  {option}
                </option>
              ))}
            </select>

            <button
              type="submit"
              className="team-button team-primary"
              disabled={disabled || !email.trim()}
            >
              Create invitation
            </button>
          </form>

          <h3 style={{ marginTop: 24 }}>Pending invitations</h3>

          {invitations.length === 0 && (
            <p className="team-empty">No pending invitations.</p>
          )}

          <div className="team-list">
            {invitations.map((invitation) => (
              <div className="team-invitation" key={invitation.id}>
                <div>
                  <strong>{invitation.role} invitation</strong>
                  <p>
                    Recipient ID: {invitation.recipientId}
                  </p>
                  <small>
                    Expires {new Date(
                      invitation.expiresAt,
                    ).toLocaleString()}
                  </small>
                </div>

                {canManage(role, invitation.role) && (
                  <button
                    type="button"
                    className="team-button"
                    disabled={disabled}
                    onClick={() => {
                      if (!window.confirm("Revoke this invitation?")) {
                        return;
                      }

                      void execute(
                        (signal) => workspaceApi.revoke(
                          id, invitation.id, signal,
                        ),
                        "Invitation revoked.",
                      );
                    }}
                  >
                    Revoke
                  </button>
                )}
              </div>
            ))}
          </div>
        </>
      )}
    </article>
  );
}

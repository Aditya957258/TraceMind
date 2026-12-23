import { useCallback, useEffect, useRef, useState } from "react";
import {
  workspaceApi,
  type UserNotification,
  type Page,
} from "./workspaceApi";
import "./NotificationCenter.css";

const labels: Record<string, string> = {
  INVITATION_RECEIVED: "You received a workspace invitation",
  INVITATION_ACCEPTED: "Your workspace invitation was accepted",
  INVITATION_DECLINED: "Your workspace invitation was declined",
  INVITATION_REVOKED: "A workspace invitation was revoked",
  MEMBER_ROLE_CHANGED: "Your workspace role changed",
  MEMBER_REMOVED: "You were removed from a workspace",
};

function message(error: unknown): string {
  return error instanceof Error
    ? error.message
    : "Notification request failed.";
}

export default function NotificationCenter() {
  const [open, setOpen] = useState(false);
  const [count, setCount] = useState<number | null>(null);
  const [data, setData] = useState<Page<UserNotification> | null>(null);
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  const request = useRef<AbortController | null>(null);
  const countRequest = useRef<AbortController | null>(null);
  const lock = useRef(false);
  const trigger = useRef<HTMLButtonElement>(null);
  const panel = useRef<HTMLDivElement>(null);

  const refreshCount = useCallback(async () => {
    countRequest.current?.abort();

    const controller = new AbortController();
    countRequest.current = controller;

    try {
      const result = await workspaceApi.unreadCount(controller.signal);

      if (!Number.isSafeInteger(result.unreadCount) || result.unreadCount < 0) {
        throw new Error("Invalid unread count.");
      }

      if (!controller.signal.aborted) {
        setCount(result.unreadCount);
      }
    } catch {
      if (!controller.signal.aborted) setCount(null);
    }
  }, []);

  useEffect(() => {
    let disposed = false;

    void Promise.resolve().then(() => {
      if (!disposed) {
        return refreshCount();
      }
    });

    const timer = window.setInterval(() => {
      if (document.visibilityState === "visible") {
        void refreshCount();
      }
    }, 30000);

    const onFocus = () => void refreshCount();
    window.addEventListener("focus", onFocus);

    return () => {
      disposed = true;
      window.clearInterval(timer);
      window.removeEventListener("focus", onFocus);
      countRequest.current?.abort();
      request.current?.abort();
    };
  }, [refreshCount]);

  async function load(page = 0) {
    if (lock.current) return;

    request.current?.abort();
    const controller = new AbortController();
    request.current = controller;

    setLoading(true);
    setError("");

    try {
      const result = await workspaceApi.notifications(
        page, 20, controller.signal,
      );

      if (!Array.isArray(result.content)) {
        throw new Error("Invalid notification response.");
      }

      if (!controller.signal.aborted) setData(result);
    } catch (failure) {
      if (!controller.signal.aborted) {
        setError(message(failure));
      }
    } finally {
      if (!controller.signal.aborted) setLoading(false);
    }
  }

  async function markRead(item: UserNotification) {
    if (lock.current || item.readAt) return;

    lock.current = true;
    request.current?.abort();

    const controller = new AbortController();
    request.current = controller;

    setBusy(true);
    setLoading(false);
    setError("");

    try {
      const updated = await workspaceApi.markNotificationRead(
        item.id, controller.signal,
      );

      if (updated.id !== item.id || !updated.readAt) {
        throw new Error("Invalid notification update.");
      }

      if (!controller.signal.aborted) {
        setData((previous) => previous ? {
          ...previous,
          content: previous.content.map((entry) =>
            entry.id === updated.id ? updated : entry,
          ),
        } : previous);

        await refreshCount();
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        setError(message(failure));
      }
    } finally {
      lock.current = false;
      if (!controller.signal.aborted) setBusy(false);
    }
  }

  useEffect(() => {
    if (!open) return;

    function onKey(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setOpen(false);
        trigger.current?.focus();
      }
    }

    function onOutside(event: PointerEvent) {
      if (
        event.target instanceof Node &&
        !panel.current?.contains(event.target) &&
        !trigger.current?.contains(event.target)
      ) {
        setOpen(false);
      }
    }

    document.addEventListener("keydown", onKey);
    document.addEventListener("pointerdown", onOutside);

    return () => {
      document.removeEventListener("keydown", onKey);
      document.removeEventListener("pointerdown", onOutside);
    };
  }, [open]);

  return (
    <div className="tm-notifications">
      <button
        ref={trigger}
        type="button"
        className="tm-notification-trigger"
        aria-label={count === null
          ? "Notifications"
          : `Notifications, ${count} unread`}
        aria-expanded={open}
        aria-controls="tm-notification-panel"
        onClick={() => {
          setOpen(!open);
          if (!open) {
            void load(0);
            void refreshCount();
          }
        }}
      >
        <svg
          width="20"
          height="20"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.7"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          <path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9" />
          <path d="M10 21h4" />
        </svg>

        {count !== null && count > 0 && (
          <span className="tm-notification-badge">
            {count > 99 ? "99+" : count}
          </span>
        )}
      </button>

      {open && (
        <div
          ref={panel}
          id="tm-notification-panel"
          className="tm-notification-panel"
          role="region"
          aria-label="Notification center"
        >
          <div className="tm-notification-heading">
            <div>
              <h3>Notifications</h3>
              <small>
                {count === null ? "Unread count unavailable" : `${count} unread`}
              </small>
            </div>

            <button
              type="button"
              className="team-button"
              disabled={loading || busy}
              onClick={() => {
                void load(data?.page ?? 0);
                void refreshCount();
              }}
            >
              Refresh
            </button>
          </div>

          {error && <p className="team-error" role="alert">{error}</p>}

          {loading && <p role="status">Loading notifications...</p>}

          {!loading && !error && data?.content.length === 0 && (
            <p className="team-empty">No notifications yet.</p>
          )}

          <div className="tm-notification-list">
            {data?.content.map((item) => (
              <article
                key={item.id}
                className={"tm-notification-item" +
                  (!item.readAt ? " is-unread" : "")}
              >
                <strong>{labels[item.eventType] ?? "Workspace update"}</strong>
                <small>{new Date(item.createdAt).toLocaleString()}</small>

                {!item.readAt ? (
                  <button
                    type="button"
                    className="team-button"
                    disabled={busy || loading}
                    onClick={() => void markRead(item)}
                  >
                    Mark as read
                  </button>
                ) : (
                  <small>Read</small>
                )}
              </article>
            ))}
          </div>

          {data && data.totalPages > 1 && (
            <div className="tm-notification-pagination">
              <button
                type="button"
                className="team-button"
                disabled={loading || busy || data.page === 0}
                onClick={() => void load(data.page - 1)}
              >
                Previous
              </button>

              <small>{data.page + 1} / {data.totalPages}</small>

              <button
                type="button"
                className="team-button"
                disabled={loading || busy ||
                  data.page + 1 >= data.totalPages || data.page >= 1000}
                onClick={() => void load(data.page + 1)}
              >
                Next
              </button>
            </div>
          )}
        </div>
      )}
    </div>
  );
}

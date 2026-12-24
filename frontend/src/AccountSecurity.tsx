import {
  useEffect,
  useRef,
  useState,
  type FormEvent,
} from "react";

import {
  apiRequest,
  ApiRequestError,
  changeAccountPassword,
  isUserIdentity,
} from "./sessionApi";

import { validatePasswordChange } from "./passwordValidation";
import "./AccountSecurity.css";

type Props = {
  accountId: string;
  onClose: () => void;
  onSuccess: () => void;
};

export default function AccountSecurity({
  accountId,
  onClose,
  onSuccess,
}: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const submitting = useRef(false);

  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [visible, setVisible] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    const element = dialog.current;
    element?.showModal();

    return () => element?.close();
  }, []);

  function clearPasswords() {
    setCurrentPassword("");
    setNewPassword("");
    setConfirmation("");
    setVisible(false);
  }

  function close() {
    if (submitting.current) return;
    clearPasswords();
    onClose();
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();

    if (submitting.current) return;

    setError("");

    const validation = validatePasswordChange(
      currentPassword,
      newPassword,
      confirmation,
    );

    if (validation) {
      setError(validation);
      return;
    }

    submitting.current = true;
    setBusy(true);

    try {
      await changeAccountPassword(
        accountId,
        currentPassword,
        newPassword,
      );

      clearPasswords();
      onSuccess();
    } catch (failure) {
      clearPasswords();

      if (
        failure instanceof ApiRequestError &&
        failure.status === 401
      ) {
        try {
          const account = await apiRequest("/auth/me");

          if (
            !isUserIdentity(account) ||
            account.id !== accountId
          ) {
            window.dispatchEvent(
              new Event("tracemind:session-expired"),
            );
            return;
          }

          setError("Current password is incorrect. Please try again.");
        } catch {
          window.dispatchEvent(
            new Event("tracemind:session-expired"),
          );
        }

        return;
      }

      if (
        failure instanceof ApiRequestError &&
        failure.status === 403
      ) {
        setError("Security verification failed. Please try again.");
        return;
      }

      setError(
        failure instanceof ApiRequestError &&
        [400, 429].includes(failure.status)
          ? failure.message
          : "Could not confirm the password change. Verify your session before retrying.",
      );
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  return (
    <dialog
      ref={dialog}
      className="account-security-dialog"
      aria-labelledby="account-security-title"
      onCancel={(event) => {
        event.preventDefault();
        close();
      }}
    >
      <div className="account-security-header">
        <div>
          <span>PERSONAL ACCOUNT</span>
          <h2 id="account-security-title">Account security</h2>
        </div>
        <button
          type="button"
          aria-label="Close account security"
          disabled={busy}
          onClick={close}
        >
          ×
        </button>
      </div>

      <p>Change your password to keep your workspace secure.</p>

      <form onSubmit={submit} className="account-security-form">
        <label>
          Current password
          <input
            type={visible ? "text" : "password"}
            autoComplete="current-password"
            value={currentPassword}
            onChange={(event) => setCurrentPassword(event.target.value)}
            maxLength={72}
            disabled={busy}
            required
          />
        </label>

        <label>
          New password
          <input
            type={visible ? "text" : "password"}
            autoComplete="new-password"
            value={newPassword}
            onChange={(event) => setNewPassword(event.target.value)}
            maxLength={72}
            disabled={busy}
            required
          />
        </label>

        <label>
          Confirm new password
          <input
            type={visible ? "text" : "password"}
            autoComplete="new-password"
            value={confirmation}
            onChange={(event) => setConfirmation(event.target.value)}
            maxLength={72}
            disabled={busy}
            required
          />
        </label>

        <button
          className="account-security-visibility"
          type="button"
          aria-pressed={visible}
          disabled={busy}
          onClick={() => setVisible((value) => !value)}
        >
          {visible ? "Hide passwords" : "Show passwords"}
        </button>

        <small>
          At least 6 characters, including an uppercase letter,
          a lowercase letter and a digit. Maximum 72 UTF-8 bytes.
        </small>

        <div className="account-security-warning">
          Changing your password signs you out of all existing sessions.
          You will need to sign in again.
        </div>

        {error && (
          <div className="account-security-error" role="alert">
            {error}
          </div>
        )}

        <div className="account-security-actions">
          <button type="button" disabled={busy} onClick={close}>
            Cancel
          </button>
          <button type="submit" disabled={busy}>
            {busy ? "Updating password..." : "Change password"}
          </button>
        </div>
      </form>
    </dialog>
  );
}

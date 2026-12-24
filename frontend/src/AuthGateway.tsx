import { useEffect, useRef, useState, type FormEvent } from "react";
import App from "./App";
import {
  apiRequest,
  ApiRequestError,
  isUserIdentity,
  bindSessionAccount,
  type UserIdentity,
} from "./sessionApi";
import "./AuthGateway.css";

type AuthMode = "login" | "register";

export default function AuthGateway() {
  const [user, setUser] = useState<UserIdentity | null>(null);
  const [checking, setChecking] = useState(true);
  const [checkFailed, setCheckFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [mode, setMode] = useState<AuthMode>("login");

  const [email, setEmail] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const submitting = useRef(false);

  useEffect(() => {
    const controller = new AbortController();

    async function verifySession() {
      try {
        const result = await apiRequest("/auth/me", {
          signal: controller.signal,
        });

        if (!isUserIdentity(result)) {
          throw new Error("Invalid session response.");
        }

        if (!controller.signal.aborted) {
          bindSessionAccount(result.id);
          setUser(result);
          setCheckFailed(false);
        }
      } catch (failure) {
        if (controller.signal.aborted) return;

        bindSessionAccount(null);
        setUser(null);

        if (
          failure instanceof ApiRequestError &&
          failure.status === 401
        ) {
          setCheckFailed(false);
        } else {
          setCheckFailed(true);
          setError("Could not verify your session. Please retry.");
        }
      } finally {
        if (!controller.signal.aborted) {
          setChecking(false);
        }
      }
    }

    void verifySession();

    return () => controller.abort();
  }, [attempt]);

  useEffect(() => {
    function expireSession() {
      bindSessionAccount(null);
      setUser(null);
      setPassword("");
      setMode("login");
      setNotice("");
      setError("Your session expired. Please sign in again.");
    }

    window.addEventListener(
      "tracemind:session-expired",
      expireSession,
    );

    return () => {
      window.removeEventListener(
        "tracemind:session-expired",
        expireSession,
      );
    };
  }, []);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();

    if (submitting.current) return;

    submitting.current = true;
    setBusy(true);
    setError("");
    setNotice("");

    try {
      if (mode === "register") {
        if (
          Array.from(password).length < 6 ||
          new TextEncoder().encode(password).length > 72 ||
          !/[A-Z]/.test(password) ||
          !/[a-z]/.test(password) ||
          !/[0-9]/.test(password)
        ) {
          throw new Error(
            "Use at least 6 characters, including an uppercase letter, a lowercase letter and a digit (maximum 72 UTF-8 bytes).",
          );
        }

        const result = await apiRequest("/auth/register", {
          method: "POST",
          body: JSON.stringify({
            email: email.trim(),
            displayName: displayName.trim(),
            password,
          }),
        });

        if (!isUserIdentity(result)) {
          throw new Error("Invalid registration response.");
        }

        setMode("login");
        setPassword("");
        setNotice("Account created. Sign in to your workspace.");
        return;
      }

      const result = await apiRequest("/auth/login", {
        method: "POST",
        body: JSON.stringify({
          email: email.trim(),
          password,
        }),
      });

      if (!isUserIdentity(result)) {
        throw new Error("Invalid login response.");
      }

      // Confirm that the browser retained the session cookie.
      const confirmed = await apiRequest("/auth/me");

      if (
        !isUserIdentity(confirmed) ||
        confirmed.id !== result.id
      ) {
        throw new Error("Could not confirm your authenticated session.");
      }

      setPassword("");
      bindSessionAccount(confirmed.id);
      setUser(confirmed);
    } catch (failure) {
      setError(
        failure instanceof Error
          ? failure.message
          : "Authentication failed.",
      );
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  async function logout() {
    const accountId = user?.id;

    if (!accountId) return;

    bindSessionAccount(null);

    let confirmedLogout = false;

    try {
      await apiRequest("/auth/logout", {
        method: "POST",
        headers: {
          "X-TraceMind-Account": accountId,
        },
      });

      confirmedLogout = true;
    } catch (failure) {
      let currentAccount: unknown = null;

      try {
        currentAccount = await apiRequest("/auth/me");
      } catch {
        // Never restore an unverified account session.
      }

      if (
        isUserIdentity(currentAccount) &&
        currentAccount.id === accountId
      ) {
        bindSessionAccount(accountId);
        throw failure;
      }
    }

    setUser(null);
    setPassword("");
    setEmail("");
    setDisplayName("");
    setMode("login");
    setError("");
    bindSessionAccount(null);

    setNotice(
      confirmedLogout
        ? "You have been signed out."
        : "Session changed or could not be verified. Please sign in again.",
    );
  }

  function passwordChanged() {
    bindSessionAccount(null);
    setUser(null);
    setPassword("");
    setEmail("");
    setDisplayName("");
    setMode("login");
    setError("");
    setNotice(
      "Password changed successfully. Sign in with your new password.",
    );
  }

  function switchMode() {
    if (busy) return;

    setMode((current) =>
      current === "login" ? "register" : "login",
    );

    setPassword("");
    setError("");
    setNotice("");
  }

  if (user) {
    return (
      <App
        key={user.id}
        user={user}
        onLogout={logout}
        onPasswordChanged={passwordChanged}
      />
    );
  }

  return (
    <main className="auth-page">
      <section className="auth-introduction">
        <div className="auth-brand">
          <span className="auth-brand-mark">T</span>
          TraceMind
        </div>

        <div className="auth-eyebrow">
          DEVELOPER INTELLIGENCE PLATFORM
        </div>

        <h1>
          Understand your code.
          <br />
          Ship with confidence.
        </h1>

        <p>
          Explore repository architecture, trace dependencies,
          assess change risk and review pull requests in one
          intelligent developer workspace.
        </p>

        <div className="auth-features">
          <span>Repository intelligence</span>
          <span>AI-assisted change risk</span>
          <span>Pull request review</span>
          <span>Personal workspace</span>
        </div>
      </section>

      <section className="auth-card">
        {checking ? (
          <div role="status" className="auth-status">
            <h2>Connecting to TraceMind</h2>
            <p>Verifying your secure session...</p>
          </div>
        ) : checkFailed ? (
          <div className="auth-status">
            <h2>Connection unavailable</h2>
            <p role="alert">{error}</p>
            <button
              className="auth-primary"
              onClick={() => {
                setChecking(true);
                setError("");
                setAttempt((value) => value + 1);
              }}
            >
              Retry connection
            </button>
          </div>
        ) : (
          <>
            <div className="auth-eyebrow">
              YOUR DEVELOPER WORKSPACE
            </div>

            <h2>
              {mode === "login"
                ? "Welcome back"
                : "Create your account"}
            </h2>

            <p className="auth-subtitle">
              {mode === "login"
                ? "Sign in to your TraceMind workspace."
                : "Get started with your personal workspace."}
            </p>

            <form onSubmit={handleSubmit} className="auth-form">
              {mode === "register" && (
                <label>
                  Display name
                  <input
                    value={displayName}
                    onChange={(event) =>
                      setDisplayName(event.target.value)
                    }
                    autoComplete="name"
                    maxLength={100}
                    placeholder="Your name"
                    disabled={busy}
                    required
                  />
                </label>
              )}

              <label>
                Email address
                <input
                  type="email"
                  value={email}
                  onChange={(event) =>
                    setEmail(event.target.value)
                  }
                  autoComplete="email"
                  maxLength={254}
                  placeholder="you@example.com"
                  disabled={busy}
                  required
                />
              </label>

              <label>
                Password
                <input
                  type="password"
                  value={password}
                  onChange={(event) =>
                    setPassword(event.target.value)
                  }
                  autoComplete={
                    mode === "login"
                      ? "current-password"
                      : "new-password"
                  }
                  minLength={mode === "register" ? 6 : undefined}
                  maxLength={72}
                  placeholder="Enter your password"
                  disabled={busy}
                  required
                />
              </label>

              {mode === "register" && (
                <small className="auth-hint">
                  At least 6 characters, including one uppercase letter, one lowercase letter and one digit.
                </small>
              )}

              {error && (
                <div className="auth-error" role="alert">
                  {error}
                </div>
              )}

              {notice && (
                <div className="auth-notice" role="status">
                  {notice}
                </div>
              )}

              <button
                className="auth-primary"
                type="submit"
                disabled={busy}
              >
                {busy
                  ? "Please wait..."
                  : mode === "login"
                    ? "Sign in"
                    : "Create account"}
              </button>
            </form>

            <div className="auth-switch">
              {mode === "login"
                ? "New to TraceMind?"
                : "Already have an account?"}

              <button
                type="button"
                disabled={busy}
                onClick={switchMode}
              >
                {mode === "login"
                  ? "Create account"
                  : "Sign in"}
              </button>
            </div>
          </>
        )}
      </section>
    </main>
  );
}

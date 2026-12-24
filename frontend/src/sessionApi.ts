// Use same-origin routing in development and production.
const API_BASE = "/api/v1";

export type UserIdentity = {
  id: string;
  email: string;
  displayName: string;
  createdAt: string;
};

export class ApiRequestError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = "ApiRequestError";
    this.status = status;
  }
}

export function isUserIdentity(
  value: unknown,
): value is UserIdentity {

  if (!value || typeof value !== "object") {
    return false;
  }

  const user = value as Record<string, unknown>;

  return (
    typeof user.id === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
      .test(user.id) &&
    typeof user.email === "string" &&
    typeof user.displayName === "string" &&
    user.displayName.trim().length > 0 &&
    typeof user.createdAt === "string"
  );
}

export async function fetchCsrfToken(
  base: string,
  signal?: AbortSignal,
): Promise<{ headerName: string; token: string }> {

  const response = await fetch(`${base}/auth/csrf`, {
    method: "GET",
    credentials: "include",
    cache: "no-store",
    signal,
    headers: {
      Accept: "application/json",
    },
  });

  if (!response.ok) {
    throw new ApiRequestError(
      response.status,
      "Could not establish a secure session.",
    );
  }

  const data: unknown = await response.json();

  if (!data || typeof data !== "object") {
    throw new Error("Invalid security token response.");
  }

  const token = data as Record<string, unknown>;

  if (
    token.headerName !== "X-CSRF-TOKEN" ||
    typeof token.token !== "string" ||
    token.token.length === 0 ||
    token.token.length > 4096
  ) {
    throw new Error("Invalid security token.");
  }

  return {
    headerName: token.headerName,
    token: token.token,
  };
}

function isRecord(
  value: unknown,
): value is Record<string, unknown> {
  return (
    typeof value === "object" &&
    value !== null &&
    !Array.isArray(value)
  );
}

async function readResponse(
  response: Response,
): Promise<unknown> {
  const text = await response.text();

  if (!text.trim()) {
    return null;
  }

  try {
    return JSON.parse(text) as unknown;
  } catch {
    return text;
  }
}

function rateLimitMessage(
  retryAfter: string | null,
): string {
  const fallback =
    "Too many requests. Please wait and try again.";

  if (!retryAfter || !/^\d+$/.test(retryAfter)) {
    return fallback;
  }

  const seconds = Number(retryAfter);

  if (!Number.isSafeInteger(seconds) || seconds <= 0) {
    return fallback;
  }

  const minutes = Math.ceil(seconds / 60);

  const duration = seconds < 60
    ? `${seconds} second${seconds === 1 ? "" : "s"}`
    : `${minutes} minute${minutes === 1 ? "" : "s"}`;

  return `Too many requests. Please try again in ${duration}.`;
}

function getErrorMessage(
  data: unknown,
  status: number,
): string {
  if (isRecord(data)) {
    const apiError = data;

    if (isRecord(apiError.messages)) {
      const messages = Object.values(apiError.messages).filter(
        (item): item is string =>
          typeof item === "string" && item.trim().length > 0,
      );

      if (messages.length > 0) {
        return messages.join(" ");
      }
    }

    if (
      typeof apiError.message === "string" &&
      apiError.message.trim()
    ) {
      return apiError.message;
    }

    if (
      typeof apiError.error === "string" &&
      apiError.error.trim()
    ) {
      return apiError.error;
    }
  }

  if (typeof data === "string" && data.trim()) {
    return data.slice(0, 500);
  }

  if (status === 400) {
    return "Invalid request. Check the submitted information.";
  }

  if (status === 401) {
    return "Authentication required or invalid credentials.";
  }

  if (status === 403) {
    return "Access denied or security token expired. Please try again.";
  }

  if (status === 404) {
    return "The requested resource was not found. Verify the endpoint and resource ID.";
  }

  if (status === 405) {
    return "This HTTP method is not supported by the backend endpoint.";
  }

  if (status === 409) {
    return "This resource already exists or conflicts with existing data.";
  }

  if (status === 429) {
    return "Too many requests. Please wait and try again.";
  }

  if (status >= 500) {
    return "The backend encountered an error. Check the backend logs and try again.";
  }

  return `Request failed (HTTP ${status}). Please try again.`;
}

const dashboardRequests = new Set<AbortController>();
let sessionGeneration = 0;
let activeAccountId: string | null = null;

export function bindSessionAccount(
  accountId: string | null,
): void {
  invalidateSessionRequests();
  activeAccountId = accountId;
}

export function invalidateSessionRequests(): void {
  sessionGeneration += 1;

  for (const controller of dashboardRequests) {
    controller.abort();
  }

  dashboardRequests.clear();
}

export async function apiRequest(
  path: string,
  init?: RequestInit,
): Promise<unknown> {
  const controller = new AbortController();
  const generation = sessionGeneration;
  const dashboardRequest = !path.startsWith("/auth/");
  const expectedAccountId = activeAccountId;

  if (
    dashboardRequest &&
    path !== "/health" &&
    !expectedAccountId
  ) {
    throw new ApiRequestError(401, "No active account.");
  }

  if (dashboardRequest) {
    dashboardRequests.add(controller);
  }
  const timeoutMs = (
    path.startsWith("/pull-request-intelligence/") ||
    /^\/workspaces\/[^/]+\/projects\/[^/]+\/reports\/pull-request$/.test(path)
  )
    ? 420_000
    : path.startsWith("/repository-intelligence/")
      ? 300_000
      : 30_000;
  let timedOut = false;

  const timeoutId = setTimeout(() => {
    timedOut = true;
    controller.abort();
  }, timeoutMs);

  const callerSignal = init?.signal;
  const abortFromCaller = () => controller.abort();

  if (callerSignal?.aborted) {
    controller.abort();
  } else {
    callerSignal?.addEventListener("abort", abortFromCaller, {
      once: true,
    });
  }

  try {
    let response: Response;
    let data: unknown;

    try {
      const method = (init?.method ?? "GET").toUpperCase();

      const headers = new Headers(init?.headers);

      headers.set("Accept", "application/json");

      if (dashboardRequest && expectedAccountId) {
        headers.set(
          "X-TraceMind-Account",
          expectedAccountId,
        );
      }

      if (init?.body && !headers.has("Content-Type")) {
        headers.set("Content-Type", "application/json");
      }

      const base = API_BASE;

      if (!["GET", "HEAD", "OPTIONS"].includes(method)) {
        const csrf = await fetchCsrfToken(
          base,
          controller.signal,
        );

        headers.set(csrf.headerName, csrf.token);
      }

      if (
        dashboardRequest &&
        generation !== sessionGeneration
      ) {
        throw new Error("Session changed.");
      }

      controller.signal.throwIfAborted();

      response = await fetch(`${base}${path}`, {
        ...init,
        signal: controller.signal,
        credentials: "include",
        cache: "no-store",
        headers,
      });

      data = await readResponse(response);
    } catch (failure) {
      if (
        dashboardRequest &&
        generation !== sessionGeneration
      ) {
        throw new Error(
          "Session changed. Request cancelled.",
          { cause: failure },
        );
      }

      if (
        dashboardRequest &&
        failure instanceof ApiRequestError &&
        failure.status === 401
      ) {
        window.dispatchEvent(
          new Event("tracemind:session-expired"),
        );
      }

      if (timedOut) {
        throw new Error(
          `The request timed out after ${timeoutMs / 1000} seconds. Please try again later.`,
          { cause: failure },
        );
      }

      if (callerSignal?.aborted) {
        throw new Error("The request was cancelled.", { cause: failure });
      }

      if (failure instanceof ApiRequestError) {
        throw failure;
      }

      throw new Error(
        "Could not reach the TraceMind API. Check your internet connection, backend availability, and CORS configuration.",
        { cause: failure },
      );
    }

    if (
      dashboardRequest &&
      generation !== sessionGeneration
    ) {
      throw new Error("Session changed. Response discarded.");
    }

    if (!response.ok) {
      if (
        response.status === 401 &&
        !path.startsWith("/auth/")
      ) {
        window.dispatchEvent(
          new Event("tracemind:session-expired"),
        );
      }

      throw new ApiRequestError(
        response.status,
        response.status === 429
          ? rateLimitMessage(response.headers.get("Retry-After"))
          : getErrorMessage(data, response.status),
      );
    }

    return data;
  } finally {
    dashboardRequests.delete(controller);
    clearTimeout(timeoutId);
    callerSignal?.removeEventListener("abort", abortFromCaller);
  }
}


export async function changeAccountPassword(
  accountId: string,
  currentPassword: string,
  newPassword: string,
): Promise<void> {
  if (!accountId || activeAccountId !== accountId) {
    throw new ApiRequestError(401, "No active account.");
  }

  const generation = sessionGeneration;

  await apiRequest("/auth/change-password", {
    method: "POST",
    headers: {
      "X-TraceMind-Account": accountId,
    },
    body: JSON.stringify({
      currentPassword,
      newPassword,
    }),
  });

  if (generation !== sessionGeneration) {
    throw new Error("Session changed. Please sign in again.");
  }

  bindSessionAccount(null);
}

import { apiRequest } from "./sessionApi";

export type WorkspaceRole =
  | "OWNER"
  | "ADMIN"
  | "MEMBER"
  | "VIEWER";

export type AssignableRole = Exclude<WorkspaceRole, "OWNER">;

export interface Workspace {
  id: string;
  name: string;
  role: WorkspaceRole;
  createdAt: string;
}

export interface WorkspaceMember {
  userId: string;
  displayName: string;
  role: WorkspaceRole;
  joinedAt: string;
}

export interface WorkspaceInvitation {
  id: string;
  workspaceId: string;
  workspaceName: string;
  recipientId: string;
  inviterId: string;
  role: WorkspaceRole;
  status: string;
  createdAt: string;
  expiresAt: string;
}

export interface WorkspaceProject {
  id: string;
  workspaceId: string;
  name: string;
  description: string | null;
  repositoryUrl: string;
  addedBy: string;
  createdAt: string;
}

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ReportSummary {
  id: string;
  repository: string;
  analysisType: string;
  reportVersion: string;
  pullRequestNumber: number | null;
  baseSha: string | null;
  headSha: string | null;
  createdAt: string;
}

export interface WorkspaceReport extends ReportSummary {
  workspaceId: string;
  reportScope: "TEAM";
  advisoryOnly: boolean;
  report: Record<string, unknown>;
}

export interface GeneratedReport {
  status: "SAVED";
  reportId: string;
  repository: string;
  pullRequestNumber: number;
  report: Record<string, unknown>;
}

function id(value: string): string {
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value)) {
    throw new Error("Invalid resource identifier.");
  }

  return encodeURIComponent(value);
}

function root(workspaceId: string): string {
  return `/workspaces/${id(workspaceId)}`;
}

async function get<T>(
  path: string,
  signal?: AbortSignal,
): Promise<T> {
  return await apiRequest(path, { signal }) as T;
}

async function post<T>(
  path: string,
  body?: object,
  signal?: AbortSignal,
): Promise<T> {
  return await apiRequest(path, {
    method: "POST",
    body: body === undefined ? undefined : JSON.stringify(body),
    signal,
  }) as T;
}

async function remove(
  path: string,
  signal?: AbortSignal,
): Promise<void> {
  await apiRequest(path, {
    method: "DELETE",
    signal,
  });
}

function pagination(page: number, size: number): string {
  if (
    !Number.isInteger(page) || page < 0 || page > 1000 ||
    !Number.isInteger(size) || size < 1 || size > 50
  ) {
    throw new Error("Invalid pagination.");
  }

  return new URLSearchParams({
    page: String(page),
    size: String(size),
  }).toString();
}

export interface WorkspaceActivity {
  id: string;
  workspaceId: string;
  actorId: string;
  eventType: string;
  resourceId: string | null;
  createdAt: string;
}

export interface UserNotification extends WorkspaceActivity {
  readAt: string | null;
}

export const workspaceApi = {
  notifications: (page = 0, size = 20, signal?: AbortSignal) =>
    get<Page<UserNotification>>(
      `/notifications?${pagination(page, size)}`, signal,
    ),

  unreadCount: (signal?: AbortSignal) =>
    get<{ unreadCount: number }>(
      "/notifications/unread-count", signal,
    ),

  markNotificationRead: (notificationId: string, signal?: AbortSignal) =>
    post<UserNotification>(
      `/notifications/${id(notificationId)}/read`,
      undefined,
      signal,
    ),

  activity: (
    workspaceId: string,
    page = 0,
    size = 20,
    signal?: AbortSignal,
  ) =>
    get<Page<WorkspaceActivity>>(
      `${root(workspaceId)}/activity?${pagination(page, size)}`,
      signal,
    ),

  list: (signal?: AbortSignal) =>
    get<Workspace[]>("/workspaces", signal),

  create: (name: string, signal?: AbortSignal) =>
    post<Workspace>("/workspaces", { name }, signal),

  get: (workspaceId: string, signal?: AbortSignal) =>
    get<Workspace>(root(workspaceId), signal),

  rename: (workspaceId: string, name: string, signal?: AbortSignal) =>
    post<Workspace>(`${root(workspaceId)}/rename`, { name }, signal),

  members: (workspaceId: string, signal?: AbortSignal) =>
    get<WorkspaceMember[]>(`${root(workspaceId)}/members`, signal),

  invite: (
    workspaceId: string,
    email: string,
    role: AssignableRole,
    signal?: AbortSignal,
  ) =>
    post<WorkspaceInvitation>(
      `${root(workspaceId)}/invitations`,
      { email, role },
      signal,
    ),

  inbox: (signal?: AbortSignal) =>
    get<WorkspaceInvitation[]>("/workspace-invitations", signal),

  invitations: (workspaceId: string, signal?: AbortSignal) =>
    get<WorkspaceInvitation[]>(
      `${root(workspaceId)}/invitations`,
      signal,
    ),

  accept: (invitationId: string, signal?: AbortSignal) =>
    post<WorkspaceInvitation>(
      `/workspace-invitations/${id(invitationId)}/accept`,
      undefined,
      signal,
    ),

  decline: (invitationId: string, signal?: AbortSignal) =>
    post<WorkspaceInvitation>(
      `/workspace-invitations/${id(invitationId)}/decline`,
      undefined,
      signal,
    ),

  revoke: (
    workspaceId: string,
    invitationId: string,
    signal?: AbortSignal,
  ) =>
    post<WorkspaceInvitation>(
      `${root(workspaceId)}/invitations/${id(invitationId)}/revoke`,
      undefined,
      signal,
    ),

  changeRole: (
    workspaceId: string,
    userId: string,
    role: AssignableRole,
    signal?: AbortSignal,
  ) =>
    post<WorkspaceMember>(
      `${root(workspaceId)}/members/${id(userId)}/role`,
      { role },
      signal,
    ),

  removeMember: (
    workspaceId: string,
    userId: string,
    signal?: AbortSignal,
  ) =>
    remove(`${root(workspaceId)}/members/${id(userId)}`, signal),

  projects: (
    workspaceId: string,
    page = 0,
    size = 20,
    signal?: AbortSignal,
  ) =>
    get<Page<WorkspaceProject>>(
      `${root(workspaceId)}/projects?${pagination(page, size)}`,
      signal,
    ),

  addProject: (
    workspaceId: string,
    project: {
      name: string;
      description: string;
      repositoryUrl: string;
    },
    signal?: AbortSignal,
  ) =>
    post<WorkspaceProject>(
      `${root(workspaceId)}/projects`,
      project,
      signal,
    ),

  removeProject: (
    workspaceId: string,
    projectId: string,
    signal?: AbortSignal,
  ) =>
    remove(`${root(workspaceId)}/projects/${id(projectId)}`, signal),

  generateReport: (
    workspaceId: string,
    projectId: string,
    pullRequestNumber: number,
    includeAiReview: boolean,
    signal?: AbortSignal,
  ) =>
    post<GeneratedReport>(
      `${root(workspaceId)}/projects/${id(projectId)}/reports/pull-request`,
      { pullRequestNumber, includeAiReview },
      signal,
    ),

  reports: (
    workspaceId: string,
    page = 0,
    size = 20,
    signal?: AbortSignal,
  ) =>
    get<Page<ReportSummary>>(
      `${root(workspaceId)}/reports?${pagination(page, size)}`,
      signal,
    ),

  report: (
    workspaceId: string,
    reportId: string,
    signal?: AbortSignal,
  ) =>
    get<WorkspaceReport>(
      `${root(workspaceId)}/reports/${id(reportId)}`,
      signal,
    ),

  compareReports: (
    workspaceId: string,
    previousReportId: string,
    currentReportId: string,
    signal?: AbortSignal,
  ) =>
    post<Record<string, unknown>>(
      `${root(workspaceId)}/reports/compare`,
      { previousReportId, currentReportId },
      signal,
    ),
};

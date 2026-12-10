import { ApiError, type ApiErrorCode } from './errors';
import type {
  Camera,
  CameraStatus,
  HomeSummary,
  Inspection,
  LiveViewApi,
  Photo,
  PhotoQuery,
  ProjectListItem,
  Report,
  ReportListItem,
  Stage,
  LiveSession,
  StreamGrant,
  User,
} from './types';

/**
 * Real API client for the Spring Boot backend.
 * - The session lives in HttpOnly cookies set by the backend; JavaScript never sees tokens.
 * - CSRF: the XSRF-TOKEN cookie (fetched from /api/auth/csrf when missing) is echoed as X-XSRF-TOKEN
 *   on every state-changing request; a stale token is refreshed and the request retried once.
 * - Expired access token: the client calls /api/auth/refresh once and retries; if that fails the
 *   app is told the session ended.
 * - Responses use the envelope { success, data, error: { code, message, fieldErrors? } }.
 */

const BASE = '/api';
const KNOWN_CODES: ApiErrorCode[] = [
  'UNAUTHENTICATED', 'FORBIDDEN', 'NOT_FOUND', 'VALIDATION_FAILED', 'CONFLICT', 'RATE_LIMITED',
  'INVALID_CREDENTIALS', 'ACCOUNT_INACTIVE', 'OUTSIDE_VIEWING_HOURS', 'CAMERA_UNAVAILABLE',
  'PASSWORD_CHANGE_REQUIRED', 'CSRF_INVALID', 'SERVICE_UNAVAILABLE', 'METHOD_NOT_ALLOWED',
];
/** Auth endpoints never trigger an automatic refresh (avoids loops and keeps sign-in errors generic). */
const NO_REFRESH = new Set(['/auth/login', '/auth/refresh', '/auth/logout', '/auth/csrf', '/auth/me']);

interface Envelope<T> {
  success: boolean;
  data: T;
  error?: { code?: string; message?: string; fieldErrors?: Record<string, string> };
}

function readCookie(name: string): string | null {
  const match = document.cookie.split('; ').find((c) => c.startsWith(name + '='));
  return match ? decodeURIComponent(match.slice(name.length + 1)) : null;
}

function statusToCode(status: number): ApiErrorCode {
  if (status === 401) return 'UNAUTHENTICATED';
  if (status === 403) return 'FORBIDDEN';
  if (status === 404) return 'NOT_FOUND';
  if (status === 409) return 'CONFLICT';
  if (status === 422 || status === 400) return 'VALIDATION_FAILED';
  if (status === 429) return 'RATE_LIMITED';
  if (status === 503) return 'SERVICE_UNAVAILABLE';
  return 'SERVER';
}

type UnauthorizedListener = () => void;
let onUnauthorized: UnauthorizedListener | null = null;
export function setUnauthorizedListener(fn: UnauthorizedListener | null) {
  onUnauthorized = fn;
}

async function send<T>(method: string, path: string, body?: unknown, keepalive = false): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (method !== 'GET') {
    if (!readCookie('XSRF-TOKEN')) await send('GET', '/auth/csrf');
    const csrf = readCookie('XSRF-TOKEN');
    if (csrf) headers['X-XSRF-TOKEN'] = csrf;
  }

  let res: Response;
  try {
    res = await fetch(BASE + path, {
      method,
      headers,
      credentials: 'same-origin',
      body: body === undefined ? undefined : JSON.stringify(body),
      // lets the request finish while the page is being unloaded; only ever set for the "viewer left" call
      ...(keepalive ? { keepalive: true } : {}),
    });
  } catch {
    throw new ApiError('NETWORK', 'Network request failed');
  }

  let payload: Envelope<T> | null = null;
  const type = res.headers.get('content-type') ?? '';
  if (type.includes('application/json')) {
    try {
      payload = (await res.json()) as Envelope<T>;
    } catch {
      payload = null;
    }
  }

  if (!res.ok || (payload && payload.success === false)) {
    const raw = payload?.error?.code as ApiErrorCode | undefined;
    const code = raw && KNOWN_CODES.includes(raw) ? raw : statusToCode(res.status);
    throw new ApiError(code, payload?.error?.message ?? 'Request failed', res.status, payload?.error?.fieldErrors ?? {});
  }
  if (!payload) throw new ApiError('SERVER', 'Unexpected response', res.status);
  return payload.data;
}

let refreshing: Promise<boolean> | null = null;

/** One shared refresh at a time, so parallel 401s trigger a single refresh. */
function refreshSession(): Promise<boolean> {
  if (!refreshing) {
    refreshing = send('POST', '/auth/refresh')
      .then(() => true)
      .catch(() => false)
      .finally(() => {
        refreshing = null;
      });
  }
  return refreshing;
}

/** Shared authenticated request (cookie session, CSRF header, refresh-and-retry). The admin API reuses it. */
export async function request<T>(method: string, path: string, body?: unknown, retry = true, keepalive = false): Promise<T> {
  try {
    return await send<T>(method, path, body, keepalive);
  } catch (e) {
    if (!(e instanceof ApiError) || !retry) throw e;
    if (e.code === 'CSRF_INVALID') {
      await send('GET', '/auth/csrf').catch(() => undefined);
      return request<T>(method, path, body, false, keepalive);
    }
    if (e.code === 'UNAUTHENTICATED' && !NO_REFRESH.has(path.split('?')[0])) {
      if (await refreshSession()) return request<T>(method, path, body, false, keepalive);
      onUnauthorized?.();
    }
    throw e;
  }
}

const p = (id: string) => encodeURIComponent(id);

/** For file uploads (which use XMLHttpRequest for progress): a valid CSRF token, and a fresh session if the old one expired. */
export async function prepareUpload(): Promise<string> {
  await httpApi.me(); // refreshes an expired access cookie; throws only on network/server errors
  if (!readCookie('XSRF-TOKEN')) await send('GET', '/auth/csrf');
  return readCookie('XSRF-TOKEN') ?? '';
}

export { ApiError, KNOWN_CODES, statusToCode };

export const httpApi: LiveViewApi = {
  isDemo: false,

  async me() {
    try {
      return await request<User>('GET', '/auth/me');
    } catch (e) {
      if (!(e instanceof ApiError) || e.code !== 'UNAUTHENTICATED') throw e;
    }
    // Access token missing or expired: try the refresh cookie once before deciding the user is signed out.
    if (!(await refreshSession())) return null;
    try {
      return await request<User>('GET', '/auth/me', undefined, false);
    } catch (e) {
      if (e instanceof ApiError && e.code === 'UNAUTHENTICATED') return null;
      throw e;
    }
  },
  login: (identifier, password) => request<User>('POST', '/auth/login', { email: identifier, password }),
  logout: () => request<void>('POST', '/auth/logout'),
  changePassword: (currentPassword, newPassword) =>
    request<User>('PUT', '/auth/password', { currentPassword, newPassword }),
  completeAccountSetup: (username, newPassword, confirmNewPassword) =>
    request<User>('PUT', '/auth/account-setup', { username, newPassword, confirmNewPassword }),

  listProjects: () => request<ProjectListItem[]>('GET', '/projects'),
  getSummary: (id) => request<HomeSummary>('GET', `/projects/${p(id)}/summary`),
  getStages: (id) => request<Stage[]>('GET', `/projects/${p(id)}/stages`),
  listPhotoDates: (id) => request<string[]>('GET', `/projects/${p(id)}/photo-dates`),
  listPhotos: (id, q: PhotoQuery) => {
    const params = new URLSearchParams();
    if (q.date) params.set('date', q.date);
    if (q.stageId) params.set('stageId', q.stageId);
    const qs = params.toString();
    return request<Photo[]>('GET', `/projects/${p(id)}/photos${qs ? '?' + qs : ''}`);
  },
  listReports: (id) => request<ReportListItem[]>('GET', `/projects/${p(id)}/reports`),
  getReport: (id, date) => request<Report>('GET', `/projects/${p(id)}/reports/${p(date)}`),
  listInspections: (id) => request<Inspection[]>('GET', `/projects/${p(id)}/inspections`),
  listCameras: (id) => request<Camera[]>('GET', `/projects/${p(id)}/cameras`),
  getCameraStatus: (id, cam) => request<CameraStatus>('GET', `/projects/${p(id)}/cameras/${p(cam)}/status`),
  async createStreamSession(id, cam, quality = 'SUB') {
    const session = await request<LiveSession>('POST', `/projects/${p(id)}/cameras/${p(cam)}/stream-sessions`, { quality });
    return { kind: 'live', ...session } as StreamGrant;
  },
  // A keepalive call runs while the page is going away: no refresh-and-retry is possible then, so it is a single attempt.
  endStreamSession: (id, cam, sessionId, opts) =>
    request<void>('DELETE', `/projects/${p(id)}/cameras/${p(cam)}/stream-sessions/${p(sessionId)}`, undefined, !opts?.keepalive, opts?.keepalive === true),
  reportStreamEvent: (id, cam, sessionId, event) => request<void>('POST', `/projects/${p(id)}/cameras/${p(cam)}/stream-sessions/${p(sessionId)}/events`, event),
};

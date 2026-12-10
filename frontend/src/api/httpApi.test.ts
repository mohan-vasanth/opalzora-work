import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from './errors';
import { httpApi, setUnauthorizedListener } from './httpApi';

function jsonResponse(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}
const ok = (data: unknown) => jsonResponse(200, { success: true, data });
const fail = (status: number, code: string) => jsonResponse(status, { success: false, error: { code, message: code } });

const fetchMock = vi.fn();
const calls = () => fetchMock.mock.calls.map(([url, init]) => `${init.method} ${url}`);

function setCsrfCookie(value: string) {
  document.cookie = `XSRF-TOKEN=${value}; path=/`;
}
function clearCsrfCookie() {
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
}

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => {
  vi.unstubAllGlobals();
  setUnauthorizedListener(null);
  clearCsrfCookie();
});

describe('httpApi', () => {
  it('sends the CSRF token on state-changing requests and same-origin cookies', async () => {
    setCsrfCookie('csrf123');
    fetchMock.mockResolvedValue(ok({ id: 'u1' }));
    await httpApi.login('a@b.co', 'pw');
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/auth/login');
    expect(init.method).toBe('POST');
    expect(init.credentials).toBe('same-origin');
    expect(init.headers['X-XSRF-TOKEN']).toBe('csrf123');
    expect(JSON.parse(init.body)).toEqual({ email: 'a@b.co', password: 'pw' });
  });

  it('sends a username through the login contract and uses the CSRF-protected setup request', async () => {
    setCsrfCookie('csrf123');
    fetchMock.mockResolvedValueOnce(ok({ username: 'my.home' })).mockResolvedValueOnce(ok({ username: 'my.home' }));
    await httpApi.login('my.home', 'Example123');
    await httpApi.completeAccountSetup('my.home', 'Example123', 'Example123');
    expect(calls()).toEqual(['POST /api/auth/login', 'PUT /api/auth/account-setup']);
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ email: 'my.home', password: 'Example123' });
    const setup = fetchMock.mock.calls[1][1];
    expect(setup.credentials).toBe('same-origin');
    expect(setup.headers['X-XSRF-TOKEN']).toBe('csrf123');
    expect(JSON.parse(setup.body)).toEqual({ username: 'my.home', newPassword: 'Example123', confirmNewPassword: 'Example123' });
  });

  it('fetches a CSRF token first when the cookie is missing', async () => {
    fetchMock.mockImplementation(async (url: string) => {
      if (url === '/api/auth/csrf') {
        setCsrfCookie('fresh-token');
        return ok({ headerName: 'X-XSRF-TOKEN' });
      }
      return ok({ id: 'u1' });
    });
    await httpApi.login('a@b.co', 'pw');
    expect(calls()).toEqual(['GET /api/auth/csrf', 'POST /api/auth/login']);
    expect(fetchMock.mock.calls[1][1].headers['X-XSRF-TOKEN']).toBe('fresh-token');
  });

  it('re-fetches a stale CSRF token once and retries', async () => {
    setCsrfCookie('stale');
    let first = true;
    fetchMock.mockImplementation(async (url: string) => {
      if (url === '/api/auth/csrf') {
        setCsrfCookie('renewed');
        return ok({});
      }
      if (first) {
        first = false;
        return fail(403, 'CSRF_INVALID');
      }
      return ok(null);
    });
    await httpApi.logout();
    expect(calls()).toEqual(['POST /api/auth/logout', 'GET /api/auth/csrf', 'POST /api/auth/logout']);
    expect(fetchMock.mock.calls[2][1].headers['X-XSRF-TOKEN']).toBe('renewed');
  });

  it('does not send the CSRF header on GET', async () => {
    setCsrfCookie('csrf123');
    fetchMock.mockResolvedValue(ok([]));
    await httpApi.listProjects();
    expect(fetchMock.mock.calls[0][1].headers['X-XSRF-TOKEN']).toBeUndefined();
  });

  it('refreshes an expired session once and retries the request', async () => {
    setCsrfCookie('csrf');
    let expired = true;
    fetchMock.mockImplementation(async (url: string) => {
      if (url === '/api/auth/refresh') {
        expired = false;
        return ok({ id: 'u1' });
      }
      return expired ? fail(401, 'UNAUTHENTICATED') : ok([{ id: 'p1' }]);
    });
    await expect(httpApi.listProjects()).resolves.toEqual([{ id: 'p1' }]);
    expect(calls()).toEqual(['GET /api/projects', 'POST /api/auth/refresh', 'GET /api/projects']);
  });

  it('signals the end of the session when the refresh also fails', async () => {
    setCsrfCookie('csrf');
    const listener = vi.fn();
    setUnauthorizedListener(listener);
    fetchMock.mockResolvedValue(fail(401, 'UNAUTHENTICATED'));
    await expect(httpApi.listProjects()).rejects.toMatchObject({ code: 'UNAUTHENTICATED' });
    expect(listener).toHaveBeenCalledOnce();
    expect(calls()).toEqual(['GET /api/projects', 'POST /api/auth/refresh']);
  });

  it('me() tries the refresh cookie before reporting "signed out"', async () => {
    setCsrfCookie('csrf');
    fetchMock.mockResolvedValue(fail(401, 'UNAUTHENTICATED'));
    await expect(httpApi.me()).resolves.toBeNull();
    expect(calls()).toEqual(['GET /api/auth/me', 'POST /api/auth/refresh']);
  });

  it('never refreshes after a failed sign-in (keeps the error generic)', async () => {
    setCsrfCookie('csrf');
    fetchMock.mockResolvedValue(fail(401, 'INVALID_CREDENTIALS'));
    await expect(httpApi.login('a@b.co', 'bad')).rejects.toMatchObject({ code: 'INVALID_CREDENTIALS' });
    expect(calls()).toEqual(['POST /api/auth/login']);
  });

  it('maps the error envelope code (e.g. outside viewing hours, password change required)', async () => {
    fetchMock.mockResolvedValueOnce(fail(403, 'OUTSIDE_VIEWING_HOURS'));
    const err = await httpApi.createStreamSession('p1', 'c1').catch((e) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect(err.code).toBe('OUTSIDE_VIEWING_HOURS');
    expect(err.status).toBe(403);
    fetchMock.mockResolvedValueOnce(fail(403, 'PASSWORD_CHANGE_REQUIRED'));
    await expect(httpApi.listProjects()).rejects.toMatchObject({ code: 'PASSWORD_CHANGE_REQUIRED' });
  });

  it('stream sessions: asks for a session with a POST and returns it marked as a live grant', async () => {
    setCsrfCookie('csrf');
    const session = { sessionId: 's1', quality: 'SUB', path: 'abc-sub', whepUrl: 'https://m/abc-sub/whep', hlsUrl: 'https://m/abc-sub/index.m3u8', token: 'tok', iceServers: [], tokenExpiresAt: 'x', sessionEndsAt: 'y', isTestSource: false };
    fetchMock.mockResolvedValue(ok(session));
    const grant = await httpApi.createStreamSession('p 1', 'c/1');
    expect(calls()).toEqual(['POST /api/projects/p%201/cameras/c%2F1/stream-sessions']);
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ quality: 'SUB' });
    expect(grant).toEqual({ kind: 'live', ...session });
  });

  it('stream sessions: ending and reporting use the session routes and the CSRF header, and accept the standard envelope', async () => {
    setCsrfCookie('csrf');
    fetchMock.mockImplementation(async () => ok(null)); // a fresh response each time: a body can be read once
    await httpApi.endStreamSession('p1', 'c1', 's1');
    await httpApi.reportStreamEvent('p1', 'c1', 's1', { outcome: 'STARTED', protocol: 'WEBRTC', startupMs: 700 });
    expect(calls()).toEqual(['DELETE /api/projects/p1/cameras/c1/stream-sessions/s1', 'POST /api/projects/p1/cameras/c1/stream-sessions/s1/events']);
    expect(fetchMock.mock.calls.every(([, init]) => init.headers['X-XSRF-TOKEN'] === 'csrf')).toBe(true);
    expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({ outcome: 'STARTED', protocol: 'WEBRTC', startupMs: 700 });
  });

  it('stream sessions: a keepalive end sends fetch keepalive with the CSRF header, in a single attempt', async () => {
    setCsrfCookie('csrf');
    fetchMock.mockImplementation(async () => ok(null));
    await httpApi.endStreamSession('p1', 'c1', 's1', { keepalive: true });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/projects/p1/cameras/c1/stream-sessions/s1');
    expect(init.method).toBe('DELETE');
    expect(init.keepalive).toBe(true);
    expect(init.credentials).toBe('same-origin');
    expect(init.headers['X-XSRF-TOKEN']).toBe('csrf');
  });

  it('stream sessions: a keepalive end is never retried or refreshed (the page is going away), and its failure is reported to the caller', async () => {
    setCsrfCookie('csrf');
    fetchMock.mockImplementation(async () => fail(403, 'CSRF_INVALID'));
    await expect(httpApi.endStreamSession('p1', 'c1', 's1', { keepalive: true })).rejects.toMatchObject({ code: 'CSRF_INVALID' });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    fetchMock.mockReset();
    fetchMock.mockImplementation(async () => fail(401, 'UNAUTHENTICATED'));
    await expect(httpApi.endStreamSession('p1', 'c1', 's1', { keepalive: true })).rejects.toBeInstanceOf(ApiError);
    expect(calls()).toEqual(['DELETE /api/projects/p1/cameras/c1/stream-sessions/s1']);
  });

  it('keepalive is never set on any other call, and an ordinary end still refreshes and retries as before', async () => {
    setCsrfCookie('csrf');
    fetchMock.mockImplementation(async () => ok(null));
    await httpApi.endStreamSession('p1', 'c1', 's1');
    await httpApi.endStreamSession('p1', 'c1', 's1', {});
    await httpApi.reportStreamEvent('p1', 'c1', 's1', { outcome: 'STARTED', protocol: 'HLS' });
    expect(fetchMock.mock.calls.every(([, init]) => init.keepalive === undefined)).toBe(true);

    fetchMock.mockReset();
    let first = true;
    fetchMock.mockImplementation(async (url: string) => {
      if (url === '/api/auth/refresh') return ok({ id: 'u1' });
      if (first) {
        first = false;
        return fail(401, 'UNAUTHENTICATED');
      }
      return ok(null);
    });
    await httpApi.endStreamSession('p1', 'c1', 's1');
    expect(calls()).toEqual(['DELETE /api/projects/p1/cameras/c1/stream-sessions/s1', 'POST /api/auth/refresh', 'DELETE /api/projects/p1/cameras/c1/stream-sessions/s1']);
  });

  it('reports network failures as NETWORK', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
    await expect(httpApi.listProjects()).rejects.toMatchObject({ code: 'NETWORK' });
  });

  it('encodes ids so a crafted id cannot change the request path', async () => {
    fetchMock.mockResolvedValue(ok([]));
    await httpApi.listPhotos('../admin/customers', { date: '2026-12-02', stageId: 's1' });
    expect(fetchMock.mock.calls[0][0]).toBe('/api/projects/..%2Fadmin%2Fcustomers/photos?date=2026-12-02&stageId=s1');
  });

  it('never sends unknown server error codes through to the UI', async () => {
    fetchMock.mockResolvedValue(jsonResponse(500, { success: false, error: { code: 'SQL_GRAMMAR_ERROR', message: 'relation x' } }));
    await expect(httpApi.listProjects()).rejects.toMatchObject({ code: 'SERVER' });
  });
});

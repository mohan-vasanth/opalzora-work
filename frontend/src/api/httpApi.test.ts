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
    const err = await httpApi.getStream('p1', 'c1').catch((e) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect(err.code).toBe('OUTSIDE_VIEWING_HOURS');
    expect(err.status).toBe(403);
    fetchMock.mockResolvedValueOnce(fail(403, 'PASSWORD_CHANGE_REQUIRED'));
    await expect(httpApi.listProjects()).rejects.toMatchObject({ code: 'PASSWORD_CHANGE_REQUIRED' });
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

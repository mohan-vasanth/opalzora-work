/** Error codes the backend returns in its error envelope (plus client-side network failures). */
export type ApiErrorCode =
  | 'UNAUTHENTICATED'
  | 'FORBIDDEN'
  | 'NOT_FOUND'
  | 'VALIDATION_FAILED'
  | 'CONFLICT'
  | 'RATE_LIMITED'
  | 'INVALID_CREDENTIALS'
  | 'ACCOUNT_INACTIVE'
  | 'OUTSIDE_VIEWING_HOURS'
  | 'CAMERA_UNAVAILABLE'
  | 'PASSWORD_CHANGE_REQUIRED'
  | 'CSRF_INVALID'
  | 'SERVICE_UNAVAILABLE'
  | 'METHOD_NOT_ALLOWED'
  | 'NETWORK'
  | 'SERVER';

export class ApiError extends Error {
  readonly code: ApiErrorCode;
  readonly status: number;
  readonly fieldErrors: Record<string, string>;

  constructor(code: ApiErrorCode, message: string, status = 0, fieldErrors: Record<string, string> = {}) {
    super(message);
    this.name = 'ApiError';
    this.code = code;
    this.status = status;
    this.fieldErrors = fieldErrors;
  }
}

export function isApiError(e: unknown, code?: ApiErrorCode): e is ApiError {
  return e instanceof ApiError && (code === undefined || e.code === code);
}

/** Message safe to show customers; never echoes server internals. */
export function friendlyMessage(e: unknown): string {
  if (!(e instanceof ApiError)) return 'Something went wrong. Please try again.';
  switch (e.code) {
    case 'NETWORK':
      return 'Unable to reach Opalzora Live View. Check your internet connection and try again.';
    case 'INVALID_CREDENTIALS':
      return 'The email, username or password is incorrect.';
    case 'ACCOUNT_INACTIVE':
      return 'Your account is not active. Please contact Opalzora.';
    case 'RATE_LIMITED':
      return 'Too many attempts. Please wait a minute and try again.';
    case 'UNAUTHENTICATED':
      return 'Your session has ended. Please sign in again.';
    case 'NOT_FOUND':
      return 'This information is not available.';
    case 'OUTSIDE_VIEWING_HOURS':
      return 'Live view is available only during the agreed viewing hours.';
    case 'SERVICE_UNAVAILABLE':
      return 'Opalzora Live View is temporarily unavailable. Please try again in a few minutes.';
    case 'PASSWORD_CHANGE_REQUIRED':
      return 'Please change your temporary password to continue.';
    case 'CSRF_INVALID':
      return 'Your session security check failed. Please refresh the page and try again.';
    case 'VALIDATION_FAILED':
    case 'CONFLICT':
      return e.message;
    default:
      return 'Something went wrong. Please try again.';
  }
}

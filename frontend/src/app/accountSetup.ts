import type { User } from '../api/types';

export const ACCOUNT_SETUP_PATH = '/account/setup';

export function pendingAccountPath(user: User) {
  if (user.mustCompleteAccountSetup) return ACCOUNT_SETUP_PATH;
  return user.mustChangePassword ? '/account/password' : null;
}

export function validUsername(username: string) {
  return /^[a-z0-9][a-z0-9._-]{1,30}[a-z0-9]$/i.test(username.trim());
}

export function newPasswordError(password: string) {
  if (password.length < 10) return 'Use at least 10 characters.';
  if (new TextEncoder().encode(password).length > 72) return 'Use at most 72 UTF-8 bytes.';
  if (!/\p{L}/u.test(password) || !/\p{Nd}/u.test(password)) return 'Use both letters and numbers.';
  if (password !== password.trim()) return 'Do not start or end the password with spaces.';
  return undefined;
}

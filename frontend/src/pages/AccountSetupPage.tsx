import { useState, type FormEvent } from 'react';
import { Navigate } from 'react-router-dom';
import { ApiError, friendlyMessage } from '../api/errors';
import { newPasswordError, validUsername } from '../app/accountSetup';
import { useAuth } from '../app/AuthContext';
import { Tag } from '../components/ui';

type SetupErrors = Partial<Record<'username' | 'newPassword' | 'confirmNewPassword', string>>;

const USERNAME_HINT = 'Use 3 to 32 letters, numbers, dots, underscores or hyphens. Start and end with a letter or number.';

export function AccountSetupPage() {
  const { state, completeAccountSetup } = useAuth();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [busy, setBusy] = useState(false);
  const [errors, setErrors] = useState<SetupErrors>({});
  const [general, setGeneral] = useState<string | null>(null);

  if (state.status !== 'authenticated') return null;
  if (!state.user.mustCompleteAccountSetup) return <Navigate to={state.user.role === 'ADMIN' ? '/admin' : '/'} replace />;

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (busy) return;
    const local = {
      username: validUsername(username) ? undefined : USERNAME_HINT,
      newPassword: newPasswordError(password),
      confirmNewPassword: !confirm || confirm !== password ? 'The new passwords must match.' : undefined,
    };
    setErrors(local);
    setGeneral(null);
    if (Object.values(local).some(Boolean)) return;

    setBusy(true);
    try {
      await completeAccountSetup(username.trim(), password, confirm);
      setPassword('');
      setConfirm('');
    } catch (error) {
      if (error instanceof ApiError) {
        const { username, newPassword, confirmNewPassword } = error.fieldErrors;
        if (username || newPassword || confirmNewPassword) {
          setErrors({ username, newPassword, confirmNewPassword });
          return;
        }
        if (error.code === 'SERVICE_UNAVAILABLE' || error.code === 'NETWORK') {
          setGeneral('Setup could not be confirmed. Retry with the same username and new password. If you need to sign in again, try your new username and password. If setup is still pending, use your registered email and temporary password to resume.');
          return;
        }
        if (error.code === 'VALIDATION_FAILED' || error.code === 'CONFLICT') {
          setGeneral('Check your username and password and try again.');
          return;
        }
      }
      setGeneral(friendlyMessage(error));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="wrap auth" data-view="account-setup">
      <div className="auth-grid">
        <div>
          <div className="kick">LIVE VIEW</div>
          <h1 className="h1">First-Time Account Setup</h1>
          <p className="lead">Choose the username and password you’ll use to sign in. Your registered email stays on your account.</p>
        </div>
        <form className="form" onSubmit={submit} noValidate aria-labelledby="setup-title">
          <Tag id="setup-title">SET UP ACCOUNT</Tag>
          {general && <div className="alert bad" role="alert">{general}</div>}
          <div className="field">
            <label htmlFor="setup-username">New Username</label>
            <div className="in">
              <input id="setup-username" value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="username" autoCapitalize="none" spellCheck={false} aria-invalid={!!errors.username} aria-describedby={errors.username ? 'setup-username-error' : 'setup-username-hint'} />
            </div>
            {errors.username
              ? <span id="setup-username-error" className="err" role="alert">{errors.username}</span>
              : <span id="setup-username-hint" className="help">{USERNAME_HINT}</span>}
          </div>
          <div className="field">
            <label htmlFor="setup-password">New Password</label>
            <div className="in">
              <input id="setup-password" type="password" value={password} onChange={(event) => setPassword(event.target.value)} autoComplete="new-password" aria-invalid={!!errors.newPassword} aria-describedby={errors.newPassword ? 'setup-password-error' : 'setup-password-hint'} />
            </div>
            {errors.newPassword
              ? <span id="setup-password-error" className="err" role="alert">{errors.newPassword}</span>
              : <span id="setup-password-hint" className="help">Use at least 10 characters, with letters and numbers.</span>}
          </div>
          <div className="field">
            <label htmlFor="setup-confirm">Confirm New Password</label>
            <div className="in">
              <input id="setup-confirm" type="password" value={confirm} onChange={(event) => setConfirm(event.target.value)} autoComplete="new-password" aria-invalid={!!errors.confirmNewPassword} aria-describedby={errors.confirmNewPassword ? 'setup-confirm-error' : undefined} />
            </div>
            {errors.confirmNewPassword && <span id="setup-confirm-error" className="err" role="alert">{errors.confirmNewPassword}</span>}
          </div>
          <button className="btn" type="submit" disabled={busy}>{busy ? 'Saving…' : 'Complete account setup'}</button>
        </form>
      </div>
    </section>
  );
}

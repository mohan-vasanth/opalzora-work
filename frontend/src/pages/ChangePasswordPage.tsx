import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError, friendlyMessage } from '../api/errors';
import { useAuth } from '../app/AuthContext';
import { CheckItem, Icon, Tag } from '../components/ui';

/** Client-side guidance only; the backend and Supabase Auth enforce the real password policy. */
export function passwordRules(current: string, next: string, confirm: string) {
  return [
    { ok: next.length >= 10, text: 'At least 10 characters' },
    { ok: /[A-Za-z]/.test(next) && /\d/.test(next), text: 'Contains letters and numbers' },
    { ok: next.length > 0 && next !== current, text: 'Different from the current password' },
    { ok: next.length > 0 && next === confirm, text: 'Both new passwords match' },
  ];
}

export function ChangePasswordPage() {
  const { state, changePassword } = useAuth();
  const navigate = useNavigate();
  const forced = state.status === 'authenticated' && state.user.mustChangePassword;

  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [show, setShow] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [currentErr, setCurrentErr] = useState<string | null>(null);
  const [done, setDone] = useState(false);

  const rules = passwordRules(current, next, confirm);
  const valid = current.length > 0 && rules.every((r) => r.ok);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!valid) {
      setError('Please meet all the password requirements below.');
      return;
    }
    setBusy(true);
    setError(null);
    setCurrentErr(null);
    try {
      const updated = await changePassword(current, next);
      setDone(true);
      setCurrent('');
      setNext('');
      setConfirm('');
      window.setTimeout(() => navigate(updated.role === 'ADMIN' ? '/admin' : '/', { replace: true }), 1200);
    } catch (err) {
      if (err instanceof ApiError && err.fieldErrors.currentPassword) setCurrentErr(err.fieldErrors.currentPassword);
      else setError(friendlyMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const type = show ? 'text' : 'password';
  return (
    <section className="wrap auth" data-view="password">
      <div className="auth-grid">
        <div>
          <div className="kick">LIVE VIEW</div>
          <h1 className="h1">{forced ? 'Set your password' : 'Change password'}</h1>
          <p className="lead">
            {forced
              ? 'For your security, please replace the temporary password Opalzora gave you before continuing.'
              : 'Choose a new password for your Opalzora Live View account.'}
          </p>
          {!forced && (
            <Link className="backlink" to="/">
              <Icon name="arrow" /> Back to Live View
            </Link>
          )}
        </div>
        <form className="form" onSubmit={submit} noValidate aria-labelledby="pw-title">
          <Tag id="pw-title">{forced ? 'NEW PASSWORD' : 'CHANGE PASSWORD'}</Tag>
          {error && (
            <div className="alert bad" role="alert">
              <Icon name="x" />
              <span>{error}</span>
            </div>
          )}
          {done && (
            <div className="alert good" role="status">
              <Icon name="check" />
              <span>Password updated. Taking you to Live View…</span>
            </div>
          )}
          <div className="field">
            <label htmlFor="current">{forced ? 'Temporary password' : 'Current password'}</label>
            <div className="in">
              <input id="current" type={type} autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} aria-invalid={!!currentErr} aria-describedby={currentErr ? 'current-err' : undefined} />
            </div>
            {currentErr && (
              <span className="err" id="current-err">
                {currentErr}
              </span>
            )}
          </div>
          <div className="field">
            <label htmlFor="next">New password</label>
            <div className="in">
              <input id="next" type={type} autoComplete="new-password" value={next} onChange={(e) => setNext(e.target.value)} style={{ paddingRight: 72 }} aria-describedby="pw-rules" />
              <button type="button" className="show" onClick={() => setShow((s) => !s)} aria-pressed={show}>
                {show ? 'Hide' : 'Show'}
              </button>
            </div>
          </div>
          <div className="field">
            <label htmlFor="confirm">Confirm new password</label>
            <div className="in">
              <input id="confirm" type={type} autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} />
            </div>
          </div>
          <div className="pwrules" id="pw-rules" aria-live="polite">
            {rules.map((r) => (
              <CheckItem key={r.text} variant={r.ok ? 'done' : 'pending'}>
                {r.text}
              </CheckItem>
            ))}
          </div>
          <button className="btn" type="submit" disabled={busy || done}>
            {busy ? 'Saving…' : 'Save new password'}
          </button>
        </form>
      </div>
    </section>
  );
}

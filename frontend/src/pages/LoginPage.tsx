import { useState, type FormEvent } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { friendlyMessage } from '../api/errors';
import { useApi } from '../app/ApiContext';
import { useAuth } from '../app/AuthContext';
import { GoldBadge, TitleBlock } from '../components/Brand';
import { Icon, PageLoading, Tag } from '../components/ui';
import { COMPANY } from '../config';

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function LoginPage() {
  const api = useApi();
  const { state, login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const from = (location.state as { from?: string } | null)?.from ?? '/';

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [show, setShow] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [touched, setTouched] = useState(false);

  if (state.status === 'loading') return <PageLoading />;
  // An admin who did not ask for a specific page lands on the dashboard; customers are unaffected.
  const landing = (role: string) => (role === 'ADMIN' && from === '/' ? '/admin' : from);
  if (state.status === 'authenticated' && !busy) return <Navigate to={state.user.mustChangePassword ? '/account/password' : landing(state.user.role)} replace />;

  const emailErr = touched && !EMAIL_RE.test(email.trim()) ? 'Enter a valid email address.' : null;
  const passErr = touched && !password ? 'Enter your password.' : null;

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setTouched(true);
    if (!EMAIL_RE.test(email.trim()) || !password) return;
    setBusy(true);
    setError(null);
    try {
      const user = await login(email.trim(), password);
      navigate(user.mustChangePassword ? '/account/password' : landing(user.role), { replace: true });
    } catch (err) {
      setError(friendlyMessage(err));
      setPassword('');
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="wrap auth" data-view="login">
      <div className="auth-grid">
        <div>
          <TitleBlock tag="CUSTOMER LOGIN" />
          <GoldBadge />
          <p className="lead">Sign in to follow your home’s construction: live site camera, daily photographs, daily reports and stage-wise quality inspections.</p>
        </div>
        <form className="form" onSubmit={submit} noValidate aria-labelledby="signin-title">
          <Tag id="signin-title">SIGN IN</Tag>
          {error && (
            <div className="alert bad" role="alert">
              <Icon name="x" />
              <span>{error}</span>
            </div>
          )}
          <div className="field">
            <label htmlFor="email">Email</label>
            <div className="in">
              <input
                id="email"
                type="email"
                autoComplete="username"
                inputMode="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                aria-invalid={!!emailErr}
                aria-describedby={emailErr ? 'email-err' : undefined}
              />
            </div>
            {emailErr && (
              <span className="err" id="email-err">
                {emailErr}
              </span>
            )}
          </div>
          <div className="field">
            <label htmlFor="password">Password</label>
            <div className="in">
              <input
                id="password"
                type={show ? 'text' : 'password'}
                autoComplete="current-password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                aria-invalid={!!passErr}
                aria-describedby={passErr ? 'password-err' : undefined}
                style={{ paddingRight: 72 }}
              />
              <button type="button" className="show" onClick={() => setShow((s) => !s)} aria-pressed={show}>
                {show ? 'Hide' : 'Show'}
              </button>
            </div>
            {passErr && (
              <span className="err" id="password-err">
                {passErr}
              </span>
            )}
          </div>
          <button className="btn" type="submit" disabled={busy}>
            {busy ? 'Signing in…' : 'Sign in'} {!busy && <Icon name="arrow" />}
          </button>
          <p className="help">
            Forgot your password or need access? Please contact Opalzora on <b>{COMPANY.phone}</b>.
          </p>
          {import.meta.env.MODE === 'demo' && api.isDemo && (
            <div className="demo-hint">
              <b>Demo mode only.</b> Sample accounts (password <code>Demo@1234</code>):
              <br />
              <code>demo@opalzora.test</code> — one project
              <br />
              <code>multi@opalzora.test</code> — two projects
              <br />
              <code>new@opalzora.test</code> — must change password, no project
            </div>
          )}
        </form>
      </div>
    </section>
  );
}

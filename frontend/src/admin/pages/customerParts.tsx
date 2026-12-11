import { useState, type FormEvent } from 'react';
import { CheckItem, Icon } from '../../components/ui';
import { useAdminApi } from '../adminApi';
import { Field, formError } from '../ui/Controls';
import { useToast } from '../ui/Feedback';
import { Modal } from '../ui/Modal';
import type { Customer } from '../types';

/** The message shared with the customer. Built client-side only — the password never goes back to the server. */
export function buildWelcomeMessage({
  fullName,
  email,
  temporaryPassword,
  loginUrl,
}: {
  fullName: string;
  email: string;
  temporaryPassword: string;
  loginUrl: string;
}): string {
  return [
    `Hello ${fullName}, your OPALZORA Live View account is ready.`,
    '',
    `Email: ${email}`,
    `Temporary password: ${temporaryPassword}`,
    '',
    `Sign in here: ${loginUrl}`,
    '',
    'Please change your password the first time you sign in.',
  ].join('\n');
}

/** A wa.me link needs digits only (country code + number, no +, spaces or dashes). */
export function whatsAppDigits(phone: string): string {
  return phone.replace(/\D/g, '');
}

/** null when there is no phone number to share to. */
export function buildWhatsAppLink(phone: string, message: string): string | null {
  const digits = whatsAppDigits(phone);
  if (!digits) return null;
  return `https://wa.me/${digits}?text=${encodeURIComponent(message)}`;
}

/**
 * Client-side guidance only, mirroring the server's PasswordPolicy (backend/.../auth/PasswordPolicy.java):
 * the backend and Supabase Auth enforce the real rule. No "different from the current password" check here —
 * there is no current password yet at creation time.
 */
function temporaryPasswordRules(next: string) {
  return [
    { ok: next.length >= 10, text: 'At least 10 characters' },
    { ok: /[A-Za-z]/.test(next) && /\d/.test(next), text: 'Contains letters and numbers' },
    { ok: next.length > 0 && next === next.trim(), text: 'No leading or trailing spaces' },
  ];
}

/**
 * The generated reset password lives in the parent's React state and disappears when this dialog closes.
 */
export function TempPasswordDialog({
  name,
  email,
  password,
  onClose,
}: {
  name: string;
  email: string;
  password: string;
  onClose(): void;
}) {
  const toast = useToast();
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(password);
      setCopied(true);
    } catch {
      toast.info('Copy is not available here. Select the password and copy it manually.');
    }
  };
  return (
    <Modal
      title="Temporary password"
      onClose={onClose}
      closeOnBackdrop={false}
      footer={
        <button className="ad-btn" data-autofocus onClick={onClose}>
          I have saved it
        </button>
      }
    >
      <p style={{ lineHeight: 1.55 }}>
        Give this temporary password to <b>{name}</b> ({email}). <b>It is shown only once</b> and cannot be viewed again. The customer must
        change it at first sign-in.
      </p>
      <div className="ad-secret" data-testid="temp-password" style={{ margin: '14px 0' }}>
        {password}
      </div>
      <button className="ad-btn ghost" onClick={copy}>
        <Icon name="check" /> {copied ? 'Copied' : 'Copy password'}
      </button>
    </Modal>
  );
}

/**
 * Shown once, right after a customer is created. The temporary password is never read back from the server — it is
 * the exact value the admin just typed, held only in the parent's React state, and gone once this dialog closes.
 */
export function CredentialShareModal({
  fullName,
  email,
  phone,
  temporaryPassword,
  onClose,
}: {
  fullName: string;
  email: string;
  phone: string | null;
  temporaryPassword: string;
  onClose(): void;
}) {
  const toast = useToast();
  const [copiedEmail, setCopiedEmail] = useState(false);
  const [copiedPassword, setCopiedPassword] = useState(false);

  const copy = async (text: string, mark: (v: boolean) => void) => {
    try {
      await navigator.clipboard.writeText(text);
      mark(true);
    } catch {
      toast.info('Copy is not available here. Select the text and copy it manually.');
    }
  };

  const loginUrl = `${window.location.origin}/login`;
  const message = buildWelcomeMessage({ fullName, email, temporaryPassword, loginUrl });
  const whatsAppLink = phone ? buildWhatsAppLink(phone, message) : null;

  return (
    <Modal
      title="Customer created"
      onClose={onClose}
      closeOnBackdrop={false}
      footer={
        <button className="ad-btn" data-autofocus onClick={onClose}>
          Done
        </button>
      }
    >
      <p style={{ lineHeight: 1.55 }}>
        <b>{fullName}</b>’s account is ready. <b>The temporary password is shown only once</b> and cannot be viewed again. They
        must change it at first sign-in.
      </p>
      <dl className="ad-dl" style={{ margin: '14px 0' }}>
        <div>
          <dt>Email</dt>
          <dd>{email}</dd>
        </div>
      </dl>
      <div className="ad-secret" data-testid="created-temp-password" style={{ margin: '0 0 14px' }}>
        {temporaryPassword}
      </div>
      <div className="ad-actions">
        <button className="ad-btn ghost" onClick={() => void copy(email, setCopiedEmail)}>
          <Icon name="check" /> {copiedEmail ? 'Copied' : 'Copy email'}
        </button>
        <button className="ad-btn ghost" onClick={() => void copy(temporaryPassword, setCopiedPassword)}>
          <Icon name="check" /> {copiedPassword ? 'Copied' : 'Copy password'}
        </button>
        {whatsAppLink ? (
          <a className="ad-btn ghost" href={whatsAppLink} target="_blank" rel="noreferrer">
            <Icon name="chat" /> Share via WhatsApp
          </a>
        ) : (
          <span className="ad-hint">Add a phone number to share this over WhatsApp.</span>
        )}
      </div>
    </Modal>
  );
}

/** Create (no `customer`) or edit a customer. The sign-in email cannot be changed after creation. */
export function CustomerFormModal({
  customer,
  onClose,
  onSaved,
}: {
  customer?: Customer;
  onClose(): void;
  onSaved(customer: Customer): void;
}) {
  const api = useAdminApi();
  const [fullName, setFullName] = useState(customer?.fullName ?? '');
  const [email, setEmail] = useState(customer?.email ?? '');
  const [phone, setPhone] = useState(customer?.phone ?? '');
  const [temporaryPassword, setTemporaryPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [busy, setBusy] = useState(false);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [general, setGeneral] = useState<string | null>(null);
  const [created, setCreated] = useState<Customer | null>(null);

  const passwordRuleList = temporaryPasswordRules(temporaryPassword);
  const passwordType = showPassword ? 'text' : 'password';

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const local: Record<string, string> = {};
    if (!fullName.trim()) local.fullName = "Enter the customer's name.";
    if (!customer && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) local.email = 'Enter a valid email address.';
    if (phone.trim() && !/^[0-9+ ]{6,20}$/.test(phone.trim())) local.phone = 'Use 6 to 20 digits, spaces or +.';
    if (!customer && !passwordRuleList.every((r) => r.ok)) {
      local.temporaryPassword = 'Use at least 10 characters, with letters and numbers, and no leading or trailing spaces.';
    }
    setFields(local);
    setGeneral(null);
    if (Object.keys(local).length) return;
    setBusy(true);
    try {
      if (customer) {
        const updated = await api.updateCustomer(customer.id, { fullName: fullName.trim(), phone: phone.trim() || null });
        onSaved(updated);
      } else {
        const result = await api.createCustomer({
          fullName: fullName.trim(),
          email: email.trim(),
          phone: phone.trim() || null,
          temporaryPassword,
        });
        setCreated(result); // show the credentials once, instead of closing straight away
      }
    } catch (err) {
      const f = formError(err);
      setFields(f.fields);
      setGeneral(!customer && f.fields.confirmTemporaryPassword
        ? 'The server is running an older version. Update the server to match this app before creating customers.'
        : f.general);
    } finally {
      setBusy(false);
    }
  };

  if (created) {
    return (
      <CredentialShareModal
        fullName={created.fullName}
        email={created.email}
        phone={created.phone}
        temporaryPassword={temporaryPassword}
        onClose={() => {
          setTemporaryPassword(''); // cleared from state the moment the admin is done with it
          onSaved(created);
          onClose();
        }}
      />
    );
  }

  return (
    <Modal
      title={customer ? 'Edit customer' : 'New customer'}
      onClose={onClose}
      footer={
        <>
          <button type="button" className="ad-btn ghost" onClick={onClose}>
            Cancel
          </button>
          <button type="submit" form="customer-form" className="ad-btn" disabled={busy}>
            {busy ? 'Saving…' : customer ? 'Save changes' : 'Create customer'}
          </button>
        </>
      }
    >
      <form id="customer-form" className="ad-form" onSubmit={submit} noValidate>
        {general && (
          <div className="alert bad full" role="alert">
            <Icon name="x" />
            <span>{general}</span>
          </div>
        )}
        <Field label="Full name" error={fields.fullName} className="full">
          {(p) => <input className="ad-in" {...p} data-autofocus value={fullName} onChange={(e) => setFullName(e.target.value)} maxLength={120} autoComplete="off" />}
        </Field>
        <Field label="Email (sign-in)" error={fields.email} hint={customer ? 'The sign-in email cannot be changed.' : undefined} className="full">
          {(p) => <input className="ad-in" {...p} type="email" value={email} onChange={(e) => setEmail(e.target.value)} disabled={!!customer} autoComplete="off" />}
        </Field>
        <Field label="Phone (optional)" error={fields.phone} className="full">
          {(p) => <input className="ad-in" {...p} type="tel" value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="98765 43210" autoComplete="off" />}
        </Field>
        {!customer && (
          <>
            <Field label="Temporary password" error={fields.temporaryPassword} className="full">
              {(p) => (
                <div className="ad-pw-wrap">
                  <input
                    className="ad-in"
                    {...p}
                    type={passwordType}
                    value={temporaryPassword}
                    onChange={(e) => setTemporaryPassword(e.target.value)}
                    autoComplete="new-password"
                  />
                  <button type="button" className="ad-pw-toggle" onClick={() => setShowPassword((s) => !s)} aria-pressed={showPassword}>
                    {showPassword ? 'Hide' : 'Show'}
                  </button>
                </div>
              )}
            </Field>
            <div className="pwrules full" aria-live="polite">
              {passwordRuleList.map((r) => (
                <CheckItem key={r.text} variant={r.ok ? 'done' : 'pending'}>
                  {r.text}
                </CheckItem>
              ))}
            </div>
            <p className="ad-hint full">
              Share the temporary password through your approved secure process. The customer will choose their own username and password at first sign-in.
            </p>
          </>
        )}
      </form>
    </Modal>
  );
}

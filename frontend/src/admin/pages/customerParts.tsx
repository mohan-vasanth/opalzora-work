import { useState, type FormEvent } from 'react';
import { CheckItem, Icon } from '../../components/ui';
import { useAdminApi } from '../adminApi';
import { Field, formError } from '../ui/Controls';
import { useToast } from '../ui/Feedback';
import { Modal } from '../ui/Modal';
import type { Customer } from '../types';

/**
 * Client-side guidance only, mirroring the server's PasswordPolicy (backend/.../auth/PasswordPolicy.java):
 * the backend and Supabase Auth enforce the real rule. No "different from the current password" check here —
 * there is no current password yet at creation time.
 */
export function temporaryPasswordRules(next: string, confirm: string) {
  return [
    { ok: next.length >= 10, text: 'At least 10 characters' },
    { ok: /[A-Za-z]/.test(next) && /\d/.test(next), text: 'Contains letters and numbers' },
    { ok: next.length > 0 && next === next.trim(), text: 'No leading or trailing spaces' },
    { ok: next.length > 0 && next === confirm, text: 'Both entries match' },
  ];
}

/**
 * A one-time reminder of the sign-in credentials to hand to the customer. For a newly created customer this is the
 * password the admin just typed into the form (shown back as a convenience, not re-read from anywhere); for a
 * password reset it is the system-generated one. Either way the value lives only in the parent's React state: it is
 * never written to localStorage, sessionStorage, the URL or the console, and it disappears when this dialog closes.
 */
export function TempPasswordDialog({
  name,
  email,
  password,
  generated = false,
  onClose,
}: {
  name: string;
  email: string;
  password: string;
  generated?: boolean;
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
        {generated ? '' : ' This is the password you just set.'}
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

/** Create (no `customer`) or edit a customer. The sign-in email cannot be changed after creation. */
export function CustomerFormModal({
  customer,
  onClose,
  onSaved,
}: {
  customer?: Customer;
  onClose(): void;
  onSaved(result: { customer: Customer; temporaryPassword?: string }): void;
}) {
  const api = useAdminApi();
  const [fullName, setFullName] = useState(customer?.fullName ?? '');
  const [email, setEmail] = useState(customer?.email ?? '');
  const [phone, setPhone] = useState(customer?.phone ?? '');
  const [temporaryPassword, setTemporaryPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [busy, setBusy] = useState(false);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [general, setGeneral] = useState<string | null>(null);

  const passwordRuleList = temporaryPasswordRules(temporaryPassword, confirmPassword);
  const passwordType = showPassword ? 'text' : 'password';

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const local: Record<string, string> = {};
    if (!fullName.trim()) local.fullName = "Enter the customer's name.";
    if (!customer && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) local.email = 'Enter a valid email address.';
    if (phone.trim() && !/^[0-9+ ]{6,20}$/.test(phone.trim())) local.phone = 'Use 6 to 20 digits, spaces or +.';
    if (!customer) {
      if (!passwordRuleList.every((r) => r.ok)) {
        if (temporaryPassword.length < 10 || !/[A-Za-z]/.test(temporaryPassword) || !/\d/.test(temporaryPassword) || temporaryPassword !== temporaryPassword.trim()) {
          local.temporaryPassword = 'Use at least 10 characters, with letters and numbers, and no leading or trailing spaces.';
        }
        if (temporaryPassword !== confirmPassword) local.confirmTemporaryPassword = 'Passwords do not match.';
      }
    }
    setFields(local);
    setGeneral(null);
    if (Object.keys(local).length) return;
    setBusy(true);
    try {
      if (customer) {
        const updated = await api.updateCustomer(customer.id, { fullName: fullName.trim(), phone: phone.trim() || null });
        onSaved({ customer: updated });
      } else {
        const created = await api.createCustomer({
          fullName: fullName.trim(),
          email: email.trim(),
          phone: phone.trim() || null,
          temporaryPassword,
          confirmTemporaryPassword: confirmPassword,
        });
        onSaved({ customer: created.customer, temporaryPassword: created.temporaryPassword });
      }
    } catch (err) {
      const f = formError(err);
      setFields(f.fields);
      setGeneral(f.general);
    } finally {
      setBusy(false);
    }
  };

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
            <Field label="Confirm temporary password" error={fields.confirmTemporaryPassword} className="full">
              {(p) => (
                <div className="ad-pw-wrap">
                  <input
                    className="ad-in"
                    {...p}
                    type={passwordType}
                    value={confirmPassword}
                    onChange={(e) => setConfirmPassword(e.target.value)}
                    autoComplete="new-password"
                  />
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
              Give this password to the customer yourself. They must sign in with it and will be required to set their own password immediately.
            </p>
          </>
        )}
      </form>
    </Modal>
  );
}

import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { friendlyMessage, isApiError } from '../../api/errors';
import { ErrorState, Icon } from '../../components/ui';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { ProgressMeter, Skeleton, StatusBadge } from '../ui/Controls';
import { useConfirm, useToast } from '../ui/Feedback';
import { CustomerFormModal, TempPasswordDialog } from './customerParts';

export function CustomerDetailPage() {
  const { id = '' } = useParams();
  const api = useAdminApi();
  const toast = useToast();
  const confirm = useConfirm();
  const customer = useAsync(() => api.getCustomer(id), [api, id], { keepPrevious: true });
  const projects = useAsync(() => api.listProjects({ customerId: id, size: 100 }), [api, id], { keepPrevious: true });
  const [editing, setEditing] = useState(false);
  const [reveal, setReveal] = useState<{ name: string; email: string; password: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const c = customer.data;

  if (customer.status === 'loading') return <Skeleton rows={6} tall />;
  if (customer.status === 'error') {
    return isApiError(customer.error, 'NOT_FOUND') ? (
      <div className="ad-empty">
        <b>Customer not found</b>
        <Link className="ad-link" to="/admin/customers">Back to customers</Link>
      </div>
    ) : (
      <ErrorState error={customer.error} onRetry={customer.reload} />
    );
  }
  if (!c) return null;

  const toggleActive = async () => {
    const deactivate = c.active;
    const ok = await confirm({
      title: deactivate ? 'Deactivate this customer?' : 'Reactivate this customer?',
      message: deactivate ? (
        <>
          <b>{c.fullName}</b> will be signed out everywhere immediately and will not be able to sign in until you reactivate the account.
        </>
      ) : (
        <>
          <b>{c.fullName}</b> will be able to sign in again. Their earlier sessions stay closed, so they sign in fresh.
        </>
      ),
      confirmLabel: deactivate ? 'Deactivate' : 'Reactivate',
      danger: deactivate,
    });
    if (!ok) return;
    setBusy(true);
    try {
      const r = await api.setCustomerActive(c.id, !c.active);
      if (deactivate && !r.providerSynced) {
        toast.info('Deactivated here, but the sign-in service could not be told. Sign-in is blocked by this app anyway.');
      } else {
        toast.success(deactivate ? 'Customer deactivated.' : 'Customer reactivated.');
      }
      customer.reload();
    } catch (e) {
      toast.error(friendlyMessage(e));
    } finally {
      setBusy(false);
    }
  };

  const resetPassword = async () => {
    const ok = await confirm({
      title: 'Reset this customer’s password?',
      message: (
        <>
          A new temporary password will be created for <b>{c.fullName}</b>. Their current password stops working, they are signed out
          everywhere, and they must choose a new password at next sign-in.
        </>
      ),
      confirmLabel: 'Reset password',
      danger: true,
    });
    if (!ok) return;
    setBusy(true);
    try {
      const r = await api.resetCustomerPassword(c.id);
      setReveal({ name: c.fullName, email: c.email, password: r.temporaryPassword });
      customer.reload();
    } catch (e) {
      toast.error(friendlyMessage(e));
    } finally {
      setBusy(false);
    }
  };

  const owned = projects.data?.items ?? [];
  return (
    <>
      <PageHeader
        crumb={<Link to="/admin/customers">Customers</Link>}
        title={c.fullName}
        lead={c.email}
        actions={
          <>
            <Link className="ad-btn ghost" to={`/admin/onboarding/${c.id}`}>
              <Icon name="check" /> Guided setup
            </Link>
            <button className="ad-btn ghost" onClick={() => setEditing(true)}>
              Edit
            </button>
            <button className="ad-btn ghost" onClick={resetPassword} disabled={busy}>
              Reset password
            </button>
            <button className={c.active ? 'ad-btn danger' : 'ad-btn'} onClick={toggleActive} disabled={busy}>
              {c.active ? 'Deactivate' : 'Reactivate'}
            </button>
          </>
        }
      />

      <section className="ad-card" aria-label="Customer details">
        <dl className="ad-dl">
          <div><dt>Status</dt><dd><StatusBadge status={c.active ? 'ACTIVE_CUSTOMER' : 'INACTIVE_CUSTOMER'} /></dd></div>
          <div><dt>Phone</dt><dd>{c.phone ?? '—'}</dd></div>
          <div><dt>Password</dt><dd>{c.mustChangePassword ? 'Temporary — not changed yet' : 'Chosen by the customer'}</dd></div>
          <div><dt>Projects</dt><dd>{c.projectCount}</dd></div>
          <div><dt>Created</dt><dd>{new Date(c.createdAt).toLocaleDateString('en-IN', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'Asia/Kolkata' })}</dd></div>
        </dl>
      </section>

      <section className="ad-card" style={{ marginTop: 18 }} aria-labelledby="proj-h">
        <div className="ad-card-h">
          <h2 id="proj-h">Projects</h2>
          <Link className="ad-btn ghost sm" to="/admin/projects?new=1">
            <Icon name="building" /> New project
          </Link>
        </div>
        {projects.status === 'loading' && <Skeleton rows={3} />}
        {projects.status === 'error' && <ErrorState error={projects.error} onRetry={projects.reload} />}
        {projects.status === 'success' && owned.length === 0 && <div className="ad-empty"><b>No projects assigned</b>Create a project and assign it to this customer.</div>}
        {owned.length > 0 && (
          <ul className="ad-list">
            {owned.map((p) => (
              <li key={p.id}>
                <div className="grow">
                  <Link className="ad-row-btn" to={`/admin/projects/${p.id}`}>{p.projectName}</Link>
                  <small>{p.projectLocation}</small>
                </div>
                <StatusBadge status={p.status} />
                <div style={{ width: 130 }}><ProgressMeter value={p.progressPercentage} /></div>
              </li>
            ))}
          </ul>
        )}
      </section>

      {editing && (
        <CustomerFormModal
          customer={c}
          onClose={() => setEditing(false)}
          onSaved={() => {
            setEditing(false);
            toast.success('Customer updated.');
            customer.reload();
          }}
        />
      )}
      {reveal && <TempPasswordDialog {...reveal} onClose={() => setReveal(null)} />}
    </>
  );
}

import { useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { ErrorState, Icon } from '../../components/ui';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { Field, Pager, Skeleton, StatusBadge, useDebounced } from '../ui/Controls';
import { useToast } from '../ui/Feedback';
import { CustomerFormModal, TempPasswordDialog } from './customerParts';

const PAGE_SIZE = 20;

export function CustomersPage() {
  const api = useAdminApi();
  const toast = useToast();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [search, setSearch] = useState('');
  const q = useDebounced(search.trim());
  const [page, setPage] = useState(0);
  const [reveal, setReveal] = useState<{ name: string; email: string; password: string } | null>(null);
  const creating = params.get('new') === '1';

  const list = useAsync(() => api.listCustomers({ q: q || undefined, page, size: PAGE_SIZE }), [api, q, page], { keepPrevious: true });
  const items = list.data?.items ?? [];

  const closeForm = () => setParams({}, { replace: true });

  return (
    <>
      <PageHeader
        title="Customers"
        lead="Create accounts for home owners, and manage who can sign in."
        actions={
          <button className="ad-btn" onClick={() => setParams({ new: '1' }, { replace: true })}>
            <Icon name="users" /> New customer
          </button>
        }
      />

      <div className="ad-filters">
        <Field label="Search by name or email">
          {(p) => (
            <input className="ad-in" {...p} type="search" value={search} placeholder="Type to search…" onChange={(e) => { setSearch(e.target.value); setPage(0); }} />
          )}
        </Field>
      </div>

      {list.status === 'loading' && <Skeleton rows={6} tall />}
      {list.status === 'error' && <ErrorState error={list.error} onRetry={list.reload} />}
      {list.status === 'success' && items.length === 0 && (
        <div className="ad-empty">
          <b>{q ? 'No customers match your search' : 'No customers yet'}</b>
          {q ? 'Try a different name or email.' : 'Create the first customer account to get started.'}
        </div>
      )}
      {list.status === 'success' && items.length > 0 && (
        <>
          <div className="ad-table-wrap">
            <table className="ad-table" aria-label="Customers">
              <thead>
                <tr>
                  <th>Customer</th>
                  <th>Phone</th>
                  <th>Status</th>
                  <th className="num">Projects</th>
                  <th>Created</th>
                </tr>
              </thead>
              <tbody>
                {items.map((c) => (
                  <tr key={c.id}>
                    <td>
                      <Link className="ad-row-btn" to={`/admin/customers/${c.id}`}>
                        {c.fullName}
                      </Link>
                      <span className="ad-sub">{c.email}</span>
                    </td>
                    <td>{c.phone ?? '—'}</td>
                    <td>
                      <StatusBadge status={c.active ? 'ACTIVE_CUSTOMER' : 'INACTIVE_CUSTOMER'} />
                      {c.mustChangePassword && <span className="ad-sub">Password not changed yet</span>}
                    </td>
                    <td className="num">{c.projectCount}</td>
                    <td>{new Date(c.createdAt).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'Asia/Kolkata' })}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pager page={page} size={PAGE_SIZE} total={list.data?.total ?? 0} onPage={setPage} />
        </>
      )}

      {creating && (
        <CustomerFormModal
          onClose={closeForm}
          onSaved={({ customer, temporaryPassword }) => {
            closeForm();
            toast.success(`Customer ${customer.fullName} created.`);
            if (temporaryPassword) setReveal({ name: customer.fullName, email: customer.email, password: temporaryPassword });
            list.reload();
          }}
        />
      )}
      {reveal && (
        <TempPasswordDialog
          {...reveal}
          onClose={() => {
            setReveal(null);
            navigate('/admin/customers', { replace: true });
          }}
        />
      )}
    </>
  );
}

import { useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { ErrorState, Icon } from '../../components/ui';
import { shortDate } from '../../lib/time';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { CustomerSelect, Field, Pager, ProgressMeter, Skeleton, StatusBadge, StatusSelect, useDebounced } from '../ui/Controls';
import { useToast } from '../ui/Feedback';
import type { ProjectStatus } from '../types';
import { ProjectFormModal } from './projectParts';

const PAGE_SIZE = 20;

export function ProjectsPage() {
  const api = useAdminApi();
  const toast = useToast();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [search, setSearch] = useState('');
  const q = useDebounced(search.trim());
  const [status, setStatus] = useState<ProjectStatus | ''>('');
  const [customerId, setCustomerId] = useState('');
  const [page, setPage] = useState(0);
  const creating = params.get('new') === '1';

  const list = useAsync(
    () => api.listProjects({ q: q || undefined, status: status || undefined, customerId: customerId || undefined, page, size: PAGE_SIZE }),
    [api, q, status, customerId, page],
  );
  const items = list.data?.items ?? [];
  const filtered = !!(q || status || customerId);

  return (
    <>
      <PageHeader
        title="Projects"
        lead="Every construction project, its customer and its progress."
        actions={
          <button className="ad-btn" onClick={() => setParams({ new: '1' }, { replace: true })}>
            <Icon name="building" /> New project
          </button>
        }
      />

      <div className="ad-filters">
        <Field label="Search name or location">
          {(p) => <input className="ad-in" {...p} type="search" value={search} placeholder="Type to search…" onChange={(e) => { setSearch(e.target.value); setPage(0); }} />}
        </Field>
        <StatusSelect value={status} onChange={(v) => { setStatus(v); setPage(0); }} allLabel="All statuses" />
        <CustomerSelect label="Customer" value={customerId} onChange={(v) => { setCustomerId(v); setPage(0); }} allLabel="All customers" />
      </div>

      {list.status === 'loading' && <Skeleton rows={6} tall />}
      {list.status === 'error' && <ErrorState error={list.error} onRetry={list.reload} />}
      {list.status === 'success' && items.length === 0 && (
        <div className="ad-empty">
          <b>{filtered ? 'No projects match these filters' : 'No projects yet'}</b>
          {filtered ? 'Clear a filter or try another search.' : 'Create a project and assign it to a customer.'}
        </div>
      )}
      {list.status === 'success' && items.length > 0 && (
        <>
          <div className="ad-table-wrap">
            <table className="ad-table" aria-label="Projects">
              <thead>
                <tr>
                  <th>Project</th>
                  <th>Customer</th>
                  <th>Status</th>
                  <th>Progress</th>
                  <th>Start</th>
                  <th>Expected</th>
                </tr>
              </thead>
              <tbody>
                {items.map((p) => (
                  <tr key={p.id}>
                    <td>
                      <Link className="ad-row-btn" to={`/admin/projects/${p.id}`}>{p.projectName}</Link>
                      <span className="ad-sub">{p.projectLocation}</span>
                    </td>
                    <td><Link className="ad-link" to={`/admin/customers/${p.customerId}`}>{p.customerName}</Link></td>
                    <td><StatusBadge status={p.status} /></td>
                    <td style={{ minWidth: 130 }}><ProgressMeter value={p.progressPercentage} /></td>
                    <td>{p.startDate ? shortDate(p.startDate) : '—'}</td>
                    <td>{p.expectedCompletionDate ? shortDate(p.expectedCompletionDate) : '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pager page={page} size={PAGE_SIZE} total={list.data?.total ?? 0} onPage={setPage} />
        </>
      )}

      {creating && (
        <ProjectFormModal
          onClose={() => setParams({}, { replace: true })}
          onSaved={(p) => {
            toast.success(`Project ${p.projectName} created with its default stages and inspections.`);
            navigate(`/admin/projects/${p.id}`);
          }}
        />
      )}
    </>
  );
}

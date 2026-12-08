import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { friendlyMessage } from '../../api/errors';
import { ErrorState, Icon } from '../../components/ui';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { Field, Pager, ProjectSelect, Skeleton, useDebounced } from '../ui/Controls';
import { useConfirm, useToast } from '../ui/Feedback';
import type { AdminCamera, CameraGateway, CameraSite, CameraTestResult } from '../types';
import {
  AgentTokenDialog,
  Badge,
  CameraFormModal,
  CONNECTION_LABEL,
  CredentialsModal,
  GAP_LABEL,
  GatewayFormModal,
  MoveCameraModal,
  SiteFormModal,
  TestResultModal,
} from './cameraParts';

const PAGE_SIZE = 20;

type Tab = 'cameras' | 'sites';
type Dialog =
  | { kind: 'camera'; camera?: AdminCamera }
  | { kind: 'credentials'; camera: AdminCamera }
  | { kind: 'move'; camera: AdminCamera }
  | { kind: 'test'; camera: AdminCamera; result: CameraTestResult }
  | { kind: 'site'; site?: CameraSite }
  | { kind: 'gateway'; site: Pick<CameraSite, 'id' | 'name'>; gateway?: CameraGateway }
  | null;

export function AdminCamerasPage() {
  const api = useAdminApi();
  const [params, setParams] = useSearchParams();
  const tab: Tab = params.get('tab') === 'sites' ? 'sites' : 'cameras';
  const settings = useAsync(() => api.getCameraSettings(), [api]);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [version, setVersion] = useState(0); // bumped after a change so both tabs reload
  const refresh = () => setVersion((v) => v + 1);

  const credentialsReady = settings.data?.credentialStorageConfigured ?? true;

  return (
    <>
      <PageHeader
        title="Cameras"
        lead="Register sites, gateways and cameras, store stream addresses securely, and choose which cameras customers can see."
        actions={
          tab === 'cameras' ? (
            <button className="ad-btn" onClick={() => setDialog({ kind: 'camera' })}>
              <Icon name="cctv" /> Add camera
            </button>
          ) : (
            <button className="ad-btn" onClick={() => setDialog({ kind: 'site' })}>
              <Icon name="building" /> Add site
            </button>
          )
        }
      />

      {settings.status === 'success' && !settings.data?.credentialStorageConfigured && (
        <p className="ad-note" role="note" style={{ marginBottom: 12 }}>
          <b>Credential storage is not configured on the server.</b> Cameras can be registered, but stream addresses cannot be saved until the camera encryption key is set.
        </p>
      )}
      {settings.status === 'success' && !settings.data?.streamingEnabled && (
        <p className="ad-note" role="note" style={{ marginBottom: 12 }}>
          <b>Live streaming is not switched on yet.</b> Customers cannot see any camera while it is off. Cameras you enable here are saved, and they appear in the customer’s Live View once streaming is switched on.
        </p>
      )}

      <div className="ad-tabs" role="tablist" aria-label="Camera management">
        <button role="tab" aria-selected={tab === 'cameras'} className={tab === 'cameras' ? 'ad-btn sm' : 'ad-btn ghost sm'} onClick={() => setParams({}, { replace: true })}>
          Cameras
        </button>
        <button role="tab" aria-selected={tab === 'sites'} className={tab === 'sites' ? 'ad-btn sm' : 'ad-btn ghost sm'} onClick={() => setParams({ tab: 'sites' }, { replace: true })}>
          Sites &amp; gateways
        </button>
      </div>

      {tab === 'cameras' ? (
        <CamerasTab version={version} onChanged={refresh} setDialog={setDialog} streamingOn={settings.data?.streamingEnabled === true} />
      ) : (
        <SitesTab version={version} onChanged={refresh} setDialog={setDialog} />
      )}

      {dialog?.kind === 'camera' && (
        <CameraFormModal
          camera={dialog.camera}
          onClose={() => setDialog(null)}
          onSaved={(c) => {
            setDialog(null);
            refresh();
            if (!dialog.camera) setDialog({ kind: 'credentials', camera: c }); // a new camera needs its stream address next
          }}
        />
      )}
      {dialog?.kind === 'credentials' && (
        <CredentialsModal camera={dialog.camera} storageConfigured={credentialsReady} onClose={() => setDialog(null)} onChanged={refresh} />
      )}
      {dialog?.kind === 'move' && (
        <MoveCameraModal
          camera={dialog.camera}
          onClose={() => setDialog(null)}
          onSaved={() => {
            setDialog(null);
            refresh();
          }}
        />
      )}
      {dialog?.kind === 'test' && <TestResultModal camera={dialog.camera} result={dialog.result} onClose={() => setDialog(null)} />}
      {dialog?.kind === 'site' && (
        <SiteFormModal
          site={dialog.site}
          onClose={() => setDialog(null)}
          onSaved={() => {
            setDialog(null);
            refresh();
          }}
        />
      )}
      {dialog?.kind === 'gateway' && (
        <GatewayFormModal
          site={dialog.site}
          gateway={dialog.gateway}
          onClose={() => setDialog(null)}
          onSaved={() => {
            setDialog(null);
            refresh();
          }}
        />
      )}
    </>
  );
}

// ------------------------------------------------------------------ cameras tab

function CamerasTab({ version, onChanged, setDialog, streamingOn }: { version: number; onChanged(): void; setDialog(d: Dialog): void; streamingOn: boolean }) {
  const api = useAdminApi();
  const toast = useToast();
  const confirm = useConfirm();
  const [search, setSearch] = useState('');
  const q = useDebounced(search.trim());
  const [projectId, setProjectId] = useState('');
  const [siteId, setSiteId] = useState('');
  const [state, setState] = useState<'' | 'true' | 'false'>('');
  const [page, setPage] = useState(0);
  const [busyId, setBusyId] = useState<string | null>(null);

  const sites = useAsync(() => api.listCameraSites(), [api, version]);
  const list = useAsync(
    () => api.listCameras({ q: q || undefined, projectId: projectId || undefined, siteId: siteId || undefined, active: state === '' ? undefined : state === 'true', page, size: PAGE_SIZE }),
    [api, q, projectId, siteId, state, page, version],
  );
  const items = list.data?.items ?? [];
  const filtered = !!(q || projectId || siteId || state);

  const toggle = async (c: AdminCamera) => {
    const enabling = !c.active;
    const ok = await confirm({
      title: enabling ? `Enable ${c.name}?` : `Disable ${c.name}?`,
      message: enabling ? (
        streamingOn ? (
          <>
            <b>{c.customerName}</b> will see <b>{c.name}</b> in the Live View of <b>{c.projectName}</b>.
          </>
        ) : (
          <>
            Live streaming is off, so <b>{c.customerName}</b> will <b>not</b> see <b>{c.name}</b> yet. It is saved as enabled and appears in the Live View of <b>{c.projectName}</b> once streaming is switched on.
          </>
        )
      ) : (
        <>
          <b>{c.customerName}</b> will no longer see <b>{c.name}</b> in <b>{c.projectName}</b>. Its saved settings are kept.
        </>
      ),
      confirmLabel: enabling ? 'Enable camera' : 'Disable camera',
      danger: !enabling,
    });
    if (!ok) return;
    setBusyId(c.id);
    try {
      await api.setCameraActive(c.id, enabling);
      toast.success(`${c.name} ${enabling ? 'enabled' : 'disabled'}.`);
      onChanged();
    } catch (err) {
      toast.error(friendlyMessage(err));
    } finally {
      setBusyId(null);
    }
  };

  const check = async (c: AdminCamera) => {
    setBusyId(c.id);
    try {
      setDialog({ kind: 'test', camera: c, result: await api.testCamera(c.id) });
    } catch (err) {
      toast.error(friendlyMessage(err));
    } finally {
      setBusyId(null);
    }
  };

  return (
    <>
      <div className="ad-filters">
        <Field label="Search camera, project or site">
          {(p) => <input className="ad-in" {...p} type="search" value={search} placeholder="Type to search…" onChange={(e) => { setSearch(e.target.value); setPage(0); }} />}
        </Field>
        <ProjectSelect value={projectId} onChange={(v) => { setProjectId(v); setPage(0); }} label="Project" allLabel="All projects" />
        <Field label="Site">
          {(p) => (
            <select className="ad-in" {...p} value={siteId} onChange={(e) => { setSiteId(e.target.value); setPage(0); }}>
              <option value="">All sites</option>
              {(sites.data ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
          )}
        </Field>
        <Field label="Customer visibility">
          {(p) => (
            <select className="ad-in" {...p} value={state} onChange={(e) => { setState(e.target.value as typeof state); setPage(0); }}>
              <option value="">All cameras</option>
              <option value="true">Enabled</option>
              <option value="false">Disabled</option>
            </select>
          )}
        </Field>
      </div>

      {list.status === 'loading' && <Skeleton rows={6} tall />}
      {list.status === 'error' && <ErrorState error={list.error} onRetry={list.reload} />}
      {list.status === 'success' && items.length === 0 && (
        <div className="ad-empty">
          <b>{filtered ? 'No cameras match these filters' : 'No cameras yet'}</b>
          {filtered ? 'Clear a filter or try another search.' : 'Add a site and a gateway, then add the cameras of a project.'}
        </div>
      )}
      {list.status === 'success' && items.length > 0 && (
        <>
          <div className="ad-table-wrap">
            <table className="ad-table" aria-label="Cameras">
              <thead>
                <tr>
                  <th>Camera</th>
                  <th>Project</th>
                  <th>Site / gateway</th>
                  <th>Setup</th>
                  <th>Customer sees it</th>
                  <th>Actions</th>
                </tr>
              </thead>
              <tbody>
                {items.map((c) => (
                  <tr key={c.id}>
                    <td>
                      <b>{c.name}</b>
                      <span className="ad-sub">{c.identifier}{c.brand || c.model ? ` · ${[c.brand, c.model].filter(Boolean).join(' ')}` : ''}</span>
                    </td>
                    <td>
                      {c.projectName}
                      <span className="ad-sub">{c.customerName}</span>
                    </td>
                    <td>
                      {c.testSource ? <span className="ad-sub">Test source</span> : c.site ? c.site.name : '—'}
                      {c.gateway && <span className="ad-sub">{c.gateway.name}{c.gateway.status === 'REVOKED' ? ' (revoked)' : ''}</span>}
                    </td>
                    <td>
                      {c.setup.complete ? (
                        <Badge tone="active">Ready</Badge>
                      ) : (
                        <>
                          <Badge tone="hold">Incomplete</Badge>
                          <span className="ad-sub">Needs {c.setup.missing.map((m) => GAP_LABEL[m]).join(', ')}</span>
                        </>
                      )}
                    </td>
                    <td><Badge tone={c.active ? 'active' : 'off'}>{c.active ? 'Enabled' : 'Disabled'}</Badge></td>
                    <td>
                      <div className="ad-actions">
                        <button className="ad-btn ghost sm" aria-label={`Edit ${c.name}`} disabled={busyId === c.id} onClick={() => setDialog({ kind: 'camera', camera: c })}>Edit</button>
                        <button className="ad-btn ghost sm" aria-label={`Stream addresses for ${c.name}`} disabled={busyId === c.id} onClick={() => setDialog({ kind: 'credentials', camera: c })}>Streams</button>
                        <button className="ad-btn ghost sm" aria-label={`Check setup of ${c.name}`} disabled={busyId === c.id} onClick={() => void check(c)}>Check</button>
                        <button className="ad-btn ghost sm" aria-label={`Move ${c.name} to another project`} disabled={busyId === c.id} onClick={() => setDialog({ kind: 'move', camera: c })}>Move</button>
                        <button className={c.active ? 'ad-btn ghost sm' : 'ad-btn sm'} aria-label={`${c.active ? 'Disable' : 'Enable'} ${c.name}`} disabled={busyId === c.id} onClick={() => void toggle(c)}>
                          {c.active ? 'Disable' : 'Enable'}
                        </button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pager page={page} size={PAGE_SIZE} total={list.data?.total ?? 0} onPage={setPage} />
        </>
      )}
    </>
  );
}

// ------------------------------------------------------------------ sites and gateways tab

function SitesTab({ version, onChanged, setDialog }: { version: number; onChanged(): void; setDialog(d: Dialog): void }) {
  const api = useAdminApi();
  const toast = useToast();
  const confirm = useConfirm();
  const sites = useAsync(() => api.listCameraSites(), [api, version]);
  const gateways = useAsync(() => api.listCameraGateways(), [api, version]);
  const [issued, setIssued] = useState<{ gateway: string; token: string } | null>(null);

  const issueToken = async (g: CameraGateway) => {
    const ok = await confirm({
      title: `Generate a new agent token for ${g.name}?`,
      message: <>Any token issued earlier for <b>{g.name}</b> stops working immediately. The new token is shown once.</>,
      confirmLabel: 'Generate token',
    });
    if (!ok) return;
    try {
      const { token } = await api.issueGatewayToken(g.id);
      setIssued({ gateway: g.name, token });
    } catch (err) {
      toast.error(friendlyMessage(err));
    }
  };

  const revoke = async (g: CameraGateway) => {
    const ok = await confirm({
      title: `Revoke ${g.name}?`,
      message: (
        <>
          A revoked gateway can never be used again. {g.cameraCount > 0 ? <><b>{g.cameraCount} camera{g.cameraCount === 1 ? '' : 's'}</b> using it will be disabled. </> : null}This cannot be undone.
        </>
      ),
      confirmLabel: 'Revoke gateway',
      danger: true,
    });
    if (!ok) return;
    try {
      await api.revokeCameraGateway(g.id);
      toast.success(`${g.name} revoked.`);
      onChanged();
    } catch (err) {
      toast.error(friendlyMessage(err));
    }
  };

  if (sites.status === 'loading' || gateways.status === 'loading') return <Skeleton rows={6} tall />;
  if (sites.status === 'error') return <ErrorState error={sites.error} onRetry={sites.reload} />;
  if (gateways.status === 'error') return <ErrorState error={gateways.error} onRetry={gateways.reload} />;
  const siteRows = sites.data ?? [];
  const gatewayRows = gateways.data ?? [];

  return (
    <div style={{ display: 'grid', gap: 22 }}>
      {siteRows.length === 0 ? (
        <div className="ad-empty">
          <b>No sites yet</b>
          A site is a place with its own internet connection, such as a construction plot. Add one, then register its gateway.
        </div>
      ) : (
        <div className="ad-table-wrap">
          <table className="ad-table" aria-label="Sites">
            <thead>
              <tr>
                <th>Site</th>
                <th>Internet</th>
                <th>Status</th>
                <th className="num">Gateways</th>
                <th className="num">Cameras</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {siteRows.map((s) => (
                <tr key={s.id}>
                  <td>
                    <b>{s.name}</b>
                    {s.location && <span className="ad-sub">{s.location}</span>}
                  </td>
                  <td>{CONNECTION_LABEL[s.connectionType]}</td>
                  <td><Badge tone={s.active ? 'active' : 'off'}>{s.active ? 'Active' : 'Inactive'}</Badge></td>
                  <td className="num">{s.gatewayCount}</td>
                  <td className="num">{s.cameraCount}</td>
                  <td>
                    <div className="ad-actions">
                      <button className="ad-btn ghost sm" aria-label={`Edit site ${s.name}`} onClick={() => setDialog({ kind: 'site', site: s })}>Edit</button>
                      <button className="ad-btn ghost sm" aria-label={`Add gateway to ${s.name}`} disabled={!s.active} onClick={() => setDialog({ kind: 'gateway', site: s })}>Add gateway</button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {gatewayRows.length > 0 && (
        <div className="ad-table-wrap">
          <table className="ad-table" aria-label="Gateways">
            <thead>
              <tr>
                <th>Gateway</th>
                <th>Site</th>
                <th>Tunnel address</th>
                <th>Status</th>
                <th className="num">Cameras</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {gatewayRows.map((g) => (
                <tr key={g.id}>
                  <td><b>{g.name}</b></td>
                  <td>{g.siteName}</td>
                  <td>{g.tunnelIp}</td>
                  <td><Badge tone={g.status === 'REVOKED' ? 'off' : g.status === 'ONLINE' ? 'active' : 'hold'}>{g.status === 'PENDING' ? 'Pending' : g.status === 'ONLINE' ? 'Online' : g.status === 'OFFLINE' ? 'Offline' : 'Revoked'}</Badge></td>
                  <td className="num">{g.cameraCount}</td>
                  <td>
                    <div className="ad-actions">
                      <button className="ad-btn ghost sm" aria-label={`Edit gateway ${g.name}`} disabled={g.status === 'REVOKED'} onClick={() => setDialog({ kind: 'gateway', site: { id: g.siteId, name: g.siteName }, gateway: g })}>Edit</button>
                      <button className="ad-btn ghost sm" aria-label={`Agent token for ${g.name}`} disabled={g.status === 'REVOKED'} onClick={() => void issueToken(g)}>Agent token</button>
                      <button className="ad-btn ghost sm" aria-label={`Revoke gateway ${g.name}`} disabled={g.status === 'REVOKED'} onClick={() => void revoke(g)}>Revoke</button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {issued && <AgentTokenDialog gatewayName={issued.gateway} token={issued.token} onClose={() => setIssued(null)} />}
    </div>
  );
}

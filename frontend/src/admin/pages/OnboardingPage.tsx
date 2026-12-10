import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { friendlyMessage } from '../../api/errors';
import { ErrorState, Icon } from '../../components/ui';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { CustomerSelect, Skeleton } from '../ui/Controls';
import { useConfirm, useToast } from '../ui/Feedback';
import type { AdminCamera, CameraGateway, CameraSite, CameraTestResult } from '../types';
import { CustomerFormModal } from './customerParts';
import { ProjectFormModal } from './projectParts';
import {
  AgentTokenDialog,
  Badge,
  CameraFormModal,
  CONNECTION_LABEL,
  CredentialsModal,
  GAP_LABEL,
  GatewayFormModal,
  SiteFormModal,
  TestResultModal,
} from './cameraParts';

// ------------------------------------------------------------------ progress (local only, derived data is authoritative)

/**
 * Only an admin-chosen "skip" flag lives here, scoped to this browser. Everything else about a step's completion is
 * re-derived from real customer/project/camera/photo/report/inspection records every time the page loads, so there is
 * nothing here that can go stale or needs a database migration.
 */
const SKIP_KEY = 'opalzora.onboarding.skips.v1';
const LAST_KEY = 'opalzora.onboarding.lastCustomer.v1';
type SkipMap = Record<string, true>;

function loadSkips(): SkipMap {
  try {
    const raw = localStorage.getItem(SKIP_KEY);
    return raw ? (JSON.parse(raw) as SkipMap) : {};
  } catch {
    return {};
  }
}
function persistSkips(m: SkipMap) {
  try {
    localStorage.setItem(SKIP_KEY, JSON.stringify(m));
  } catch {
    /* best effort only */
  }
}

type StepKey = 'customer' | 'project' | 'camera' | 'photos' | 'reports' | 'inspections' | 'verify';
type StepStatus = 'done' | 'current' | 'pending' | 'skipped';

const STEPS: { key: StepKey; label: string }[] = [
  { key: 'customer', label: 'Customer' },
  { key: 'project', label: 'Project' },
  { key: 'camera', label: 'Cameras' },
  { key: 'photos', label: 'Photos' },
  { key: 'reports', label: 'Reports' },
  { key: 'inspections', label: 'Inspections' },
  { key: 'verify', label: 'Verify' },
];

/** Remounts the real page whenever the customer in the URL changes, so every piece of per-customer state
 *  (the chosen project, the active step, open dialogs) starts fresh instead of needing reset effects. */
export function OnboardingPage() {
  const { customerId } = useParams();
  return <OnboardingWizard key={customerId ?? 'new'} routeCustomerId={customerId ?? ''} />;
}

function OnboardingWizard({ routeCustomerId }: { routeCustomerId: string }) {
  const navigate = useNavigate();
  const api = useAdminApi();
  const toast = useToast();
  const confirm = useConfirm();

  const customerId = routeCustomerId;
  const [pickExisting, setPickExisting] = useState('');
  const [showCreateCustomer, setShowCreateCustomer] = useState(false);
  const [pickedProjectId, setProjectId] = useState('');
  const [showCreateProject, setShowCreateProject] = useState(false);
  const [skips, setSkips] = useState<SkipMap>(() => loadSkips());
  const [pickedStep, setPickedStep] = useState(0); // 0 = not yet chosen by the admin; fall back to a computed default

  if (customerId) {
    try {
      localStorage.setItem(LAST_KEY, customerId);
    } catch {
      /* best effort only */
    }
  }

  const customer = useAsync(() => (customerId ? api.getCustomer(customerId) : Promise.resolve(null)), [api, customerId]);
  const projects = useAsync(() => (customerId ? api.listProjects({ customerId, size: 100 }) : Promise.resolve(null)), [api, customerId]);
  const settings = useAsync(() => api.getCameraSettings(), [api]);

  // offered on the landing screen only, so coming back via the sidebar can resume instead of starting over
  let lastCustomerId = '';
  try {
    lastCustomerId = customerId ? '' : localStorage.getItem(LAST_KEY) ?? '';
  } catch {
    /* best effort only */
  }
  const lastCustomer = useAsync(() => (lastCustomerId ? api.getCustomer(lastCustomerId) : Promise.resolve(null)), [api, lastCustomerId]);

  const projectItems = projects.data?.items ?? [];
  const newestProjectId = [...projectItems].sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0]?.id ?? '';
  const projectId = pickedProjectId || newestProjectId;

  const [camVersion, setCamVersion] = useState(0);
  const cameras = useAsync(() => (projectId ? api.listCameras({ projectId, size: 100 }) : Promise.resolve(null)), [api, projectId, camVersion]);
  const sites = useAsync(() => api.listCameraSites(), [api, camVersion]);
  const gateways = useAsync(() => api.listCameraGateways(), [api, camVersion]);
  const photoDates = useAsync(() => (projectId ? api.listPhotoDates(projectId) : Promise.resolve([] as string[])), [api, projectId]);
  const reports = useAsync(() => (projectId ? api.listReports(projectId) : Promise.resolve([])), [api, projectId]);
  const inspections = useAsync(() => (projectId ? api.listInspections(projectId) : Promise.resolve([])), [api, projectId]);

  const skipKey = (step: StepKey) => `${projectId}:${step}`;
  const isSkipped = (step: StepKey) => !!(projectId && skips[skipKey(step)]);
  const setSkip = (step: StepKey, value: boolean) => {
    if (!projectId) return;
    setSkips((cur) => {
      const next = { ...cur };
      if (value) next[skipKey(step)] = true;
      else delete next[skipKey(step)];
      persistSkips(next);
      return next;
    });
  };

  const cameraList = cameras.data?.items ?? [];
  const cameraReady = cameraList.some((c) => c.active && c.setup.complete);
  const cameraStarted = cameraList.length > 0;
  const photosDone = (photoDates.data?.length ?? 0) > 0;
  const reportsDone = (reports.data?.length ?? 0) > 0;
  // every project is auto-seeded with one UPCOMING inspection per stage, so "a record exists" is never useful here —
  // only count it once at least one has actually been inspected
  const inspectionsDone = (inspections.data ?? []).some((i) => i.status !== 'UPCOMING');

  const statusOf = (key: StepKey): StepStatus => {
    switch (key) {
      case 'customer':
        return customerId ? 'done' : 'pending';
      case 'project':
        return projectId ? 'done' : 'pending';
      case 'camera':
        return isSkipped('camera') ? 'skipped' : cameraReady ? 'done' : cameraStarted ? 'current' : 'pending';
      case 'photos':
        return isSkipped('photos') ? 'skipped' : photosDone ? 'done' : 'pending';
      case 'reports':
        return isSkipped('reports') ? 'skipped' : reportsDone ? 'done' : 'pending';
      case 'inspections':
        return isSkipped('inspections') ? 'skipped' : inspectionsDone ? 'done' : 'pending';
      case 'verify': {
        const camOk = cameraReady || isSkipped('camera');
        const photoOk = photosDone || isSkipped('photos');
        const reportOk = reportsDone || isSkipped('reports');
        const inspOk = inspectionsDone || isSkipped('inspections');
        return customerId && projectId && camOk && photoOk && reportOk && inspOk ? 'done' : 'pending';
      }
    }
  };

  const reachable = (num: number) => num === 1 || (num === 2 && !!customerId) || (num >= 3 && !!projectId);
  const goTo = (num: number) => reachable(num) && setPickedStep(Math.max(1, Math.min(STEPS.length, num)));

  // until the admin clicks a step directly, land on the first one that still needs attention
  const defaultStep = !projectId
    ? 2
    : statusOf('camera') !== 'done' && statusOf('camera') !== 'skipped'
      ? 3
      : statusOf('photos') !== 'done' && statusOf('photos') !== 'skipped'
        ? 4
        : statusOf('reports') !== 'done' && statusOf('reports') !== 'skipped'
          ? 5
          : statusOf('inspections') !== 'done' && statusOf('inspections') !== 'skipped'
            ? 6
            : 7;
  const activeStep = pickedStep || defaultStep;

  // ---------------------------------------------------------------- landing: no customer chosen yet
  if (!customerId) {
    return (
      <>
        <PageHeader
          title="Guided customer setup"
          lead="Walk Admin through every step needed to bring a new customer fully online — customer, project, cameras, photos, reports and inspections."
        />
        {lastCustomer.data && (
          <section className="ad-card" style={{ marginBottom: 16, borderColor: 'var(--blue)' }}>
            <div className="ad-card-h">
              <h2>Resume setup</h2>
            </div>
            <p className="ad-hint">Continue where setup was left off for <b>{lastCustomer.data.fullName}</b> ({lastCustomer.data.email}).</p>
            <Link className="ad-btn" to={`/admin/onboarding/${lastCustomer.data.id}`}>
              Continue setup <Icon name="right" />
            </Link>
          </section>
        )}
        <div className="ad-grid2">
          <section className="ad-card">
            <div className="ad-card-h">
              <h2>Start a new customer</h2>
            </div>
            <p className="ad-hint">Create the account, then continue straight into project and camera setup.</p>
            <button className="ad-btn" onClick={() => setShowCreateCustomer(true)}>
              <Icon name="users" /> New customer
            </button>
          </section>
          <section className="ad-card">
            <div className="ad-card-h">
              <h2>Continue an existing customer</h2>
            </div>
            <p className="ad-hint">Pick up where setup was left off.</p>
            <CustomerSelect
              value={pickExisting}
              onChange={(id) => {
                setPickExisting(id);
                if (id) navigate(`/admin/onboarding/${id}`);
              }}
              allLabel="Choose a customer"
            />
          </section>
        </div>
        {showCreateCustomer && (
          <CustomerFormModal
            onClose={() => setShowCreateCustomer(false)}
            onSaved={(c) => {
              toast.success(`Customer ${c.fullName} created.`);
              navigate(`/admin/onboarding/${c.id}`, { replace: true });
            }}
          />
        )}
      </>
    );
  }

  if (customer.status === 'loading') return <Skeleton rows={6} tall />;
  if (customer.status === 'error') return <ErrorState error={customer.error} onRetry={customer.reload} />;
  const c = customer.data;
  if (!c) return null;

  return (
    <>
      <PageHeader
        title={`Guided setup — ${c.fullName}`}
        lead={projectId ? `Configuring ${projectItems.find((p) => p.id === projectId)?.projectName ?? 'the selected project'}.` : 'Choose or create the project to configure.'}
        crumb={<span>{c.email}</span>}
      />

      <div className="ad-onb-steps" role="list" aria-label="Setup steps">
        {STEPS.map((s, i) => {
          const num = i + 1;
          const status = statusOf(s.key);
          const cls = ['ad-onb-step', status, activeStep === num ? 'active' : ''].filter(Boolean).join(' ');
          return (
            <button key={s.key} type="button" role="listitem" className={cls} disabled={!reachable(num)} onClick={() => goTo(num)}>
              <span className="dot">{status === 'done' ? <Icon name="check" /> : status === 'skipped' ? <Icon name="x" /> : num}</span>
              {s.label}
            </button>
          );
        })}
      </div>

      <section className="ad-card" style={{ marginTop: 16 }}>
        {activeStep === 1 && (
          <StepCustomer c={c} />
        )}
        {activeStep === 2 && (
          <StepProject
            projectItems={projectItems}
            projects={projects}
            projectId={projectId}
            setProjectId={setProjectId}
            showCreateProject={showCreateProject}
            setShowCreateProject={setShowCreateProject}
            customerId={customerId}
            toast={toast}
          />
        )}
        {activeStep === 3 && projectId && (
          <StepCamera
            projectId={projectId}
            cameras={cameras}
            cameraList={cameraList}
            sites={sites}
            gateways={gateways}
            settings={settings}
            onChanged={() => setCamVersion((v) => v + 1)}
            toast={toast}
            confirm={confirm}
            skipped={isSkipped('camera')}
            onSkip={(v) => setSkip('camera', v)}
          />
        )}
        {activeStep === 4 && projectId && (
          <StepGuideLink
            title="Site photos"
            done={photosDone}
            skipped={isSkipped('photos')}
            onSkip={(v) => setSkip('photos', v)}
            count={photoDates.data?.length ?? 0}
            countLabel="day(s) with photos uploaded"
            to={`/admin/photos?project=${encodeURIComponent(projectId)}`}
            cta="Go to Photos"
            emptyHint="Upload at least one day's site photos for this project."
          />
        )}
        {activeStep === 5 && projectId && (
          <StepGuideLink
            title="Daily reports"
            done={reportsDone}
            skipped={isSkipped('reports')}
            onSkip={(v) => setSkip('reports', v)}
            count={reports.data?.length ?? 0}
            countLabel="report(s) written"
            to={`/admin/reports?project=${encodeURIComponent(projectId)}`}
            cta="Go to Reports"
            emptyHint="Write the first daily construction progress report."
          />
        )}
        {activeStep === 6 && projectId && (
          <StepGuideLink
            title="Inspections"
            done={inspectionsDone}
            skipped={isSkipped('inspections')}
            onSkip={(v) => setSkip('inspections', v)}
            count={(inspections.data ?? []).filter((i) => i.status !== 'UPCOMING').length}
            countLabel="inspection(s) started or completed"
            to={`/admin/inspections?project=${encodeURIComponent(projectId)}`}
            cta="Go to Inspections"
            emptyHint="Configure stage-wise quality inspections for this project."
          />
        )}
        {activeStep === 7 && (
          <StepVerify
            c={c}
            projectId={projectId}
            projectItems={projectItems}
            cameraReady={cameraReady}
            cameraSkipped={isSkipped('camera')}
            photosDone={photosDone}
            photosSkipped={isSkipped('photos')}
            reportsDone={reportsDone}
            reportsSkipped={isSkipped('reports')}
            inspectionsDone={inspectionsDone}
            inspectionsSkipped={isSkipped('inspections')}
          />
        )}

        <div className="ad-onb-nav">
          <button type="button" className="ad-btn ghost" disabled={activeStep <= 1} onClick={() => goTo(activeStep - 1)}>
            <Icon name="left" /> Back
          </button>
          {activeStep < STEPS.length && (
            <button
              type="button"
              className="ad-btn"
              disabled={!reachable(activeStep + 1)}
              onClick={() => goTo(activeStep + 1)}
            >
              Continue <Icon name="right" />
            </button>
          )}
        </div>
      </section>
    </>
  );
}

// ------------------------------------------------------------------ step bodies

function StepCustomer({ c }: { c: { fullName: string; email: string; phone: string | null; active: boolean; createdAt: string } }) {
  return (
    <>
      <div className="ad-card-h">
        <h2>Step 1 · Customer created</h2>
        <Badge tone={c.active ? 'active' : 'off'}>{c.active ? 'Active' : 'Inactive'}</Badge>
      </div>
      <dl className="ad-dl">
        <div><dt>Name</dt><dd>{c.fullName}</dd></div>
        <div><dt>Email</dt><dd>{c.email}</dd></div>
        <div><dt>Phone</dt><dd>{c.phone ?? '—'}</dd></div>
        <div><dt>Created</dt><dd>{new Date(c.createdAt).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'Asia/Kolkata' })}</dd></div>
      </dl>
      <p className="ad-hint" style={{ marginTop: 10 }}>Login credentials were set when the account was created. Continue to assign a project.</p>
    </>
  );
}

function StepProject({
  projectItems,
  projects,
  projectId,
  setProjectId,
  showCreateProject,
  setShowCreateProject,
  customerId,
  toast,
}: {
  projectItems: { id: string; projectName: string; projectLocation: string; status: string; createdAt: string }[];
  projects: ReturnType<typeof useAsync<unknown>>;
  projectId: string;
  setProjectId(id: string): void;
  showCreateProject: boolean;
  setShowCreateProject(v: boolean): void;
  customerId: string;
  toast: ReturnType<typeof useToast>;
}) {
  return (
    <>
      <div className="ad-card-h">
        <h2>Step 2 · Project</h2>
        <button className="ad-btn ghost sm" onClick={() => setShowCreateProject(true)}>
          <Icon name="building" /> New project
        </button>
      </div>
      {projects.status === 'loading' && <Skeleton rows={3} />}
      {projects.status === 'error' && <ErrorState error={projects.error} onRetry={projects.reload} />}
      {projects.status === 'success' && projectItems.length === 0 && (
        <div className="ad-empty">
          <b>No project yet</b>
          Create the project this customer will see in their Live View.
        </div>
      )}
      {projectItems.length > 0 && (
        <ul className="ad-pick" role="radiogroup" aria-label="Project being configured">
          {projectItems.map((p) => (
            <li key={p.id} style={{ listStyle: 'none' }}>
              <button type="button" aria-pressed={projectId === p.id} onClick={() => setProjectId(p.id)}>
                <b>{p.projectName}</b>
                <span className="ad-sub">{p.projectLocation}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
      {showCreateProject && (
        <ProjectFormModal
          initialCustomerId={customerId}
          onClose={() => setShowCreateProject(false)}
          onSaved={(p) => {
            setShowCreateProject(false);
            setProjectId(p.id);
            projects.reload();
            toast.success(`Project ${p.projectName} created.`);
          }}
        />
      )}
    </>
  );
}

type CamDialog =
  | { kind: 'camera'; camera?: AdminCamera }
  | { kind: 'credentials'; camera: AdminCamera }
  | { kind: 'test'; camera: AdminCamera; result: CameraTestResult }
  | { kind: 'site'; site?: CameraSite }
  | { kind: 'gateway'; site: Pick<CameraSite, 'id' | 'name'>; gateway?: CameraGateway }
  | null;

function StepCamera({
  projectId,
  cameras,
  cameraList,
  sites,
  gateways,
  settings,
  onChanged,
  toast,
  confirm,
  skipped,
  onSkip,
}: {
  projectId: string;
  cameras: ReturnType<typeof useAsync<unknown>>;
  cameraList: AdminCamera[];
  sites: ReturnType<typeof useAsync<CameraSite[]>>;
  gateways: ReturnType<typeof useAsync<CameraGateway[]>>;
  settings: ReturnType<typeof useAsync<{ credentialStorageConfigured: boolean; streamingEnabled: boolean }>>;
  onChanged(): void;
  toast: ReturnType<typeof useToast>;
  confirm: ReturnType<typeof useConfirm>;
  skipped: boolean;
  onSkip(v: boolean): void;
}) {
  const api = useAdminApi();
  const [dialog, setDialog] = useState<CamDialog>(null);
  const [issued, setIssued] = useState<{ gateway: string; token: string } | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const credentialsReady = settings.data?.credentialStorageConfigured ?? true;
  const streamingOn = settings.data?.streamingEnabled === true;

  const toggle = async (cam: AdminCamera) => {
    const enabling = !cam.active;
    const ok = await confirm({
      title: enabling ? `Enable ${cam.name}?` : `Disable ${cam.name}?`,
      message: enabling
        ? streamingOn
          ? <>The customer will see <b>{cam.name}</b> in their Live View.</>
          : <>Live streaming is off, so the customer will not see <b>{cam.name}</b> yet. It is saved as enabled.</>
        : <>The customer will no longer see <b>{cam.name}</b>. Its saved settings are kept.</>,
      confirmLabel: enabling ? 'Enable camera' : 'Disable camera',
      danger: !enabling,
    });
    if (!ok) return;
    setBusyId(cam.id);
    try {
      await api.setCameraActive(cam.id, enabling);
      toast.success(`${cam.name} ${enabling ? 'enabled' : 'disabled'}.`);
      onChanged();
    } catch (err) {
      toast.error(friendlyMessage(err));
    } finally {
      setBusyId(null);
    }
  };

  const check = async (cam: AdminCamera) => {
    setBusyId(cam.id);
    try {
      setDialog({ kind: 'test', camera: cam, result: await api.testCamera(cam.id) });
    } catch (err) {
      toast.error(friendlyMessage(err));
    } finally {
      setBusyId(null);
    }
  };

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

  return (
    <>
      <div className="ad-card-h">
        <h2>Step 3 · Camera setup</h2>
        <label className="ad-check" style={{ fontSize: 13 }}>
          <input type="checkbox" checked={skipped} onChange={(e) => onSkip(e.target.checked)} />
          This customer does not need CCTV — skip
        </label>
      </div>

      {skipped ? (
        <p className="ad-hint">Camera setup is marked as skipped for this project. Untick the box above to set it up after all.</p>
      ) : (
        <div style={{ display: 'grid', gap: 18 }}>
          <div>
            <div className="ad-card-h">
              <h3>Sites &amp; gateways</h3>
              <button className="ad-btn ghost sm" onClick={() => setDialog({ kind: 'site' })}>Add site</button>
            </div>
            {sites.status === 'loading' && <Skeleton rows={2} />}
            {(sites.data ?? []).length === 0 && sites.status === 'success' && (
              <p className="ad-hint">A site is a place with its own internet connection, such as a construction plot. Add one, then register its gateway.</p>
            )}
            {(sites.data ?? []).length > 0 && (
              <ul className="ad-list">
                {(sites.data ?? []).map((s) => (
                  <li key={s.id}>
                    <div className="grow">
                      <b>{s.name}</b>
                      <small>{CONNECTION_LABEL[s.connectionType]} · {s.gatewayCount} gateway(s) · {s.cameraCount} camera(s)</small>
                    </div>
                    <Badge tone={s.active ? 'active' : 'off'}>{s.active ? 'Active' : 'Inactive'}</Badge>
                    <button className="ad-btn ghost sm" disabled={!s.active} onClick={() => setDialog({ kind: 'gateway', site: s })}>Add gateway</button>
                  </li>
                ))}
              </ul>
            )}
            {(gateways.data ?? []).length > 0 && (
              <ul className="ad-list" style={{ marginTop: 8 }}>
                {(gateways.data ?? []).map((g) => (
                  <li key={g.id}>
                    <div className="grow">
                      <b>{g.name}</b>
                      <small>{g.siteName} · {g.tunnelIp}</small>
                    </div>
                    <Badge tone={g.status === 'REVOKED' ? 'off' : g.status === 'ONLINE' ? 'active' : 'hold'}>
                      {g.status === 'PENDING' ? 'Pending' : g.status === 'ONLINE' ? 'Online' : g.status === 'OFFLINE' ? 'Offline' : 'Revoked'}
                    </Badge>
                    <button className="ad-btn ghost sm" disabled={g.status === 'REVOKED'} onClick={() => void issueToken(g)}>Agent token</button>
                  </li>
                ))}
              </ul>
            )}
          </div>

          <div>
            <div className="ad-card-h">
              <h3>Cameras for this project</h3>
              <button className="ad-btn ghost sm" onClick={() => setDialog({ kind: 'camera' })}>
                <Icon name="cctv" /> Add camera
              </button>
            </div>
            {cameras.status === 'loading' && <Skeleton rows={3} />}
            {cameras.status === 'error' && <ErrorState error={cameras.error} onRetry={cameras.reload} />}
            {cameraList.length === 0 && cameras.status === 'success' && (
              <div className="ad-empty"><b>No cameras yet</b>Add a camera and associate it with this project.</div>
            )}
            {cameraList.length > 0 && (
              <ul className="ad-list">
                {cameraList.map((cam) => (
                  <li key={cam.id}>
                    <div className="grow">
                      <b>{cam.name}</b>
                      <small>
                        {cam.testSource ? 'Test source' : cam.site?.name ?? 'No site'}
                        {cam.gateway ? ` · ${cam.gateway.name}` : ''}
                      </small>
                    </div>
                    {cam.setup.complete ? <Badge tone="active">Ready</Badge> : <Badge tone="hold">Needs {cam.setup.missing.map((m) => GAP_LABEL[m]).join(', ')}</Badge>}
                    <Badge tone={cam.active ? 'active' : 'off'}>{cam.active ? 'Enabled' : 'Disabled'}</Badge>
                    <div className="ad-actions">
                      <button className="ad-btn ghost sm" disabled={busyId === cam.id} onClick={() => setDialog({ kind: 'camera', camera: cam })}>Edit</button>
                      <button className="ad-btn ghost sm" disabled={busyId === cam.id} onClick={() => setDialog({ kind: 'credentials', camera: cam })}>Streams</button>
                      <button className="ad-btn ghost sm" disabled={busyId === cam.id} onClick={() => void check(cam)}>Check</button>
                      <button className={cam.active ? 'ad-btn ghost sm' : 'ad-btn sm'} disabled={busyId === cam.id} onClick={() => void toggle(cam)}>
                        {cam.active ? 'Disable' : 'Enable'}
                      </button>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>
      )}

      {dialog?.kind === 'camera' && (
        <CameraFormModal
          camera={dialog.camera}
          initialProjectId={projectId}
          onClose={() => setDialog(null)}
          onSaved={(cam) => {
            setDialog(null);
            onChanged();
            if (!dialog.camera) setDialog({ kind: 'credentials', camera: cam });
          }}
        />
      )}
      {dialog?.kind === 'credentials' && (
        <CredentialsModal camera={dialog.camera} storageConfigured={credentialsReady} onClose={() => setDialog(null)} onChanged={onChanged} />
      )}
      {dialog?.kind === 'test' && <TestResultModal camera={dialog.camera} result={dialog.result} onClose={() => setDialog(null)} />}
      {dialog?.kind === 'site' && (
        <SiteFormModal site={dialog.site} onClose={() => setDialog(null)} onSaved={() => { setDialog(null); onChanged(); }} />
      )}
      {dialog?.kind === 'gateway' && (
        <GatewayFormModal site={dialog.site} gateway={dialog.gateway} onClose={() => setDialog(null)} onSaved={() => { setDialog(null); onChanged(); }} />
      )}
      {issued && <AgentTokenDialog gatewayName={issued.gateway} token={issued.token} onClose={() => setIssued(null)} />}
    </>
  );
}

function StepGuideLink({
  title,
  done,
  skipped,
  onSkip,
  count,
  countLabel,
  to,
  cta,
  emptyHint,
}: {
  title: string;
  done: boolean;
  skipped: boolean;
  onSkip(v: boolean): void;
  count: number;
  countLabel: string;
  to: string;
  cta: string;
  emptyHint: string;
}) {
  return (
    <>
      <div className="ad-card-h">
        <h2>{title}</h2>
        <label className="ad-check" style={{ fontSize: 13 }}>
          <input type="checkbox" checked={skipped} onChange={(e) => onSkip(e.target.checked)} />
          Not needed for this customer — skip
        </label>
      </div>
      {skipped ? (
        <p className="ad-hint">Marked as skipped for this project.</p>
      ) : done ? (
        <p className="ad-note">
          <b>{count}</b> {countLabel}. <Link className="ad-link" to={to}>{cta}</Link> to add more.
        </p>
      ) : (
        <div className="ad-empty">
          <b>Not started</b>
          {emptyHint} <Link className="ad-link" to={to}>{cta}</Link>.
        </div>
      )}
    </>
  );
}

function StepVerify({
  c,
  projectId,
  projectItems,
  cameraReady,
  cameraSkipped,
  photosDone,
  photosSkipped,
  reportsDone,
  reportsSkipped,
  inspectionsDone,
  inspectionsSkipped,
}: {
  c: { fullName: string; active: boolean };
  projectId: string;
  projectItems: { id: string; projectName: string }[];
  cameraReady: boolean;
  cameraSkipped: boolean;
  photosDone: boolean;
  photosSkipped: boolean;
  reportsDone: boolean;
  reportsSkipped: boolean;
  inspectionsDone: boolean;
  inspectionsSkipped: boolean;
}) {
  const project = projectItems.find((p) => p.id === projectId);
  const row = (label: string, ok: boolean, skipped: boolean) => (
    <li>
      <div className="grow">{label}</div>
      {skipped ? <Badge tone="off">Skipped</Badge> : <Badge tone={ok ? 'active' : 'hold'}>{ok ? 'Done' : 'Pending'}</Badge>}
    </li>
  );
  return (
    <>
      <div className="ad-card-h">
        <h2>Step 7 · Verification</h2>
      </div>
      <ul className="ad-list">
        {row('Customer account created', true, false)}
        {row('Project assigned', !!projectId, false)}
        {row('Camera configuration complete', cameraReady, cameraSkipped)}
        {row('Site photos available', photosDone, photosSkipped)}
        {row('Daily reports available', reportsDone, reportsSkipped)}
        {row('Inspections configured', inspectionsDone, inspectionsSkipped)}
        {row('Customer access verified', c.active, false)}
      </ul>
      <p className="ad-hint" style={{ marginTop: 12 }}>
        “View as customer” opens the same customer-facing screens Admin sees in the sidebar. It is not yet a per-customer
        preview: it shows the generic customer shell, not {project ? project.projectName : 'this project'} signed in as{' '}
        {c.fullName}. Building a true per-customer preview would need a small, separate backend change — ask if you want
        that added.
      </p>
      <a className="ad-btn ghost" href="/" target="_blank" rel="noreferrer">
        <Icon name="eye" /> View as customer
      </a>
    </>
  );
}

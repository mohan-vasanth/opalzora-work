import { useState, type FormEvent } from 'react';
import { friendlyMessage, isApiError } from '../../api/errors';
import { Icon } from '../../components/ui';
import { shortDate } from '../../lib/time';
import { useAsync } from '../../lib/useAsync';
import { useAdminApi } from '../adminApi';
import { Field, ProjectSelect, humanize } from '../ui/Controls';
import { useConfirm, useToast } from '../ui/Feedback';
import { Modal } from '../ui/Modal';
import type {
  AdminCamera,
  CameraConnection,
  CameraGateway,
  CameraInput,
  CameraSite,
  CameraTestResult,
  GatewayInput,
  SetupGap,
  SiteInput,
  SourceInfo,
  SourceResult,
  StreamKind,
} from '../types';
import { CODECS, CONNECTION_TYPES } from '../types';

const IDENTIFIER = /^[A-Za-z0-9][A-Za-z0-9 ._-]{0,19}$/;

/** Field errors the form can show beside a field; anything else the server says is shown once at the top. */
export function cameraFormError(e: unknown, known: string[]): { fields: Record<string, string>; general: string | null } {
  if (isApiError(e) && Object.keys(e.fieldErrors).length > 0) {
    const fields: Record<string, string> = {};
    const other: string[] = [];
    for (const [k, v] of Object.entries(e.fieldErrors)) {
      if (known.includes(k)) fields[k] = v;
      else other.push(v);
    }
    return { fields, general: other.length ? other.join(' ') : null };
  }
  if (isApiError(e, 'SERVICE_UNAVAILABLE') && e.message) return { fields: {}, general: e.message };
  return { fields: {}, general: friendlyMessage(e) };
}

export function Badge({ tone, children }: { tone: 'active' | 'plan' | 'hold' | 'off' | 'done'; children: React.ReactNode }) {
  return <span className={`ad-badge ${tone}`}>{children}</span>;
}

export const GAP_LABEL: Record<SetupGap, string> = {
  GATEWAY: 'gateway',
  SUB_SOURCE: 'sub stream',
  MAIN_SOURCE: 'main stream',
};

export const CONNECTION_LABEL: Record<CameraConnection, string> = { BROADBAND: 'Broadband', '4G': '4G', '5G': '5G', UNKNOWN: 'Unknown' };

function Alert({ children }: { children: React.ReactNode }) {
  return (
    <div className="alert bad full" role="alert">
      <Icon name="x" />
      <span>{children}</span>
    </div>
  );
}

// ------------------------------------------------------------------ camera: create / edit

/** Create (no `camera`) or edit a camera. New cameras are saved disabled; enabling is a separate, deliberate step. */
export function CameraFormModal({
  camera,
  initialProjectId,
  onClose,
  onSaved,
}: {
  camera?: AdminCamera;
  initialProjectId?: string;
  onClose(): void;
  onSaved(c: AdminCamera): void;
}) {
  const api = useAdminApi();
  const [projectId, setProjectId] = useState(initialProjectId ?? '');
  const [name, setName] = useState(camera?.name ?? '');
  const [identifier, setIdentifier] = useState(camera?.identifier ?? '');
  const [position, setPosition] = useState(camera ? String(camera.position) : '');
  const [siteId, setSiteId] = useState(camera?.site?.id ?? '');
  const [gatewayId, setGatewayId] = useState(camera?.gateway && camera.gateway.status !== 'REVOKED' ? camera.gateway.id : '');
  const [brand, setBrand] = useState(camera?.brand ?? '');
  const [model, setModel] = useState(camera?.model ?? '');
  const [codec, setCodec] = useState(camera?.codec ?? 'UNKNOWN');
  const [mainEnabled, setMainEnabled] = useState(camera?.mainEnabled ?? false);
  const [testSource, setTestSource] = useState(camera?.testSource ?? false);
  const [busy, setBusy] = useState(false);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [general, setGeneral] = useState<string | null>(null);

  const sites = useAsync(() => api.listCameraSites(), [api]);
  const gateways = useAsync(() => (siteId ? api.listCameraGateways(siteId) : Promise.resolve([] as CameraGateway[])), [api, siteId]);
  const siteOptions = (sites.data ?? []).filter((s) => s.active || s.id === camera?.site?.id);
  const gatewayOptions = (gateways.data ?? []).filter((g) => g.status !== 'REVOKED');

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const local: Record<string, string> = {};
    if (!camera && !projectId) local.projectId = 'Choose the project.';
    if (!name.trim()) local.name = 'Enter the camera name.';
    else if (name.trim().length > 60) local.name = 'Use at most 60 characters.';
    if (!IDENTIFIER.test(identifier.trim())) local.identifier = 'Use 1 to 20 letters, digits, spaces, dots, dashes or underscores.';
    if (position && (!/^\d+$/.test(position) || Number(position) < 1 || Number(position) > 99)) local.position = 'Use 1 to 99.';
    if (gatewayId && !siteId) local.gatewayId = 'Choose a site before choosing a gateway.';
    setFields(local);
    setGeneral(null);
    if (Object.keys(local).length) return;

    const body: CameraInput = {
      name: name.trim(),
      identifier: identifier.trim(),
      position: position ? Number(position) : null,
      siteId: siteId || null,
      gatewayId: gatewayId || null,
      brand: brand.trim() || null,
      model: model.trim() || null,
      codec,
      mainEnabled,
      testSource,
    };
    setBusy(true);
    try {
      onSaved(camera ? await api.updateCamera(camera.id, body) : await api.createCamera(projectId, body));
    } catch (err) {
      const f = cameraFormError(err, ['projectId', 'name', 'identifier', 'position', 'siteId', 'gatewayId', 'brand', 'model', 'codec']);
      setFields(f.fields);
      setGeneral(f.general);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={camera ? 'Edit camera' : 'Add camera'}
      wide
      onClose={onClose}
      footer={
        <>
          <button type="button" className="ad-btn ghost" onClick={onClose}>Cancel</button>
          <button type="submit" form="camera-form" className="ad-btn" disabled={busy}>
            {busy ? 'Saving…' : camera ? 'Save changes' : 'Add camera'}
          </button>
        </>
      }
    >
      <form id="camera-form" className="ad-form" onSubmit={submit} noValidate>
        {general && <Alert>{general}</Alert>}
        {camera ? (
          <p className="ad-hint full">
            Project: <b>{camera.projectName}</b> ({camera.customerName}). Use “Move” on the camera list to assign it to another project.
          </p>
        ) : (
          <div className="full">
            <ProjectSelect value={projectId} onChange={setProjectId} />
            {fields.projectId && <span className="ad-err">{fields.projectId}</span>}
          </div>
        )}
        {camera?.active && (
          <p className="ad-note full">
            This camera is enabled. Changes that would remove its gateway or require a stream it does not have are refused until you disable it.
          </p>
        )}
        <Field label="Camera name" error={fields.name}>
          {(p) => <input className="ad-in" {...p} value={name} onChange={(e) => setName(e.target.value)} maxLength={60} autoComplete="off" />}
        </Field>
        <Field label="Camera identifier" error={fields.identifier} hint="Shown to the customer, e.g. CAM 01.">
          {(p) => <input className="ad-in" {...p} value={identifier} onChange={(e) => setIdentifier(e.target.value)} maxLength={20} autoComplete="off" />}
        </Field>
        <Field label="Site" error={fields.siteId}>
          {(p) => (
            <select
              className="ad-in"
              {...p}
              value={siteId}
              disabled={sites.status !== 'success'}
              onChange={(e) => {
                setSiteId(e.target.value);
                setGatewayId('');
              }}
            >
              <option value="">{sites.status === 'loading' ? 'Loading…' : 'No site yet'}</option>
              {siteOptions.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
          )}
        </Field>
        <Field label="Gateway" error={fields.gatewayId}>
          {(p) => (
            <select className="ad-in" {...p} value={gatewayId} disabled={!siteId || gateways.status !== 'success'} onChange={(e) => setGatewayId(e.target.value)}>
              <option value="">{!siteId ? 'Choose a site first' : gateways.status === 'loading' ? 'Loading…' : 'No gateway yet'}</option>
              {gatewayOptions.map((g) => <option key={g.id} value={g.id}>{g.name} ({g.tunnelIp})</option>)}
            </select>
          )}
        </Field>
        <Field label="Brand (optional)" error={fields.brand}>
          {(p) => <input className="ad-in" {...p} value={brand} onChange={(e) => setBrand(e.target.value)} maxLength={60} autoComplete="off" />}
        </Field>
        <Field label="Model (optional)" error={fields.model}>
          {(p) => <input className="ad-in" {...p} value={model} onChange={(e) => setModel(e.target.value)} maxLength={80} autoComplete="off" />}
        </Field>
        <Field label="Video codec" error={fields.codec}>
          {(p) => (
            <select className="ad-in" {...p} value={codec} onChange={(e) => setCodec(e.target.value as typeof codec)}>
              {CODECS.map((c) => <option key={c} value={c}>{c === 'UNKNOWN' ? 'Not sure' : c}</option>)}
            </select>
          )}
        </Field>
        <Field label="Position (optional)" error={fields.position} hint={camera ? undefined : 'Leave empty to add it last.'}>
          {(p) => <input className="ad-in" {...p} inputMode="numeric" value={position} onChange={(e) => setPosition(e.target.value)} />}
        </Field>
        <label className="ad-check full">
          <input type="checkbox" checked={mainEnabled} onChange={(e) => setMainEnabled(e.target.checked)} />
          Also offer the full-quality (main) stream. Uses much more bandwidth.
        </label>
        <label className="ad-check full">
          <input type="checkbox" checked={testSource} onChange={(e) => setTestSource(e.target.checked)} />
          Test source: a demo camera that needs no gateway or stream address.
        </label>
        {!camera && <p className="ad-hint full">The camera is saved disabled. Add its stream address, then enable it from the list.</p>}
      </form>
    </Modal>
  );
}

// ------------------------------------------------------------------ camera: stream addresses (write-only)

function describe(info: SourceInfo): string {
  if (!info.configured) return 'Not set';
  const when = info.updatedAt ? `, updated ${shortDate(info.updatedAt.slice(0, 10))}` : '';
  return `Stored (key v${info.keyVersion ?? '?'}${when})`;
}

function StreamRow({
  camera,
  kind,
  info,
  storageConfigured,
  onResult,
}: {
  camera: AdminCamera;
  kind: StreamKind;
  info: SourceInfo;
  storageConfigured: boolean;
  onResult(r: SourceResult): void;
}) {
  const api = useAdminApi();
  const confirm = useConfirm();
  const toast = useToast();
  const [value, setValue] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const title = kind === 'SUB' ? 'Sub stream (used for live view)' : 'Main stream (full quality)';

  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (!value.trim()) {
      setError('Enter the camera stream address.');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const r = await api.setCameraSource(camera.id, kind, value.trim());
      setValue(''); // the address never stays in the page
      onResult(r);
      toast.success(`${kind === 'SUB' ? 'Sub' : 'Main'} stream address saved.`);
    } catch (err) {
      const f = cameraFormError(err, ['rtspUrl']);
      setError(f.fields.rtspUrl ?? f.general ?? friendlyMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const remove = async () => {
    const ok = await confirm({
      title: `Remove the ${kind === 'SUB' ? 'sub' : 'main'} stream address?`,
      message: <>The stored address for <b>{camera.name}</b> will be deleted. You would have to enter it again to use this stream.</>,
      confirmLabel: 'Remove address',
      danger: true,
    });
    if (!ok) return;
    setBusy(true);
    setError(null);
    try {
      onResult(await api.removeCameraSource(camera.id, kind));
      toast.success('Stream address removed.');
    } catch (err) {
      setError(cameraFormError(err, []).general ?? friendlyMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="ad-card" onSubmit={save} noValidate aria-label={title}>
      <div className="ad-card-h">
        <h3>{title}</h3>
        <Badge tone={info.configured ? 'active' : 'off'}>{describe(info)}</Badge>
      </div>
      <Field label={kind === 'SUB' ? 'Sub stream address' : 'Main stream address'} error={error ?? undefined} hint="rtsp://user:password@camera-address:554/path. It is stored encrypted and can never be shown again.">
        {(p) => (
          <input
            className="ad-in"
            {...p}
            type="password"
            name={`camera-${kind.toLowerCase()}-address`}
            value={value}
            onChange={(e) => setValue(e.target.value)}
            autoComplete="new-password"
            autoCapitalize="off"
            autoCorrect="off"
            spellCheck={false}
            maxLength={2048}
            placeholder={info.configured ? 'Enter a new address to replace the stored one' : 'Enter the address'}
            disabled={!storageConfigured}
          />
        )}
      </Field>
      <div className="ad-actions" style={{ marginTop: 10 }}>
        <button type="submit" className="ad-btn sm" disabled={busy || !storageConfigured}>
          {busy ? 'Saving…' : info.configured ? 'Replace address' : 'Save address'}
        </button>
        {info.configured && (
          <button type="button" className="ad-btn ghost sm" disabled={busy} onClick={() => void remove()}>
            Remove
          </button>
        )}
      </div>
    </form>
  );
}

/** Stream addresses are write-only: this dialog never receives an existing address, so it has nothing to show or prefill. */
export function CredentialsModal({
  camera,
  storageConfigured,
  onClose,
  onChanged,
}: {
  camera: AdminCamera;
  storageConfigured: boolean;
  onClose(): void;
  onChanged(): void;
}) {
  const [info, setInfo] = useState<Record<StreamKind, SourceInfo>>({ SUB: camera.subSource, MAIN: camera.mainSource });
  const kinds: StreamKind[] = camera.mainEnabled ? ['SUB', 'MAIN'] : ['SUB'];
  return (
    <Modal title={`Stream addresses — ${camera.name}`} wide onClose={onClose} footer={<button className="ad-btn" onClick={onClose}>Done</button>}>
      <div style={{ display: 'grid', gap: 14 }}>
        {!storageConfigured && (
          <p className="ad-note">Credential storage is not configured on the server, so addresses cannot be saved yet. Ask whoever runs the server to set the camera encryption key.</p>
        )}
        <p className="ad-hint">
          Use a read-only camera account. If the password contains special characters, encode them (for example @ as %40).
        </p>
        {kinds.map((k) => (
          <StreamRow
            key={k}
            camera={camera}
            kind={k}
            info={info[k]}
            storageConfigured={storageConfigured}
            onResult={(r) => {
              setInfo((cur) => ({ ...cur, [r.kind]: { configured: r.configured, keyVersion: r.keyVersion, updatedAt: r.updatedAt } }));
              onChanged();
            }}
          />
        ))}
        {!camera.mainEnabled && <p className="ad-hint">The main stream is off for this camera. Turn it on in Edit if you want to store a main stream address.</p>}
      </div>
    </Modal>
  );
}

// ------------------------------------------------------------------ camera: move, check result

export function MoveCameraModal({ camera, onClose, onSaved }: { camera: AdminCamera; onClose(): void; onSaved(c: AdminCamera): void }) {
  const api = useAdminApi();
  const [projectId, setProjectId] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!projectId) return setError('Choose the project.');
    if (projectId === camera.projectId) return setError('The camera is already in this project.');
    setBusy(true);
    setError(null);
    try {
      onSaved(await api.moveCamera(camera.id, projectId));
    } catch (err) {
      const f = cameraFormError(err, ['projectId']);
      setError(f.fields.projectId ?? f.general);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={`Move ${camera.name}`}
      onClose={onClose}
      footer={
        <>
          <button type="button" className="ad-btn ghost" onClick={onClose}>Cancel</button>
          <button type="submit" form="move-form" className="ad-btn" disabled={busy}>{busy ? 'Moving…' : 'Move camera'}</button>
        </>
      }
    >
      <form id="move-form" onSubmit={submit} noValidate style={{ display: 'grid', gap: 12 }}>
        {error && <Alert>{error}</Alert>}
        <p>
          Now in <b>{camera.projectName}</b> ({camera.customerName}).
        </p>
        <ProjectSelect value={projectId} onChange={setProjectId} label="Move to project" />
        <p className="ad-note">
          The camera is placed last in the new project and <b>disabled</b>, so the new customer sees nothing until you enable it there.
        </p>
      </form>
    </Modal>
  );
}

const CHECK_LABEL: Record<string, string> = {
  CREDENTIAL_STORAGE: 'Credential storage',
  TEST_SOURCE: 'Test source',
  GATEWAY: 'Gateway',
  SUB_SOURCE: 'Sub stream address',
  MAIN_SOURCE: 'Main stream address',
};

export function TestResultModal({ camera, result, onClose }: { camera: AdminCamera; result: CameraTestResult; onClose(): void }) {
  return (
    <Modal title={`Setup check — ${camera.name}`} onClose={onClose} footer={<button className="ad-btn" onClick={onClose}>Close</button>}>
      <div style={{ display: 'grid', gap: 12 }}>
        <p>
          <Badge tone={result.ready ? 'active' : 'hold'}>{result.ready ? 'Setup complete' : 'Setup incomplete'}</Badge>
        </p>
        <ul className="ad-list" aria-label="Setup checks">
          {result.checks.map((c) => (
            <li key={c.name}>
              <div className="grow">
                <b>{CHECK_LABEL[c.name] ?? humanize(c.name)}</b>
                <small>{c.message}</small>
              </div>
              <Badge tone={c.ok ? 'active' : 'hold'}>{c.ok ? 'OK' : 'Needs attention'}</Badge>
            </li>
          ))}
        </ul>
        <p className="ad-note">
          This checks the saved configuration only. No camera or gateway was contacted, because live video testing arrives with the gateway phase.
        </p>
      </div>
    </Modal>
  );
}

// ------------------------------------------------------------------ gateway agent token (shown once)

/**
 * Shows a gateway's agent token exactly once. The value lives only in the parent's React state: it is never written to
 * browser storage, the URL or the console, and it is gone when this dialog is closed.
 */
export function AgentTokenDialog({ gatewayName, token, onClose }: { gatewayName: string; token: string; onClose(): void }) {
  const toast = useToast();
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(token);
      setCopied(true);
    } catch {
      toast.info('Copy is not available here. Select the token and copy it manually.');
    }
  };
  return (
    <Modal
      title="Gateway agent token"
      onClose={onClose}
      closeOnBackdrop={false}
      footer={
        <button className="ad-btn" data-autofocus onClick={onClose}>
          I have saved it
        </button>
      }
    >
      <p style={{ lineHeight: 1.55 }}>
        Put this token in the agent configuration of <b>{gatewayName}</b>. <b>It is shown only once</b> and cannot be viewed again. Any token issued
        earlier for this gateway has stopped working.
      </p>
      <div className="ad-secret" data-testid="agent-token" style={{ margin: '14px 0', fontSize: 16 }}>
        {token}
      </div>
      <button className="ad-btn ghost" onClick={copy}>
        <Icon name="check" /> {copied ? 'Copied' : 'Copy token'}
      </button>
    </Modal>
  );
}

// ------------------------------------------------------------------ sites and gateways

export function SiteFormModal({ site, onClose, onSaved }: { site?: CameraSite; onClose(): void; onSaved(s: CameraSite): void }) {
  const api = useAdminApi();
  const [name, setName] = useState(site?.name ?? '');
  const [location, setLocation] = useState(site?.location ?? '');
  const [connectionType, setConnectionType] = useState<CameraConnection>(site?.connectionType ?? 'BROADBAND');
  const [active, setActive] = useState(site?.active ?? true);
  const [busy, setBusy] = useState(false);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [general, setGeneral] = useState<string | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const local: Record<string, string> = {};
    if (!name.trim()) local.name = 'Enter the site name.';
    else if (name.trim().length > 80) local.name = 'Use at most 80 characters.';
    if (location.trim().length > 200) local.location = 'Use at most 200 characters.';
    setFields(local);
    setGeneral(null);
    if (Object.keys(local).length) return;
    const body: SiteInput = { name: name.trim(), location: location.trim() || null, connectionType, active };
    setBusy(true);
    try {
      onSaved(site ? await api.updateCameraSite(site.id, body) : await api.createCameraSite(body));
    } catch (err) {
      const f = cameraFormError(err, ['name', 'location', 'connectionType']);
      setFields(f.fields);
      setGeneral(f.general);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={site ? 'Edit site' : 'Add site'}
      onClose={onClose}
      footer={
        <>
          <button type="button" className="ad-btn ghost" onClick={onClose}>Cancel</button>
          <button type="submit" form="site-form" className="ad-btn" disabled={busy}>{busy ? 'Saving…' : site ? 'Save changes' : 'Add site'}</button>
        </>
      }
    >
      <form id="site-form" className="ad-form" onSubmit={submit} noValidate>
        {general && <Alert>{general}</Alert>}
        <Field label="Site name" error={fields.name} className="full">
          {(p) => <input className="ad-in" {...p} value={name} onChange={(e) => setName(e.target.value)} maxLength={80} autoComplete="off" />}
        </Field>
        <Field label="Location (optional)" error={fields.location} className="full">
          {(p) => <input className="ad-in" {...p} value={location} onChange={(e) => setLocation(e.target.value)} maxLength={200} autoComplete="off" />}
        </Field>
        <Field label="Internet connection" error={fields.connectionType}>
          {(p) => (
            <select className="ad-in" {...p} value={connectionType} onChange={(e) => setConnectionType(e.target.value as CameraConnection)}>
              {CONNECTION_TYPES.map((c) => <option key={c} value={c}>{CONNECTION_LABEL[c]}</option>)}
            </select>
          )}
        </Field>
        {site && (
          <label className="ad-check">
            <input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} />
            Site is active
          </label>
        )}
      </form>
    </Modal>
  );
}

export function GatewayFormModal({
  site,
  gateway,
  onClose,
  onSaved,
}: {
  site: Pick<CameraSite, 'id' | 'name'>;
  gateway?: CameraGateway;
  onClose(): void;
  onSaved(g: CameraGateway): void;
}) {
  const api = useAdminApi();
  const [name, setName] = useState(gateway?.name ?? '');
  const [tunnelIp, setTunnelIp] = useState(gateway?.tunnelIp ?? '');
  const [key, setKey] = useState(gateway?.wgPublicKey ?? '');
  const [busy, setBusy] = useState(false);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [general, setGeneral] = useState<string | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const local: Record<string, string> = {};
    if (!name.trim()) local.name = 'Enter the gateway name.';
    if (!tunnelIp.trim()) local.tunnelIp = 'Enter the tunnel address.';
    else if (!/^(\d{1,3}\.){3}\d{1,3}$/.test(tunnelIp.trim())) local.tunnelIp = 'Enter an IPv4 address such as 10.8.0.11.';
    if (key.trim() && !/^[A-Za-z0-9+/]{43}=$/.test(key.trim())) local.wgPublicKey = 'A WireGuard public key is 44 characters of base64 ending with =.';
    setFields(local);
    setGeneral(null);
    if (Object.keys(local).length) return;
    const body: GatewayInput = { name: name.trim(), tunnelIp: tunnelIp.trim(), wgPublicKey: key.trim() || null };
    setBusy(true);
    try {
      onSaved(gateway ? await api.updateCameraGateway(gateway.id, body) : await api.registerCameraGateway(site.id, body));
    } catch (err) {
      const f = cameraFormError(err, ['name', 'tunnelIp', 'wgPublicKey']);
      setFields(f.fields);
      setGeneral(f.general);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={gateway ? `Edit gateway — ${gateway.name}` : `Add gateway — ${site.name}`}
      onClose={onClose}
      footer={
        <>
          <button type="button" className="ad-btn ghost" onClick={onClose}>Cancel</button>
          <button type="submit" form="gateway-form" className="ad-btn" disabled={busy}>{busy ? 'Saving…' : gateway ? 'Save changes' : 'Add gateway'}</button>
        </>
      }
    >
      <form id="gateway-form" className="ad-form" onSubmit={submit} noValidate>
        {general && <Alert>{general}</Alert>}
        <Field label="Gateway name" error={fields.name} className="full">
          {(p) => <input className="ad-in" {...p} value={name} onChange={(e) => setName(e.target.value)} maxLength={60} autoComplete="off" />}
        </Field>
        <Field label="Tunnel address" error={fields.tunnelIp} hint="A private address such as 10.8.0.11, unique per gateway.">
          {(p) => <input className="ad-in" {...p} value={tunnelIp} onChange={(e) => setTunnelIp(e.target.value)} maxLength={45} autoComplete="off" inputMode="decimal" />}
        </Field>
        <Field label="WireGuard public key (optional)" error={fields.wgPublicKey} hint="The public key only. Never paste a private key here.">
          {(p) => <input className="ad-in" {...p} value={key} onChange={(e) => setKey(e.target.value)} maxLength={44} autoComplete="off" spellCheck={false} />}
        </Field>
        <p className="ad-hint full">The gateway is recorded as “Pending”. It comes online once the site agent is installed in a later phase.</p>
      </form>
    </Modal>
  );
}

import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/errors';
import { adminCamera, AGENT_TOKEN, cameraGateway, cameraSite, makeAdminApi } from '../test/fakeAdminApi';
import { renderAdminAt, userOf } from '../test/renderAdmin';

const SECRET = 'rtsp://viewer:Zq7-Distinct-Passw0rd@192.168.1.64:554/Streaming/Channels/102';

afterEach(() => vi.restoreAllMocks());

async function openPage(api = makeAdminApi()) {
  const user = userEvent.setup();
  renderAdminAt('/admin/cameras', userOf('ADMIN'), api);
  expect(await screen.findByRole('table', { name: 'Cameras' })).toBeInTheDocument();
  return { api, user };
}

describe('who can open the Cameras screen', () => {
  it('lists every camera with its setup and customer visibility', async () => {
    await openPage();
    const table = screen.getByRole('table', { name: 'Cameras' });
    const front = within(table).getByText('Front gate').closest('tr')!;
    expect(within(front).getByText('Ready')).toBeInTheDocument();
    expect(within(front).getByText('Enabled')).toBeInTheDocument();
    expect(within(front).getByText('Hyderabad Plot 12')).toBeInTheDocument();
    expect(within(front).getByText('Mini PC 1')).toBeInTheDocument();
    expect(within(front).getByText('Raman Residence')).toBeInTheDocument();
    const back = within(table).getByText('Back yard').closest('tr')!;
    expect(within(back).getByText('Incomplete')).toBeInTheDocument();
    expect(within(back).getByText('Needs gateway, sub stream')).toBeInTheDocument();
    expect(within(back).getByText('Disabled')).toBeInTheDocument();
    // the screen is reachable from the admin menu
    expect(within(screen.getByRole('navigation', { name: 'Admin sections' })).getByRole('link', { name: 'Cameras' })).toHaveAttribute('href', '/admin/cameras');
    // no stream address is ever on the list
    expect(document.body.textContent).not.toMatch(/rtsp/i);
  });

  it('a customer is sent to the customer portal and no admin camera API is called', async () => {
    const api = makeAdminApi();
    renderAdminAt('/admin/cameras', userOf('CUSTOMER'), api);
    expect(await screen.findByText('No project is linked to your account yet')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Cameras' })).not.toBeInTheDocument();
    for (const fn of Object.values(api)) expect(fn).not.toHaveBeenCalled();
  });

  it('a signed-out visitor is sent to sign-in and no admin API is called', async () => {
    const api = makeAdminApi();
    renderAdminAt('/admin/cameras', null, api);
    expect(await screen.findByText('SIGN IN')).toBeInTheDocument();
    for (const fn of Object.values(api)) expect(fn).not.toHaveBeenCalled();
  });
});

describe('states and notices', () => {
  it('says plainly that streaming is not on yet and that credential storage is missing', async () => {
    const api = makeAdminApi({ getCameraSettings: async () => ({ streamingEnabled: false, credentialStorageConfigured: false }) });
    await openPage(api);
    expect(await screen.findByText('Live streaming is not switched on yet.')).toBeInTheDocument();
    expect(screen.getByText('Credential storage is not configured on the server.')).toBeInTheDocument();
  });

  it('explains that customers cannot see any camera while streaming is off', async () => {
    await openPage();
    const note = (await screen.findByText('Live streaming is not switched on yet.')).closest('p')!;
    expect(note).toHaveTextContent('Customers cannot see any camera while it is off.');
    expect(note).toHaveTextContent('they appear in the customer’s Live View once streaming is switched on');
    expect(note).not.toHaveTextContent('video stays unavailable');
  });

  it('shows no warning when everything is configured', async () => {
    await openPage(makeAdminApi({ getCameraSettings: async () => ({ streamingEnabled: true, credentialStorageConfigured: true }) }));
    await waitFor(() => expect(screen.queryByRole('note')).not.toBeInTheDocument());
  });

  it('shows an empty state, and a retry when the list cannot be loaded', async () => {
    const listCameras = vi.fn().mockRejectedValueOnce(new ApiError('SERVER', 'boom', 500)).mockResolvedValue({ items: [], total: 0, page: 0, size: 20 });
    const user = userEvent.setup();
    renderAdminAt('/admin/cameras', userOf('ADMIN'), makeAdminApi({ listCameras }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong');
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('No cameras yet')).toBeInTheDocument();
  });

  it('filters by search text, visibility and project', async () => {
    const { api, user } = await openPage();
    await user.type(screen.getByLabelText('Search camera, project or site'), 'back');
    await waitFor(() => expect(api.listCameras).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'back', page: 0 })));
    await user.selectOptions(screen.getByLabelText('Customer visibility'), 'false');
    await waitFor(() => expect(api.listCameras).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'back', active: false })));
    await user.selectOptions(screen.getByLabelText('Project'), 'p-1');
    await waitFor(() => expect(api.listCameras).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'back', projectId: 'p-1', active: false, page: 0 })));
    expect(screen.getByText('Back yard')).toBeInTheDocument();
    expect(screen.queryByText('Front gate')).not.toBeInTheDocument();
  });

  it('says so when no camera matches the filters', async () => {
    const listCameras = vi.fn().mockImplementation(async (q: { projectId?: string }) => ({ items: q.projectId ? [] : [adminCamera()], total: q.projectId ? 0 : 1, page: 0, size: 20 }));
    const { user } = await openPage(makeAdminApi({ listCameras }));
    await user.selectOptions(screen.getByLabelText('Project'), 'p-2');
    expect(await screen.findByText('No cameras match these filters')).toBeInTheDocument();
  });
});

describe('add and edit a camera', () => {
  it('validates in the browser before calling the API', async () => {
    const { api, user } = await openPage();
    await user.click(screen.getByRole('button', { name: /Add camera/ }));
    const dialog = screen.getByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Add camera' }));
    expect(within(dialog).getByText('Choose the project.')).toBeInTheDocument();
    expect(within(dialog).getByText('Enter the camera name.')).toBeInTheDocument();
    expect(within(dialog).getByText(/Use 1 to 20 letters/)).toBeInTheDocument();
    expect(api.createCamera).not.toHaveBeenCalled();
  });

  it('adds a camera (saved disabled) and then asks for its stream address', async () => {
    const { api, user } = await openPage();
    await user.click(screen.getByRole('button', { name: /Add camera/ }));
    const dialog = screen.getByRole('dialog');
    await user.selectOptions(await within(dialog).findByLabelText('Project'), 'p-1');
    await user.type(within(dialog).getByLabelText('Camera name'), '  Side lane ');
    await user.type(within(dialog).getByLabelText('Camera identifier'), 'CAM 03');
    await user.selectOptions(await within(dialog).findByLabelText('Site'), 's-1');
    await user.selectOptions(await within(dialog).findByLabelText('Gateway'), 'g-1');
    await user.selectOptions(within(dialog).getByLabelText('Video codec'), 'H265');
    await user.click(within(dialog).getByRole('button', { name: 'Add camera' }));

    await waitFor(() => expect(api.createCamera).toHaveBeenCalledTimes(1));
    expect(api.createCamera).toHaveBeenCalledWith('p-1', {
      name: 'Side lane', identifier: 'CAM 03', position: null, siteId: 's-1', gatewayId: 'g-1', brand: null, model: null, codec: 'H265', mainEnabled: false, testSource: false,
    });
    expect(await screen.findByRole('dialog', { name: /Stream addresses — Side lane/ })).toBeInTheDocument();
  });

  it('shows the server’s duplicate-identifier message beside the field', async () => {
    const createCamera = vi.fn().mockRejectedValue(new ApiError('VALIDATION_FAILED', 'x', 400, { identifier: 'This project already has a camera with this identifier.' }));
    const { user } = await openPage(makeAdminApi({ createCamera }));
    await user.click(screen.getByRole('button', { name: /Add camera/ }));
    const dialog = screen.getByRole('dialog');
    await user.selectOptions(await within(dialog).findByLabelText('Project'), 'p-1');
    await user.type(within(dialog).getByLabelText('Camera name'), 'Dup');
    await user.type(within(dialog).getByLabelText('Camera identifier'), 'CAM 01');
    await user.click(within(dialog).getByRole('button', { name: 'Add camera' }));
    expect(await within(dialog).findByText('This project already has a camera with this identifier.')).toBeInTheDocument();
  });

  it('edits a camera with its current values filled in', async () => {
    const { api, user } = await openPage();
    await user.click(screen.getByRole('button', { name: 'Edit Front gate' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit camera' });
    expect(within(dialog).getByLabelText('Camera name')).toHaveValue('Front gate');
    expect(within(dialog).getByLabelText('Camera identifier')).toHaveValue('CAM 01');
    expect(within(dialog).getByLabelText('Brand (optional)')).toHaveValue('Hikvision');
    await waitFor(() => expect(within(dialog).getByLabelText('Site')).toHaveValue('s-1'));
    await waitFor(() => expect(within(dialog).getByLabelText('Gateway')).toHaveValue('g-1'));
    expect(within(dialog).getByText(/This camera is enabled\./)).toBeInTheDocument();

    await user.clear(within(dialog).getByLabelText('Camera name'));
    await user.type(within(dialog).getByLabelText('Camera name'), 'Front gate 2');
    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }));
    await waitFor(() => expect(api.updateCamera).toHaveBeenCalledWith('cam-1', expect.objectContaining({ name: 'Front gate 2', identifier: 'CAM 01', siteId: 's-1', gatewayId: 'g-1', codec: 'H264' })));
  });

  it('shows a refusal that has no field (an enabled camera losing its gateway) at the top of the form', async () => {
    const reason = 'This camera is enabled. Disable it before making this change: it needs a usable gateway of the camera’s site.';
    const updateCamera = vi.fn().mockRejectedValue(new ApiError('CONFLICT', reason, 409, { setup: reason })); // the server repeats the message under "setup"
    const { user } = await openPage(makeAdminApi({ updateCamera }));
    await user.click(screen.getByRole('button', { name: 'Edit Front gate' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit camera' });
    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Disable it before making this change');
  });
});

describe('enable, disable and move', () => {
  it('while streaming is off, asks before enabling, says the customer will not see it yet, and enables on confirm', async () => {
    const { api, user } = await openPage(); // the default fake reports streaming off
    await screen.findByText('Live streaming is not switched on yet.');
    await user.click(screen.getByRole('button', { name: 'Enable Back yard' }));
    const dialog = screen.getByRole('dialog', { name: 'Enable Back yard?' });
    expect(dialog).toHaveTextContent('Live streaming is off, so Priya Raman will not see Back yard yet.');
    expect(dialog).toHaveTextContent('appears in the Live View of Raman Residence once streaming is switched on');
    expect(api.setCameraActive).not.toHaveBeenCalled();
    await user.click(within(dialog).getByRole('button', { name: 'Enable camera' }));
    await waitFor(() => expect(api.setCameraActive).toHaveBeenCalledWith('cam-2', true));
    expect(await screen.findByText('Back yard enabled.')).toBeInTheDocument();
  });

  it('while streaming is on, says the customer will see the camera', async () => {
    const api = makeAdminApi({ getCameraSettings: async () => ({ streamingEnabled: true, credentialStorageConfigured: true }) });
    const { user } = await openPage(api);
    await waitFor(() => expect(api.getCameraSettings).toHaveBeenCalled());
    await waitFor(() => expect(screen.queryByText('Live streaming is not switched on yet.')).not.toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: 'Enable Back yard' }));
    const dialog = screen.getByRole('dialog', { name: 'Enable Back yard?' });
    expect(dialog).toHaveTextContent('Priya Raman will see Back yard in the Live View of Raman Residence.');
    expect(dialog).not.toHaveTextContent('will not see');
  });

  it('does nothing when the confirmation is cancelled', async () => {
    const { api, user } = await openPage();
    await user.click(screen.getByRole('button', { name: 'Disable Front gate' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));
    expect(api.setCameraActive).not.toHaveBeenCalled();
  });

  it('disables on confirm', async () => {
    const { api, user } = await openPage();
    await user.click(screen.getByRole('button', { name: 'Disable Front gate' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Disable camera' }));
    await waitFor(() => expect(api.setCameraActive).toHaveBeenCalledWith('cam-1', false));
  });

  it('shows the server’s reason when a camera is not ready to be enabled', async () => {
    const setCameraActive = vi.fn().mockRejectedValue(new ApiError('CONFLICT', 'This camera is not ready to be enabled: it needs the sub stream address.', 409, { setup: 'x' }));
    const { user } = await openPage(makeAdminApi({ setCameraActive }));
    await user.click(screen.getByRole('button', { name: 'Enable Back yard' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Enable camera' }));
    expect(await screen.findByText('This camera is not ready to be enabled: it needs the sub stream address.')).toBeInTheDocument();
  });

  it('moves a camera to another project and says it becomes disabled', async () => {
    const { api, user } = await openPage();
    await user.click(screen.getByRole('button', { name: 'Move Front gate to another project' }));
    const dialog = screen.getByRole('dialog', { name: 'Move Front gate' });
    expect(dialog).toHaveTextContent('disabled');
    await user.click(within(dialog).getByRole('button', { name: 'Move camera' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Choose the project.');
    await user.selectOptions(await within(dialog).findByLabelText('Move to project'), 'p-1');
    await user.click(within(dialog).getByRole('button', { name: 'Move camera' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('already in this project');
    expect(api.moveCamera).not.toHaveBeenCalled();
    await user.selectOptions(within(dialog).getByLabelText('Move to project'), 'p-2');
    await user.click(within(dialog).getByRole('button', { name: 'Move camera' }));
    await waitFor(() => expect(api.moveCamera).toHaveBeenCalledWith('cam-1', 'p-2'));
  });
});

describe('stream addresses are write-only', () => {
  const open = async (api = makeAdminApi(), camera = 'Back yard') => {
    const ctx = await openPage(api);
    await ctx.user.click(screen.getByRole('button', { name: `Stream addresses for ${camera}` }));
    return { ...ctx, dialog: screen.getByRole('dialog', { name: new RegExp(`Stream addresses — ${camera}`) }) };
  };

  it('never prefills the field, hides what is typed, and tells the browser not to remember it', async () => {
    const { dialog } = await open(makeAdminApi({ listCameras: async () => ({ items: [adminCamera({ name: 'Front gate' })], total: 1, page: 0, size: 20 }) }), 'Front gate');
    const input = within(dialog).getByLabelText('Sub stream address');
    expect(input).toHaveAttribute('type', 'password');
    expect(input).toHaveAttribute('autocomplete', 'new-password');
    expect(input).toHaveValue('');
    // an address is already stored: the screen says so, but cannot show it
    expect(within(dialog).getByText(/Stored \(key v1/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Replace address' })).toBeInTheDocument();
    expect(within(dialog).queryByLabelText('Main stream address')).not.toBeInTheDocument();
  });

  it('saves the address, clears the field, and keeps it out of the page, storage and console', async () => {
    const log = vi.spyOn(console, 'log');
    const warn = vi.spyOn(console, 'warn');
    const error = vi.spyOn(console, 'error');
    const { api, user, dialog } = await open();
    const input = within(dialog).getByLabelText('Sub stream address');
    await user.type(input, SECRET);
    await user.click(within(dialog).getByRole('button', { name: 'Save address' }));

    await waitFor(() => expect(api.setCameraSource).toHaveBeenCalledWith('cam-2', 'SUB', SECRET));
    await waitFor(() => expect(input).toHaveValue(''));
    expect(await within(dialog).findByText(/Stored \(key v1/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Replace address' })).toBeInTheDocument();

    const page = document.body.innerHTML + document.body.textContent;
    expect(page).not.toContain('Zq7-Distinct-Passw0rd');
    expect(page).not.toContain('192.168.1.64');
    expect(JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage })).not.toContain('Zq7-Distinct');
    for (const spy of [log, warn, error]) expect(JSON.stringify(spy.mock.calls)).not.toContain('Zq7-Distinct');
    // the list behind the dialog was refreshed
    await waitFor(() => expect((api.listCameras as ReturnType<typeof vi.fn>).mock.calls.length).toBeGreaterThan(1));
  });

  it('shows the server’s validation message without repeating the address', async () => {
    const setCameraSource = vi.fn().mockRejectedValue(new ApiError('VALIDATION_FAILED', 'x', 400, { rtspUrl: 'Start the address with rtsp:// or rtsps://.' }));
    const { user, dialog } = await open(makeAdminApi({ setCameraSource }));
    await user.type(within(dialog).getByLabelText('Sub stream address'), 'http://viewer:Zq7-Distinct-Passw0rd@10.0.0.1/x');
    await user.click(within(dialog).getByRole('button', { name: 'Save address' }));
    expect(await within(dialog).findByText('Start the address with rtsp:// or rtsps://.')).toBeInTheDocument();
    expect(dialog.textContent).not.toContain('Zq7-Distinct');
  });

  it('refuses an empty address without calling the API', async () => {
    const { api, user, dialog } = await open();
    await user.click(within(dialog).getByRole('button', { name: 'Save address' }));
    expect(within(dialog).getByText('Enter the camera stream address.')).toBeInTheDocument();
    expect(api.setCameraSource).not.toHaveBeenCalled();
  });

  it('removes a stored address only after confirmation', async () => {
    const { api, user, dialog } = await open(makeAdminApi({ listCameras: async () => ({ items: [adminCamera({ name: 'Front gate' })], total: 1, page: 0, size: 20 }) }), 'Front gate');
    await user.click(within(dialog).getByRole('button', { name: 'Remove' }));
    const confirm = screen.getByRole('dialog', { name: /Remove the sub stream address/ });
    await user.click(within(confirm).getByRole('button', { name: 'Cancel' }));
    expect(api.removeCameraSource).not.toHaveBeenCalled();
    await user.click(within(dialog).getByRole('button', { name: 'Remove' }));
    await user.click(within(screen.getByRole('dialog', { name: /Remove the sub stream address/ })).getByRole('button', { name: 'Remove address' }));
    await waitFor(() => expect(api.removeCameraSource).toHaveBeenCalledWith('cam-1', 'SUB'));
    expect(await within(dialog).findByText('Not set')).toBeInTheDocument();
  });

  it('offers the main stream only for cameras that use it', async () => {
    const withMain = adminCamera({ name: 'Gate', mainEnabled: true });
    const { dialog } = await open(makeAdminApi({ listCameras: async () => ({ items: [withMain], total: 1, page: 0, size: 20 }) }), 'Gate');
    expect(within(dialog).getByLabelText('Main stream address')).toHaveAttribute('type', 'password');
  });

  it('cannot save when credential storage is not configured', async () => {
    const api = makeAdminApi({ getCameraSettings: async () => ({ streamingEnabled: false, credentialStorageConfigured: false }) });
    const { dialog } = await open(api);
    expect(within(dialog).getByLabelText('Sub stream address')).toBeDisabled();
    expect(within(dialog).getByRole('button', { name: 'Save address' })).toBeDisabled();
    expect(within(dialog).getByText(/cannot be saved yet/)).toBeInTheDocument();
  });

  it('closing the dialog leaves nothing typed behind', async () => {
    const { user, dialog } = await open();
    await user.type(within(dialog).getByLabelText('Sub stream address'), SECRET);
    await user.click(within(dialog).getByRole('button', { name: 'Done' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(document.body.innerHTML).not.toContain('Zq7-Distinct');
    await user.click(screen.getByRole('button', { name: 'Stream addresses for Back yard' }));
    expect(screen.getByLabelText('Sub stream address')).toHaveValue('');
  });
});

describe('setup check', () => {
  it('runs the configuration check and says no camera was contacted', async () => {
    const testCamera = vi.fn().mockResolvedValue({
      mode: 'CONFIGURATION_ONLY', ready: false, liveTest: 'NOT_AVAILABLE_YET',
      checks: [{ name: 'GATEWAY', ok: false, message: 'No gateway is assigned.' }, { name: 'SUB_SOURCE', ok: false, message: 'The sub stream address is not set.' }],
    });
    const { user } = await openPage(makeAdminApi({ testCamera }));
    await user.click(screen.getByRole('button', { name: 'Check setup of Back yard' }));
    const dialog = await screen.findByRole('dialog', { name: 'Setup check — Back yard' });
    expect(testCamera).toHaveBeenCalledWith('cam-2');
    expect(within(dialog).getByText('Setup incomplete')).toBeInTheDocument();
    expect(within(dialog).getByText('No gateway is assigned.')).toBeInTheDocument();
    expect(dialog).toHaveTextContent('No camera or gateway was contacted');
  });
});

describe('sites and gateways', () => {
  const openSites = async (api = makeAdminApi()) => {
    const ctx = await openPage(api);
    await ctx.user.click(screen.getByRole('tab', { name: /Sites/ }));
    expect(await screen.findByRole('table', { name: 'Sites' })).toBeInTheDocument();
    return ctx;
  };

  it('lists sites with their connection and counts, and gateways with their status', async () => {
    await openSites();
    const sites = screen.getByRole('table', { name: 'Sites' });
    const plot = within(sites).getByText('Hyderabad Plot 12').closest('tr')!;
    expect(within(plot).getByText('Broadband')).toBeInTheDocument();
    expect(within(plot).getByText('Active')).toBeInTheDocument();
    const gateways = screen.getByRole('table', { name: 'Gateways' });
    const mini1 = within(gateways).getByText('Mini PC 1').closest('tr')!;
    expect(within(mini1).getByText('10.8.0.11')).toBeInTheDocument();
    expect(within(mini1).getByText('Pending')).toBeInTheDocument();
    const mini2 = within(gateways).getByText('Mini PC 2').closest('tr')!;
    expect(within(mini2).getByText('Revoked')).toBeInTheDocument();
    expect(within(mini2).getByRole('button', { name: 'Revoke gateway Mini PC 2' })).toBeDisabled();
    expect(within(mini2).getByRole('button', { name: 'Edit gateway Mini PC 2' })).toBeDisabled();
  });

  it('adds a site, validating the name first', async () => {
    const { api, user } = await openSites();
    await user.click(screen.getByRole('button', { name: /Add site/ }));
    const dialog = screen.getByRole('dialog', { name: 'Add site' });
    await user.click(within(dialog).getByRole('button', { name: 'Add site' }));
    expect(within(dialog).getByText('Enter the site name.')).toBeInTheDocument();
    expect(api.createCameraSite).not.toHaveBeenCalled();
    await user.type(within(dialog).getByLabelText('Site name'), 'Pune Site');
    await user.selectOptions(within(dialog).getByLabelText('Internet connection'), '4G');
    await user.click(within(dialog).getByRole('button', { name: 'Add site' }));
    await waitFor(() => expect(api.createCameraSite).toHaveBeenCalledWith({ name: 'Pune Site', location: null, connectionType: '4G', active: true }));
  });

  it('shows a duplicate-name message from the server', async () => {
    const createCameraSite = vi.fn().mockRejectedValue(new ApiError('CONFLICT', 'x', 409, { name: 'A site with this name already exists.' }));
    const { user } = await openSites(makeAdminApi({ createCameraSite }));
    await user.click(screen.getByRole('button', { name: /Add site/ }));
    const dialog = screen.getByRole('dialog');
    await user.type(within(dialog).getByLabelText('Site name'), 'Hyderabad Plot 12');
    await user.click(within(dialog).getByRole('button', { name: 'Add site' }));
    expect(await within(dialog).findByText('A site with this name already exists.')).toBeInTheDocument();
  });

  it('adds a gateway to a site and rejects a malformed address in the browser', async () => {
    const { api, user } = await openSites();
    await user.click(screen.getByRole('button', { name: 'Add gateway to Chennai Yard' }));
    const dialog = screen.getByRole('dialog', { name: 'Add gateway — Chennai Yard' });
    await user.type(within(dialog).getByLabelText('Gateway name'), 'Mini PC 3');
    await user.type(within(dialog).getByLabelText('Tunnel address'), 'gateway.local');
    await user.type(within(dialog).getByLabelText('WireGuard public key (optional)'), 'short');
    await user.click(within(dialog).getByRole('button', { name: 'Add gateway' }));
    expect(within(dialog).getByText('Enter an IPv4 address such as 10.8.0.11.')).toBeInTheDocument();
    expect(within(dialog).getByText(/44 characters of base64/)).toBeInTheDocument();
    expect(api.registerCameraGateway).not.toHaveBeenCalled();

    await user.clear(within(dialog).getByLabelText('Tunnel address'));
    await user.type(within(dialog).getByLabelText('Tunnel address'), '10.8.0.13');
    await user.clear(within(dialog).getByLabelText('WireGuard public key (optional)'));
    await user.click(within(dialog).getByRole('button', { name: 'Add gateway' }));
    await waitFor(() => expect(api.registerCameraGateway).toHaveBeenCalledWith('s-2', { name: 'Mini PC 3', tunnelIp: '10.8.0.13', wgPublicKey: null }));
  });

  it('revokes a gateway only after confirmation and warns about its cameras', async () => {
    const { api, user } = await openSites();
    await user.click(screen.getByRole('button', { name: 'Revoke gateway Mini PC 1' }));
    const dialog = screen.getByRole('dialog', { name: 'Revoke Mini PC 1?' });
    expect(dialog).toHaveTextContent('1 camera using it will be disabled');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(api.revokeCameraGateway).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: 'Revoke gateway Mini PC 1' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Revoke gateway' }));
    await waitFor(() => expect(api.revokeCameraGateway).toHaveBeenCalledWith('g-1'));
  });

  it('shows an empty state when there are no sites', async () => {
    const { user } = await openPage(makeAdminApi({ listCameraSites: async () => [], listCameraGateways: async () => [] }));
    await user.click(screen.getByRole('tab', { name: /Sites/ }));
    expect(await screen.findByText('No sites yet')).toBeInTheDocument();
    expect(screen.queryByRole('table', { name: 'Gateways' })).not.toBeInTheDocument();
  });

  it('does not offer a gateway for an inactive site', async () => {
    const api = makeAdminApi({ listCameraSites: async () => [cameraSite({ active: false })], listCameraGateways: async () => [cameraGateway()] });
    await openSites(api);
    expect(screen.getByRole('button', { name: 'Add gateway to Hyderabad Plot 12' })).toBeDisabled();
  });
});

describe('gateway agent token', () => {
  const openSites = async (api = makeAdminApi()) => {
    const ctx = await openPage(api);
    await ctx.user.click(screen.getByRole('tab', { name: /Sites/ }));
    expect(await screen.findByRole('table', { name: 'Gateways' })).toBeInTheDocument();
    return ctx;
  };

  it('asks before generating, because the old token stops working, and does nothing if cancelled', async () => {
    const { api, user } = await openSites();
    await user.click(screen.getByRole('button', { name: 'Agent token for Mini PC 1' }));
    const dialog = screen.getByRole('dialog', { name: 'Generate a new agent token for Mini PC 1?' });
    expect(dialog).toHaveTextContent('stops working immediately');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(api.issueGatewayToken).not.toHaveBeenCalled();
  });

  it('shows the new token once, keeps it out of storage and the console, and forgets it when closed', async () => {
    const log = vi.spyOn(console, 'log');
    const { api, user } = await openSites();
    await user.click(screen.getByRole('button', { name: 'Agent token for Mini PC 1' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Generate token' }));
    await waitFor(() => expect(api.issueGatewayToken).toHaveBeenCalledWith('g-1'));
    const token = await screen.findByTestId('agent-token');
    expect(token).toHaveTextContent(AGENT_TOKEN);
    expect(screen.getByText(/shown only once/)).toBeInTheDocument();
    expect(JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage })).not.toContain(AGENT_TOKEN);

    await user.click(screen.getByRole('button', { name: 'I have saved it' }));
    await waitFor(() => expect(screen.queryByTestId('agent-token')).not.toBeInTheDocument());
    expect(document.body.textContent).not.toContain(AGENT_TOKEN);
    expect(JSON.stringify(log.mock.calls)).not.toContain(AGENT_TOKEN);
  });

  it('cannot be generated for a revoked gateway', async () => {
    await openSites();
    expect(screen.getByRole('button', { name: 'Agent token for Mini PC 2' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Agent token for Mini PC 1' })).toBeEnabled();
  });

  it('tells the admin when the server refuses, without showing a token', async () => {
    const issueGatewayToken = vi.fn().mockRejectedValue(new ApiError('CONFLICT', 'A revoked gateway cannot receive a token.', 409));
    const { user } = await openSites(makeAdminApi({ issueGatewayToken }));
    await user.click(screen.getByRole('button', { name: 'Agent token for Mini PC 1' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Generate token' }));
    expect(await screen.findByText('A revoked gateway cannot receive a token.')).toBeInTheDocument();
    expect(screen.queryByTestId('agent-token')).not.toBeInTheDocument();
  });
});

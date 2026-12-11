import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/errors';
import { makeAdminApi } from '../test/fakeAdminApi';
import { renderAdminAt, userOf } from '../test/renderAdmin';
import { checkPhotoFiles, MAX_BYTES } from './ui/PhotoUploader';
import { describeInspectionChange } from './pages/AdminInspectionsPage';
import { buildWelcomeMessage, buildWhatsAppLink, whatsAppDigits } from './pages/customerParts';

const file = (name: string, type: string, size = 1000) => new File([new Uint8Array(size)], name, { type });

/** jsdom has no Clipboard API; stub it so Copy buttons can be exercised. */
function mockClipboard() {
  const writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
  return writeText;
}

afterEach(() => vi.restoreAllMocks());

describe('access to the admin area', () => {
  it('an admin sees the dashboard with real numbers from the API', async () => {
    const api = makeAdminApi();
    renderAdminAt('/admin', userOf('ADMIN'), api);
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    const stats = await screen.findByTestId('dashboard-stats');
    expect(within(stats).getByText('Total customers').previousElementSibling).toHaveTextContent('3');
    expect(within(stats).getByText('Active customers').previousElementSibling).toHaveTextContent('2'); // counted, not guessed
    expect(within(stats).getByText('Total projects').previousElementSibling).toHaveTextContent('2');
    expect(within(stats).getByText('Planned projects').previousElementSibling).toHaveTextContent('1');
    expect(within(stats).getByText('On-hold projects').previousElementSibling).toHaveTextContent('0');
    expect(api.listProjects).toHaveBeenCalledWith({ status: 'ON_HOLD', size: 1 });
  });

  it('the four whole-system totals come from the summary endpoint', async () => {
    const api = makeAdminApi();
    renderAdminAt('/admin', userOf('ADMIN'), api);
    const totals = await screen.findByTestId('dashboard-totals');
    expect(within(totals).getByText('Site photos').previousElementSibling).toHaveTextContent('42');
    expect(within(totals).getByText('Daily reports').previousElementSibling).toHaveTextContent('17');
    expect(within(totals).getByText('Pending inspections').previousElementSibling).toHaveTextContent('11');
    expect(within(totals).getByText('Completed inspections').previousElementSibling).toHaveTextContent('6');
    expect(api.getDashboardSummary).toHaveBeenCalledTimes(1);
    expect(screen.queryByText('Not available yet')).not.toBeInTheDocument();
  });

  it('if the totals cannot be loaded the rest of the dashboard still works, and the totals can be retried', async () => {
    const getDashboardSummary = vi
      .fn()
      .mockRejectedValueOnce(new ApiError('SERVER', 'boom', 500))
      .mockResolvedValue({ totalPhotos: 1, totalReports: 2, pendingInspections: 3, completedInspections: 4 });
    renderAdminAt('/admin', userOf('ADMIN'), makeAdminApi({ getDashboardSummary }));
    expect(await screen.findByTestId('dashboard-stats')).toBeInTheDocument();      // customers/projects unaffected
    const retry = await screen.findByRole('button', { name: /try again|retry/i });
    await userEvent.click(retry);
    const totals = await screen.findByTestId('dashboard-totals');
    expect(within(totals).getByText('Completed inspections').previousElementSibling).toHaveTextContent('4');
  });

  it('a customer who opens an admin address is sent to the customer portal and no admin API is called', async () => {
    const api = makeAdminApi();
    renderAdminAt('/admin/customers', userOf('CUSTOMER'), api);
    expect(await screen.findByText('No project is linked to your account yet')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Customers' })).not.toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: 'Admin sections' })).not.toBeInTheDocument();
    for (const fn of Object.values(api)) expect(fn).not.toHaveBeenCalled();
  });

  it('a signed-out visitor is sent to sign-in', async () => {
    const api = makeAdminApi();
    renderAdminAt('/admin/projects', null, api);
    expect(await screen.findByText('SIGN IN')).toBeInTheDocument();
    for (const fn of Object.values(api)) expect(fn).not.toHaveBeenCalled();
  });

  it('shows an error state with a retry when the summary cannot be loaded', async () => {
    const listCustomers = vi.fn().mockRejectedValueOnce(new ApiError('SERVER', 'boom', 500)).mockResolvedValue({ items: [], total: 0, page: 0, size: 100 });
    renderAdminAt('/admin', userOf('ADMIN'), makeAdminApi({ listCustomers }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong');
    await userEvent.setup().click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByTestId('dashboard-stats')).toBeInTheDocument();
  });

  it('navigation lists every admin section', async () => {
    renderAdminAt('/admin', userOf('ADMIN'), makeAdminApi());
    const nav = await screen.findByRole('navigation', { name: 'Admin sections' });
    for (const label of ['Dashboard', 'Customers', 'Projects', 'Cameras', 'Photos', 'Reports', 'Inspections']) expect(within(nav).getByRole('link', { name: label })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Account \/ password/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Sign out/ })).toBeInTheDocument();
  });
});

describe('customer credential sharing helpers', () => {
  it('strips everything but digits for the wa.me number', () => {
    expect(whatsAppDigits('+91 98765 43210')).toBe('919876543210');
    expect(whatsAppDigits('98765-43210')).toBe('9876543210');
  });

  it('returns null when there is no usable phone number', () => {
    expect(buildWhatsAppLink('', 'hello')).toBeNull();
    expect(buildWhatsAppLink('   ', 'hello')).toBeNull();
  });

  it('includes the name, email, password, login URL and the change-password instruction in the message', () => {
    const message = buildWelcomeMessage({
      fullName: 'Test Customer',
      email: 'test@opalzora.test',
      temporaryPassword: 'Secret1234',
      loginUrl: 'https://app.example/login',
    });
    expect(message).toContain('Test Customer');
    expect(message).toContain('test@opalzora.test');
    expect(message).toContain('Secret1234');
    expect(message).toContain('https://app.example/login');
    expect(message.toLowerCase()).toContain('change your password');
  });
});

describe('customer management', () => {
  const fillBasics = async (user: ReturnType<typeof userEvent.setup>, name: string, email: string) => {
    await user.type(screen.getByLabelText('Full name'), name);
    await user.type(screen.getByLabelText('Email (sign-in)'), email);
  };

  it('creates a customer using only the four fields, then shows the credentials once before closing', async () => {
    const log = vi.spyOn(console, 'log');
    const api = makeAdminApi();
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), api);
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    await fillBasics(user, 'Lakshmi Narayan', 'lakshmi@opalzora.test');
    await user.type(screen.getByLabelText('Temporary password'), 'FirstLogin42');
    expect(screen.queryByLabelText('Confirm temporary password')).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/username/i)).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Create customer' }));

    expect(api.createCustomer).toHaveBeenCalledWith({
      fullName: 'Lakshmi Narayan',
      email: 'lakshmi@opalzora.test',
      phone: null,
      temporaryPassword: 'FirstLogin42',
    });
    // the credentials are shown once, right here, before the customer list is even told
    expect(await screen.findByRole('dialog', { name: 'Customer created' })).toBeInTheDocument();
    expect(screen.getByTestId('created-temp-password')).toHaveTextContent('FirstLogin42');
    expect(screen.queryByText('Customer Lakshmi Narayan created.')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Done' }));
    await screen.findByText('Customer Lakshmi Narayan created.');
    expect(screen.queryByTestId('created-temp-password')).not.toBeInTheDocument();
    expect(document.body.textContent).not.toContain('FirstLogin42');
    // not in any browser storage, and never logged
    const stored = JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage });
    expect(stored).not.toContain('FirstLogin42');
    expect(log).not.toHaveBeenCalled();
  });

  it('shows Copy email / Copy password actions, and only offers WhatsApp sharing when a phone number was entered', async () => {
    const api = makeAdminApi();
    const user = userEvent.setup();
    // user-event installs its own navigator.clipboard stub during setup(), so our mock must win by being applied after.
    const writeText = mockClipboard();
    renderAdminAt('/admin/customers', userOf('ADMIN'), api);
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    await fillBasics(user, 'No Phone Person', 'nophone@opalzora.test');
    await user.type(screen.getByLabelText('Temporary password'), 'FirstLogin42');
    await user.click(screen.getByRole('button', { name: 'Create customer' }));

    await screen.findByRole('dialog', { name: 'Customer created' });
    expect(screen.queryByRole('link', { name: /WhatsApp/ })).not.toBeInTheDocument();
    expect(screen.getByText('Add a phone number to share this over WhatsApp.')).toBeInTheDocument();

    const copyEmailBtn = screen.getByRole('button', { name: 'Copy email' });
    await user.click(copyEmailBtn);
    expect(writeText).toHaveBeenCalledWith('nophone@opalzora.test');
    await user.click(screen.getByRole('button', { name: 'Copy password' }));
    expect(writeText).toHaveBeenCalledWith('FirstLogin42');
    expect(await screen.findAllByText('Copied')).toHaveLength(2);
  });

  it('builds a wa.me link with the digits-only phone number and a message with the name, email, password and login URL', async () => {
    const api = makeAdminApi();
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), api);
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    await fillBasics(user, 'Whats App', 'whatsapp@opalzora.test');
    await user.type(screen.getByLabelText('Phone (optional)'), '+91 98765 43210');
    await user.type(screen.getByLabelText('Temporary password'), 'FirstLogin42');
    await user.click(screen.getByRole('button', { name: 'Create customer' }));

    const link = await screen.findByRole('link', { name: /Share via WhatsApp/ });
    const href = link.getAttribute('href') ?? '';
    expect(href.startsWith('https://wa.me/919876543210?text=')).toBe(true);
    const message = decodeURIComponent(href.split('?text=')[1]);
    expect(message).toContain('Whats App');
    expect(message).toContain('whatsapp@opalzora.test');
    expect(message).toContain('FirstLogin42');
    expect(message).toContain('/login');
    expect(message.toLowerCase()).toContain('change your password');
  });

  it('a failed creation shows the server error and never opens the credentials dialog', async () => {
    const createCustomer = vi.fn().mockRejectedValue(new ApiError('CONFLICT', 'x', 409, { email: 'A customer with this email already exists.' }));
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), makeAdminApi({ createCustomer }));
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    await fillBasics(user, 'Dup Person', 'priya@opalzora.test');
    await user.type(screen.getByLabelText('Temporary password'), 'FirstLogin42');
    await user.click(screen.getByRole('button', { name: 'Create customer' }));
    expect(await screen.findByText('A customer with this email already exists.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: 'Customer created' })).not.toBeInTheDocument();
  });

  it('the password field is masked by default and can be revealed with Show/Hide', async () => {
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), makeAdminApi());
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    const pw = screen.getByLabelText('Temporary password') as HTMLInputElement;
    expect(pw.type).toBe('password');
    await user.click(screen.getByRole('button', { name: 'Show' }));
    expect(pw.type).toBe('text');
    await user.click(screen.getByRole('button', { name: 'Hide' }));
    expect(pw.type).toBe('password');
  });

  it('rejects a weak temporary password in the browser, before the API is called', async () => {
    const createCustomer = vi.fn();
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), makeAdminApi({ createCustomer }));
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    await fillBasics(user, 'Weak Person', 'weak@opalzora.test');
    await user.type(screen.getByLabelText('Temporary password'), 'short1');
    await user.click(screen.getByRole('button', { name: 'Create customer' }));
    expect(screen.getByText('At least 10 characters')).toBeInTheDocument(); // the live checklist
    expect(createCustomer).not.toHaveBeenCalled();
  });

  it('shows the server’s validation message for a password the identity provider rejects', async () => {
    const createCustomer = vi.fn().mockRejectedValue(new ApiError('VALIDATION_FAILED', 'x', 400, { temporaryPassword: 'This password is not allowed. Please choose a stronger one.' }));
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), makeAdminApi({ createCustomer }));
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    await fillBasics(user, 'Rejected Person', 'rejected@opalzora.test');
    await user.type(screen.getByLabelText('Temporary password'), 'LongEnough1234');
    await user.click(screen.getByRole('button', { name: 'Create customer' }));
    expect(await screen.findByText('This password is not allowed. Please choose a stronger one.')).toBeInTheDocument();
  });

  it('shows a version mismatch when the server expects the old password confirmation field', async () => {
    const createCustomer = vi.fn().mockRejectedValue(new ApiError('VALIDATION_FAILED', 'Please check the highlighted fields.', 400, {
      confirmTemporaryPassword: 'Confirm the temporary password.',
    }));
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), makeAdminApi({ createCustomer }));
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    await fillBasics(user, 'Fixture Customer', 'fixture@opalzora.test');
    await user.type(screen.getByLabelText('Temporary password'), 'FixturePass42');
    await user.click(screen.getByRole('button', { name: 'Create customer' }));
    expect(await within(screen.getByRole('dialog')).findByRole('alert')).toHaveTextContent('The server is running an older version.');
    expect(createCustomer).toHaveBeenCalledTimes(1);
  });

  it('validates the form in the browser and shows the server’s duplicate-email message', async () => {
    const createCustomer = vi.fn().mockRejectedValue(new ApiError('CONFLICT', 'x', 409, { email: 'A customer with this email already exists.' }));
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), makeAdminApi({ createCustomer }));
    await user.click(await screen.findByRole('button', { name: /New customer/ }));
    await user.click(screen.getByRole('button', { name: 'Create customer' }));
    expect(screen.getByText("Enter the customer's name.")).toBeInTheDocument();
    expect(screen.getByText('Enter a valid email address.')).toBeInTheDocument();
    expect(createCustomer).not.toHaveBeenCalled();

    await fillBasics(user, 'Dup Person', 'priya@opalzora.test');
    await user.type(screen.getByLabelText('Temporary password'), 'FirstLogin42');
    await user.click(screen.getByRole('button', { name: 'Create customer' }));
    expect(await screen.findByText('A customer with this email already exists.')).toBeInTheDocument();
  });

  it('searches customers', async () => {
    const api = makeAdminApi();
    const user = userEvent.setup();
    renderAdminAt('/admin/customers', userOf('ADMIN'), api);
    expect(await screen.findByText('Arun Kumar')).toBeInTheDocument();
    await user.type(screen.getByLabelText('Search by name or email'), 'meena');
    await waitFor(() => expect(screen.queryByText('Arun Kumar')).not.toBeInTheDocument());
    expect(await screen.findByText('Meena S')).toBeInTheDocument(); // the list may still be reloading when the old row disappears
  });

  it('asks for confirmation before deactivating, and does nothing if cancelled', async () => {
    const api = makeAdminApi();
    const user = userEvent.setup();
    renderAdminAt('/admin/customers/c-1', userOf('ADMIN'), api);
    await user.click(await screen.findByRole('button', { name: 'Deactivate' }));
    const dialog = screen.getByRole('dialog', { name: 'Deactivate this customer?' });
    expect(dialog).toHaveTextContent('signed out everywhere immediately');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(api.setCustomerActive).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: 'Deactivate' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Deactivate' }));
    await waitFor(() => expect(api.setCustomerActive).toHaveBeenCalledWith('c-1', false));
    expect(await screen.findByText('Customer deactivated.')).toBeInTheDocument();
  });

  it('offers to reactivate an inactive customer', async () => {
    const api = makeAdminApi({ getCustomer: async () => ({ id: 'c-2', fullName: 'Arun Kumar', email: 'arun@opalzora.test', phone: null, active: false, mustChangePassword: false, projectCount: 0, createdAt: '2026-12-01T05:00:00Z' }) });
    const user = userEvent.setup();
    renderAdminAt('/admin/customers/c-2', userOf('ADMIN'), api);
    await user.click(await screen.findByRole('button', { name: 'Reactivate' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reactivate' }));
    await waitFor(() => expect(api.setCustomerActive).toHaveBeenCalledWith('c-2', true));
  });

  it('asks for confirmation before resetting a password, then shows the new one once', async () => {
    const api = makeAdminApi();
    const user = userEvent.setup();
    renderAdminAt('/admin/customers/c-1', userOf('ADMIN'), api);
    await user.click(await screen.findByRole('button', { name: 'Reset password' }));
    expect(api.resetCustomerPassword).not.toHaveBeenCalled();
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reset password' }));
    expect(await screen.findByTestId('temp-password')).toHaveTextContent('Rs3nBv8TqYk6HdJm');
    await user.click(screen.getByRole('button', { name: 'I have saved it' }));
    expect(document.body.textContent).not.toContain('Rs3nBv8TqYk6HdJm');
  });

  it('warns when deactivation could not be passed on to the sign-in service', async () => {
    const api = makeAdminApi({ setCustomerActive: async (id) => ({ customer: { id, fullName: 'x', email: 'x@x.co', phone: null, active: false, mustChangePassword: false, projectCount: 0, createdAt: '2026-12-01T05:00:00Z' }, providerSynced: false }) });
    const user = userEvent.setup();
    renderAdminAt('/admin/customers/c-1', userOf('ADMIN'), api);
    await user.click(await screen.findByRole('button', { name: 'Deactivate' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Deactivate' }));
    expect(await screen.findByText(/could not be told/)).toBeInTheDocument();
  });
});

describe('project management', () => {
  it('lists projects, filters by status, and validates the create form before calling the API', async () => {
    const api = makeAdminApi();
    const user = userEvent.setup();
    renderAdminAt('/admin/projects', userOf('ADMIN'), api);
    expect(await screen.findByText('Raman Residence')).toBeInTheDocument();
    expect(screen.getByText('Second Villa')).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Status'), 'PLANNED');
    await waitFor(() => expect(screen.queryByText('Raman Residence')).not.toBeInTheDocument());
    expect(screen.getByText('Second Villa')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /New project/ }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Create project' }));
    expect(screen.getByText('Choose the customer.')).toBeInTheDocument();
    expect(screen.getByText('Enter the project name.')).toBeInTheDocument();
    expect(screen.getByText('Enter the project location.')).toBeInTheDocument();
    expect(api.createProject).not.toHaveBeenCalled();
  });

  it('offers only the four approved project statuses', async () => {
    renderAdminAt('/admin/projects/p-1', userOf('ADMIN'), makeAdminApi());
    const select = await screen.findByLabelText('Status');
    expect([...(select as HTMLSelectElement).options].map((o) => o.value)).toEqual(['PLANNED', 'ACTIVE', 'ON_HOLD', 'COMPLETED']);
  });
});

describe('photo upload checks', () => {
  it('accepts JPEG, PNG and WebP up to 10 MB', () => {
    const r = checkPhotoFiles([file('a.jpg', 'image/jpeg'), file('b.png', 'image/png'), file('c.webp', 'image/webp'), file('big.jpg', 'image/jpeg', MAX_BYTES)]);
    expect(r.valid).toHaveLength(4);
    expect(r.problems).toEqual([]);
  });

  it('rejects unsupported formats, empty files and files over 10 MB with a reason', () => {
    const r = checkPhotoFiles([file('a.gif', 'image/gif'), file('d.pdf', 'application/pdf'), file('t.svg', 'image/svg+xml'), file('e.jpg', 'image/jpeg', 0), file('huge.jpg', 'image/jpeg', MAX_BYTES + 1)]);
    expect(r.valid).toEqual([]);
    expect(r.problems.map((p) => p.reason)).toEqual([
      'Only JPEG, PNG and WebP images are accepted.', 'Only JPEG, PNG and WebP images are accepted.', 'Only JPEG, PNG and WebP images are accepted.',
      'The file is empty.', 'The file is larger than 10 MB.',
    ]);
  });

  it('allows at most 10 photos at a time', () => {
    const files = Array.from({ length: 12 }, (_, i) => file(`p${i}.jpg`, 'image/jpeg'));
    const r = checkPhotoFiles(files);
    expect(r.valid).toHaveLength(10);
    expect(r.problems).toHaveLength(2);
    expect(checkPhotoFiles([file('x.jpg', 'image/jpeg')], 10).problems[0].reason).toContain('10 photos');
  });
});

describe('inspection history', () => {
  it('turns audit rows into readable lines', () => {
    const row = (action: string, details: Record<string, unknown>) => ({ id: 1, actorId: null, actorRole: 'ADMIN', action, entityType: 'inspection', entityId: 'i', projectId: 'p', details, ipAddress: null, createdAt: '2026-12-03T05:00:00Z' });
    expect(describeInspectionChange(row('INSPECTION_UPDATED', { from: 'UPCOMING', to: 'IN_PROGRESS' }))).toBe('Status Upcoming → In progress');
    expect(describeInspectionChange(row('CHECKLIST_CHANGED', { change: 'added' }))).toBe('Checklist item added');
    expect(describeInspectionChange(row('INSPECTION_PHOTO_UPLOADED', {}))).toBe('Photo uploaded');
  });
});

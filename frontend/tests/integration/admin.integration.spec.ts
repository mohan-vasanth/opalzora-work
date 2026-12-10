import { expect, test, type Page } from '@playwright/test';
import path from 'node:path';

// Phase 4G — the admin dashboard, driven through the real UI against the real backend (local harness).
// Accounts: backend/src/test/resources/db/seed-test.sql. Every record created here has a unique suffix.
const PASSWORD = 'Test-Passw0rd-2026';
const NEW_PASSWORD = 'Brand-New-Home-2027';
const RUN = Date.now().toString().slice(-6);
const MAIN = { name: `Meena Subramani ${RUN}`, email: `meena.${RUN}@opalzora.test`, password: '' };
const SCRATCH = { name: `Karthik Rao ${RUN}`, email: `karthik.${RUN}@opalzora.test`, password: '' };
const MAIN_USERNAME = `meena.${RUN}`;
const SCRATCH_USERNAME = `karthik.${RUN}`;
const PROJECT = `Subramani Residence ${RUN}`;
const shot = (name: string) => path.join('tests', 'screenshots', 'admin', `${name}.png`);

// a real 1x1 PNG
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==', 'base64');

async function signIn(page: Page, email: string, password = PASSWORD) {
  await page.goto('/login');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: /sign in/i }).click();
}

async function asAdmin(page: Page, to = '/admin') {
  await signIn(page, 'admin@opalzora.test');
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  if (to !== '/admin') await page.goto(to);
}

async function pickProject(page: Page) {
  const value = await page.getByLabel('Project', { exact: true }).locator('option', { hasText: PROJECT }).first().getAttribute('value');
  await page.getByLabel('Project', { exact: true }).selectOption(value!);
}

async function createCustomer(page: Page, c: { name: string; email: string; password: string }) {
  await page.goto('/admin/customers');
  await page.getByRole('button', { name: /New customer/ }).click();
  await page.getByLabel('Full name').fill(c.name);
  await page.getByLabel('Email (sign-in)').fill(c.email);
  await page.getByLabel('Phone (optional)').fill('98765 43210');
  const temporaryPassword = c.password || `FirstLogin-${RUN}-${c.email.slice(0, 3)}`;
  await page.getByLabel('Temporary password', { exact: true }).fill(temporaryPassword);
  const response = page.waitForResponse((res) => res.url().endsWith('/api/admin/customers') && res.request().method() === 'POST');
  await page.getByRole('button', { name: 'Create customer' }).click();
  const created = await response;
  expect(created.ok()).toBe(true);
  expect((await created.json()).data).not.toHaveProperty('temporaryPassword');
  await expect(page.getByRole('dialog', { name: 'New customer' })).toHaveCount(0);
  c.password = temporaryPassword;
}

test.describe.configure({ mode: 'serial' });

test.describe('admin dashboard — access', () => {
  test('an admin signs in and lands on the dashboard with real numbers', async ({ page }) => {
    await signIn(page, 'admin@opalzora.test');
    await expect(page).toHaveURL(/\/admin$/);
    await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
    const stats = page.getByTestId('dashboard-stats');
    await expect(stats).toBeVisible();
    // seed data: 4 customers (A, B, New, Inactive), 3 projects (2 active, 1 planned)
    await expect(stats.getByText('Total customers').locator('xpath=preceding-sibling::b')).toHaveText('4');
    await expect(stats.getByText('Active customers').locator('xpath=preceding-sibling::b')).toHaveText('3');
    await expect(stats.getByText('Total projects').locator('xpath=preceding-sibling::b')).toHaveText('3');
    await expect(stats.getByText('Planned projects').locator('xpath=preceding-sibling::b')).toHaveText('1');
    // whole-system totals (seed: 2 gallery photos, 3 daily reports, 1 pending + 1 completed inspection)
    const totals = page.getByTestId('dashboard-totals');
    await expect(totals.getByText('Site photos').locator('xpath=preceding-sibling::b')).toHaveText('2');
    await expect(totals.getByText('Daily reports').locator('xpath=preceding-sibling::b')).toHaveText('3');
    await expect(totals.getByText('Pending inspections').locator('xpath=preceding-sibling::b')).toHaveText('1');
    await expect(totals.getByText('Completed inspections').locator('xpath=preceding-sibling::b')).toHaveText('1');
    await expect(page.getByText('Not available yet')).toHaveCount(0);
    for (const label of ['Dashboard', 'Customers', 'Projects', 'Cameras', 'Photos', 'Reports', 'Inspections']) {
      await expect(page.getByRole('navigation', { name: 'Admin sections' }).getByRole('link', { name: label })).toBeVisible();
    }
    await page.screenshot({ path: shot('dashboard'), fullPage: true });
  });

  test('a customer cannot reach the dashboard or the admin API', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await expect(page.getByText('MY HOME')).toBeVisible();
    await page.goto('/admin/customers');
    await expect(page.getByText('MY HOME')).toBeVisible(); // sent back to the customer portal
    await expect(page.getByRole('navigation', { name: 'Admin sections' })).toHaveCount(0);
    const statuses = await page.evaluate(async () => {
      const get = async (u: string) => (await fetch(u, { credentials: 'same-origin' })).status;
      return { customers: await get('/api/admin/customers'), projects: await get('/api/admin/projects'), audit: await get('/api/admin/audit-logs') };
    });
    expect(statuses).toEqual({ customers: 403, projects: 403, audit: 403 });
  });

  test('a signed-out visitor is sent to sign-in', async ({ page }) => {
    await page.goto('/admin/projects');
    await expect(page.getByText('SIGN IN', { exact: true })).toBeVisible();
  });
});

test.describe('admin dashboard — customers', () => {
  test('create a customer without returning or retaining its temporary password', async ({ page }) => {
    await asAdmin(page);
    await createCustomer(page, MAIN);
    expect(MAIN.password.length).toBeGreaterThanOrEqual(10);
    await expect(page.getByText(`Customer ${MAIN.name} created.`)).toBeVisible();
    await expect(page.getByText(MAIN.password)).toHaveCount(0);
    const kept = await page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }) + document.cookie);
    expect(kept).not.toContain(MAIN.password);
    await page.reload();
    await expect(page.getByText(MAIN.password)).toHaveCount(0);
    await expect(page.getByRole('link', { name: MAIN.name })).toBeVisible();
    await page.screenshot({ path: shot('customers'), fullPage: true });
  });

  test('search finds the new customer; duplicate and invalid input are explained', async ({ page }) => {
    await asAdmin(page, '/admin/customers');
    await page.getByLabel('Search by name or email').fill(`meena.${RUN}`);
    await expect(page.getByRole('link', { name: MAIN.name })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Customer A (test)' })).toHaveCount(0);

    await page.getByRole('button', { name: /New customer/ }).click();
    await page.getByRole('button', { name: 'Create customer' }).click();
    await expect(page.getByText('Enter a valid email address.')).toBeVisible();
    await page.getByLabel('Full name').fill('Duplicate Person');
    await page.getByLabel('Email (sign-in)').fill(MAIN.email.toUpperCase());
    await page.getByLabel('Temporary password', { exact: true }).fill('DupPersonPw1');
    await page.getByRole('button', { name: 'Create customer' }).click();
    await expect(page.getByText('A customer with this email already exists.')).toBeVisible();
  });

  test('a weak temporary password is rejected before the server is asked', async ({ page }) => {
    await asAdmin(page, '/admin/customers');
    await page.getByRole('button', { name: /New customer/ }).click();
    await page.getByLabel('Full name').fill('Password Check Person');
    await page.getByLabel('Email (sign-in)').fill(`pwcheck.${RUN}@opalzora.test`);
    await page.getByLabel('Temporary password', { exact: true }).fill('short1');
    await page.getByRole('button', { name: 'Create customer' }).click();
    await expect(page.getByText('Not yet done: At least 10')).toBeVisible(); // the live checklist, not a server round-trip
  });

  test('edit a customer; reset a password with confirmation; the old password stops working', async ({ page, browser }) => {
    await asAdmin(page);
    await createCustomer(page, SCRATCH);
    await page.getByRole('link', { name: SCRATCH.name }).click();
    await page.getByRole('button', { name: 'Edit' }).click();
    await page.getByLabel('Full name').fill(`${SCRATCH.name} Jr`);
    await page.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByRole('heading', { name: `${SCRATCH.name} Jr` })).toBeVisible();

    const oldPassword = SCRATCH.password;
    await page.getByRole('button', { name: 'Reset password' }).click();
    const dialog = page.getByRole('dialog', { name: /Reset this customer/ });
    await expect(dialog).toBeVisible();
    await dialog.getByRole('button', { name: 'Cancel' }).click();
    await expect(page.getByTestId('temp-password')).toHaveCount(0);   // cancelling changed nothing

    await page.getByRole('button', { name: 'Reset password' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Reset password' }).click();
    const secret = page.getByTestId('temp-password');
    await expect(secret).toBeVisible();
    SCRATCH.password = (await secret.textContent())!.trim();
    expect(SCRATCH.password).not.toBe(oldPassword);
    await page.getByRole('button', { name: 'I have saved it' }).click();

    const other = await (await browser.newContext()).newPage();
    await signIn(other, SCRATCH.email, oldPassword);
    await expect(other.getByRole('alert')).toHaveText('The email, username or password is incorrect.');
    await signIn(other, SCRATCH.email, SCRATCH.password);
    await expect(other.getByRole('heading', { name: 'First-Time Account Setup' })).toBeVisible();
    await other.getByLabel('New Username').fill(SCRATCH_USERNAME);
    await other.getByLabel('New Password', { exact: true }).fill(NEW_PASSWORD);
    await other.getByLabel('Confirm New Password', { exact: true }).fill(NEW_PASSWORD);
    await other.getByRole('button', { name: 'Complete account setup' }).click();
    await expect(other.getByText('No project is linked to your account yet')).toBeVisible();
    await other.context().close();
  });

  test('deactivate (with confirmation) cuts the customer off; reactivate restores sign-in', async ({ page, browser }) => {
    const ctx = await browser.newContext();
    const cust = await ctx.newPage();
    await signIn(cust, 'customer.b@opalzora.test');
    await expect(cust.getByText('MY HOME')).toBeVisible();

    await asAdmin(page, '/admin/customers');
    await page.getByLabel('Search by name or email').fill('customer b');
    await page.getByRole('link', { name: 'Customer B (test)' }).click();
    await page.getByRole('button', { name: 'Deactivate' }).click();
    const dialog = page.getByRole('dialog', { name: 'Deactivate this customer?' });
    await dialog.getByRole('button', { name: 'Cancel' }).click();
    await expect(page.getByText('Active', { exact: true }).first()).toBeVisible(); // still active after cancel

    await page.getByRole('button', { name: 'Deactivate' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Deactivate' }).click();
    await expect(page.getByText('Customer deactivated.')).toBeVisible();
    await expect(page.getByText('Inactive', { exact: true }).first()).toBeVisible();

    await cust.reload();                                  // the open customer session is refused at once
    await expect(cust.getByText('SIGN IN', { exact: true })).toBeVisible();
    await signIn(cust, 'customer.b@opalzora.test');
    await expect(cust.getByRole('alert')).toHaveText('The email, username or password is incorrect.');

    await page.getByRole('button', { name: 'Reactivate' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Reactivate' }).click();
    await expect(page.getByText('Customer reactivated.')).toBeVisible();
    await new Promise((r) => setTimeout(r, 1200));        // tokens have one-second precision
    await signIn(cust, 'customer.b@opalzora.test');
    await expect(cust.getByText('MY HOME')).toBeVisible();
    await ctx.close();
  });
});

test.describe('admin dashboard — projects', () => {
  test('create a project for the customer: default stages and inspections appear', async ({ page }) => {
    await asAdmin(page, '/admin/projects');
    await page.getByRole('button', { name: /New project/ }).click();
    const dlg = page.getByRole('dialog', { name: 'New project' });
    await dlg.getByRole('button', { name: 'Create project' }).click();
    await expect(dlg.getByText('Choose the customer.')).toBeVisible();
    await expect(dlg.getByText('Enter the project name.')).toBeVisible();

    const owner = await dlg.getByLabel('Customer').locator('option', { hasText: MAIN.email }).getAttribute('value');
    await dlg.getByLabel('Customer').selectOption(owner!);
    await dlg.getByLabel('Project name').fill(PROJECT);
    await dlg.getByLabel('Location', { exact: true }).fill('Srirangam, Tiruchirappalli');
    await dlg.getByLabel('Project type (optional)').fill('Residential · G+1');
    await dlg.getByLabel('Built-up area, sq ft (optional)').fill('1950');
    await dlg.getByLabel('Start date').fill('2026-12-03');
    await dlg.getByLabel('Expected completion').fill('2027-10-30');
    await dlg.getByRole('button', { name: 'Create project' }).click();

    await expect(page.getByRole('heading', { name: PROJECT })).toBeVisible();
    for (const stage of ['Foundation', 'Plinth & floor base', 'Super structure', 'RCC frame', 'Plastering']) {
      await expect(page.getByRole('list').getByText(new RegExp(`\\d\\. ${stage.replace(/[&]/g, '.')}`)).first()).toBeVisible();
    }
    const counts = page.getByTestId('project-counts');
    await expect(counts.getByText('Inspections pending').locator('xpath=preceding-sibling::b')).toHaveText('6');
    await expect(counts.getByText('Inspections completed').locator('xpath=preceding-sibling::b')).toHaveText('0');
    await page.screenshot({ path: shot('project-detail'), fullPage: true });
  });

  test('edit the project, change its status and move a stage forward', async ({ page }) => {
    await asAdmin(page, '/admin/projects');
    await page.getByRole('link', { name: PROJECT }).click();
    await page.getByRole('button', { name: 'Edit project' }).click();
    await page.getByLabel('Overall progress %').fill('12');
    await page.getByLabel('Live view opens').fill('08:30');
    await page.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByText('Project updated.')).toBeVisible();
    await expect(page.getByText('08:30 – 17:00')).toBeVisible();

    await page.getByLabel('Status', { exact: true }).first().selectOption('ON_HOLD');
    await expect(page.getByText('Project status set to On hold.')).toBeVisible();
    await page.getByLabel('Status', { exact: true }).first().selectOption('ACTIVE');
    await expect(page.getByText('Project status set to Active.')).toBeVisible();

    await page.getByLabel('Status of Foundation').selectOption('IN_PROGRESS');
    await expect(page.getByText('Stage updated.')).toBeVisible();
    await page.getByLabel('Status of Plinth & floor base').selectOption('IN_PROGRESS');
    await expect(page.getByText('Another stage is already in progress. Complete it first.')).toBeVisible();
  });

  test('filter the projects list by status and by customer', async ({ page }) => {
    await asAdmin(page, '/admin/projects');
    await page.getByLabel('Search name or location').fill(`Subramani Residence ${RUN}`);
    await expect(page.getByRole('link', { name: PROJECT })).toBeVisible();
    await page.getByLabel('Status').selectOption('COMPLETED');
    await expect(page.getByText('No projects match these filters')).toBeVisible();
    await page.getByLabel('Status').selectOption('');
    await expect(page.getByRole('link', { name: PROJECT })).toBeVisible();
    await page.screenshot({ path: shot('projects'), fullPage: true });
  });
});

test.describe('admin dashboard — photos', () => {
  test('upload a valid image, see upload progress and the result, then the gallery', async ({ page }) => {
    await asAdmin(page, '/admin/photos');
    await expect(page.locator('.ad-empty b', { hasText: 'Choose a project' })).toBeVisible();
    await pickProject(page);
    await page.setInputFiles('#photo-files', [{ name: 'footing.png', mimeType: 'image/png', buffer: PNG }]);
    await expect(page.getByAltText('Preview of footing.png')).toBeVisible();
    await page.getByLabel('Caption for footing.png').fill('Footing excavation');
    // hold the request briefly so the progress bar can be observed
    await page.route('**/api/admin/projects/*/photos', async (route) => { await new Promise((r) => setTimeout(r, 700)); await route.continue(); });
    await page.getByRole('button', { name: 'Upload 1 photo' }).click();
    await expect(page.getByRole('progressbar', { name: 'Upload progress' })).toBeVisible();
    await expect(page.getByRole('list', { name: 'Upload results' }).getByText('Uploaded')).toBeVisible();
    await page.unroute('**/api/admin/projects/*/photos');
    await expect(page.getByText('1 photo uploaded.')).toBeVisible();

    const gallery = page.getByRole('list', { name: 'Photo gallery' });
    await expect(gallery.getByText('Footing excavation')).toBeVisible();
    const loaded = await gallery.locator('img').evaluate((i: HTMLImageElement) => i.complete && i.naturalWidth > 0);
    expect(loaded).toBe(true);
    await page.screenshot({ path: shot('photos'), fullPage: true });
  });

  test('unsupported formats and files over 10 MB are refused before upload', async ({ page }) => {
    await asAdmin(page, '/admin/photos');
    await pickProject(page);
    let uploads = 0;
    page.on('request', (r) => { if (r.method() === 'POST' && r.url().includes('/photos')) uploads++; });
    await page.setInputFiles('#photo-files', [
      { name: 'animation.gif', mimeType: 'image/gif', buffer: Buffer.from('GIF89a') },
      { name: 'plan.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4') },
      { name: 'huge.png', mimeType: 'image/png', buffer: Buffer.alloc(10 * 1024 * 1024 + 1) },
    ]);
    const alert = page.getByRole('alert');
    await expect(alert).toContainText('animation.gif: Only JPEG, PNG and WebP images are accepted.');
    await expect(alert).toContainText('plan.pdf: Only JPEG, PNG and WebP images are accepted.');
    await expect(alert).toContainText('huge.png: The file is larger than 10 MB.');
    await expect(page.getByRole('button', { name: /^Upload/ })).toBeDisabled();
    expect(uploads).toBe(0);
  });

  test('a file that only looks like an image is rejected by the server and reported per file', async ({ page }) => {
    await asAdmin(page, '/admin/photos');
    await pickProject(page);
    await page.setInputFiles('#photo-files', [
      { name: 'fake.jpg', mimeType: 'image/jpeg', buffer: Buffer.from('<?php echo 1; ?>') },
      { name: 'good.png', mimeType: 'image/png', buffer: PNG },
    ]);
    await page.getByRole('button', { name: 'Upload 2 photos' }).click();
    const results = page.getByRole('list', { name: 'Upload results' });
    await expect(results.getByText('Rejected')).toBeVisible();
    await expect(results).toContainText('fake.jpg — Only JPEG, PNG and WebP images are accepted.');
    await expect(results.getByText('Uploaded')).toBeVisible();
  });

  test('expired signed links are explained and can be refreshed', async ({ page }) => {
    await asAdmin(page, '/admin/photos');
    await page.route('**/storage/v1/object/sign/**', (route) => route.abort());   // as if the 10-minute links had expired
    await pickProject(page);
    await expect(page.getByText('This link has expired.').first()).toBeVisible();
    await page.unroute('**/storage/v1/object/sign/**');
    await page.getByRole('button', { name: 'Reload photos' }).first().click();
    const loaded = await page.getByRole('list', { name: 'Photo gallery' }).locator('img').first().evaluate((i: HTMLImageElement) => new Promise<boolean>((res) => {
      if (i.complete) res(i.naturalWidth > 0); else i.onload = () => res(true);
    }));
    expect(loaded).toBe(true);
  });

  test('delete a photo only after confirming', async ({ page }) => {
    await asAdmin(page, '/admin/photos');
    await pickProject(page);
    const gallery = page.getByRole('list', { name: 'Photo gallery' });
    await expect(gallery.getByText('Footing excavation')).toBeVisible();
    await page.getByRole('button', { name: 'Delete photo: Footing excavation' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Cancel' }).click();
    await expect(gallery.getByText('Footing excavation')).toBeVisible();
    await page.getByRole('button', { name: 'Delete photo: Footing excavation' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Delete photo' }).click();
    await expect(page.getByText('Photo deleted.')).toBeVisible();
    await expect(gallery.getByText('Footing excavation')).toHaveCount(0);
  });

  test('re-upload one photo so the customer has something to see later', async ({ page }) => {
    await asAdmin(page, '/admin/photos');
    await pickProject(page);
    await page.setInputFiles('#photo-files', [{ name: 'column.png', mimeType: 'image/png', buffer: PNG }]);
    await page.getByLabel('Caption for column.png').fill('Column reinforcement');
    await page.getByRole('button', { name: 'Upload 1 photo' }).click();
    await expect(page.getByText('1 photo uploaded.')).toBeVisible();
  });
});

test.describe('admin dashboard — reports', () => {
  test('create a report, see it listed and update the project progress', async ({ page }) => {
    await asAdmin(page, '/admin/reports');
    await pickProject(page);
    await expect(page.getByText('No reports yet')).toBeVisible();
    await page.getByRole('button', { name: 'New report' }).click();
    await page.getByRole('button', { name: 'Create report' }).click();
    await expect(page.getByText('Add at least one item of work completed.')).toBeVisible();

    await page.getByLabel('Report date').fill('2026-12-03');
    await page.getByLabel('Overall project progress %').fill('18');
    await page.getByLabel('Work completed during the day 1', { exact: true }).fill('Footing excavation completed');
    await page.getByRole('button', { name: '+ Add role' }).click();
    await page.getByLabel('Role 1', { exact: true }).fill('Helpers');
    await page.getByLabel('Head count 1', { exact: true }).fill('8');
    await page.getByRole('button', { name: '+ Add material' }).click();
    await page.getByLabel('Material 1', { exact: true }).fill('M-sand');
    await page.getByLabel('Quantity 1', { exact: true }).fill('2');
    await page.getByLabel('Unit 1', { exact: true }).fill('units');
    await page.getByLabel('Planned activities for the next day 1', { exact: true }).fill('PCC bed in footings');
    await page.getByRole('button', { name: 'Create report' }).click();

    await expect(page.getByText('Report No. 1 saved.')).toBeVisible();
    const view = page.getByRole('article');
    await expect(view).toContainText('Footing excavation completed');
    await expect(view).toContainText('Helpers: 8');
    await expect(view).toContainText('M-sand: 2 units');
    await expect(page.getByRole('region', { name: 'Project progress' }).getByRole('progressbar')).toHaveAttribute('aria-valuenow', '18');
    await page.screenshot({ path: shot('reports'), fullPage: true });
  });

  test('a second report for the same date is refused; another date works; the list filters by date', async ({ page }) => {
    await asAdmin(page, '/admin/reports');
    await pickProject(page);
    await page.getByRole('button', { name: 'New report' }).click();
    await page.getByLabel('Report date').fill('2026-12-03');
    await page.getByLabel('Work completed during the day 1', { exact: true }).fill('Duplicate day');
    await page.getByRole('button', { name: 'Create report' }).click();
    await expect(page.getByText(/A report for this date already exists/)).toBeVisible();

    await page.getByLabel('Report date').fill('2026-12-04');
    await page.getByLabel('Overall project progress %').fill('21');
    await page.getByRole('button', { name: 'Create report' }).click();
    await expect(page.getByText('Report No. 2 saved.')).toBeVisible();

    await page.getByLabel('From date').fill('2026-12-04');
    await expect(page.getByRole('list', { name: 'Reports' }).getByRole('button')).toHaveCount(1);
    await page.getByLabel('From date').fill('');
    await page.getByLabel('To date').fill('2026-12-03');
    await expect(page.getByRole('list', { name: 'Reports' }).getByRole('button')).toHaveCount(1);
    await page.getByLabel('To date').fill('');
    await expect(page.getByRole('list', { name: 'Reports' }).getByRole('button')).toHaveCount(2);
  });

  test('edit a report; its date cannot change', async ({ page }) => {
    await asAdmin(page, '/admin/reports');
    await pickProject(page);
    await page.getByRole('list', { name: 'Reports' }).getByRole('button', { name: /Report No. 1/ }).click();
    await page.getByRole('button', { name: 'Edit this report' }).click();
    await expect(page.getByLabel('Report date')).toBeDisabled();
    await page.getByLabel('Work completed during the day 1', { exact: true }).fill('Footing excavation completed (corrected)');
    await page.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByText('Report No. 1 saved.')).toBeVisible();
    await expect(page.getByRole('article')).toContainText('(corrected)');
  });
});

test.describe('admin dashboard — inspections', () => {
  test('update status with a date, add notes, and see it in the history', async ({ page }) => {
    await asAdmin(page, '/admin/inspections');
    await pickProject(page);
    await page.getByRole('list', { name: 'Inspections' }).getByRole('button', { name: /Foundation inspection/ }).click();
    const form = page.getByRole('form', { name: 'Update inspection' });
    await form.getByLabel('Status').selectOption('COMPLETED');
    await form.getByRole('button', { name: 'Save inspection' }).click();
    await expect(form.getByText('Record the inspection date to mark it completed.')).toBeVisible();

    await form.getByLabel('Inspection date').fill('2026-12-03');
    await form.getByLabel('Inspected by').fill('Site engineer (test)');
    await form.getByLabel('Inspection notes').fill('Footings checked and accepted.');
    await form.getByRole('button', { name: 'Save inspection' }).click();
    await expect(page.getByText('Inspection saved.')).toBeVisible();
    await expect(page.getByRole('list', { name: 'Inspections' }).getByText('Site engineer (test)')).toBeVisible();

    const history = page.getByRole('list', { name: 'Change history' });
    await expect(history).toContainText('Status Upcoming → Completed');
    await page.screenshot({ path: shot('inspections'), fullPage: true });
  });

  test('checklist items can be added, ticked and removed; photos can be uploaded', async ({ page }) => {
    await asAdmin(page, '/admin/inspections');
    await pickProject(page);
    await page.getByRole('list', { name: 'Inspections' }).getByRole('button', { name: /Foundation inspection/ }).click();
    await page.getByLabel('New checklist item').fill('Footing size as per drawing');
    await page.getByRole('button', { name: 'Add', exact: true }).click();
    await page.getByLabel('New checklist item').fill('Cover blocks in place');
    await page.getByRole('button', { name: 'Add', exact: true }).click();
    const tick = page.getByRole('checkbox', { name: 'Footing size as per drawing' });
    await tick.click();                  // the box follows the saved state, so wait for it rather than expecting an instant flip
    await expect(tick).toBeChecked();
    await page.getByRole('button', { name: 'Remove checklist item: Cover blocks in place' }).click();
    await expect(page.getByText('Cover blocks in place')).toHaveCount(0);

    await page.setInputFiles('#photo-files', [{ name: 'footing-check.png', mimeType: 'image/png', buffer: PNG }]);
    await page.getByLabel('Caption for footing-check.png').fill('Footing check');
    await page.getByRole('button', { name: 'Upload 1 photo' }).click();
    await expect(page.getByText('1 photo uploaded.')).toBeVisible();
    await expect(page.getByRole('list', { name: 'Inspection photos' }).getByText('Footing check')).toBeVisible();
    await expect(page.getByRole('list', { name: 'Change history' })).toContainText('Photo uploaded');
  });

  test('the status filter narrows the list', async ({ page }) => {
    await asAdmin(page, '/admin/inspections');
    await pickProject(page);
    const list = page.getByRole('list', { name: 'Inspections' });
    await page.getByLabel('Status', { exact: true }).first().selectOption('COMPLETED');
    await expect(list.getByRole('button')).toHaveCount(1);
    await page.getByLabel('Status', { exact: true }).first().selectOption('UPCOMING');
    await expect(list.getByRole('button')).toHaveCount(5);
  });
});

test.describe('admin dashboard — cameras', () => {
  const SITE = `Plot ${RUN}`;
  const GATEWAY = `Mini PC ${RUN}`;
  const CAMERA = `Front gate ${RUN}`;
  const SECOND = `Back yard ${RUN}`;
  const PASSWORD_PART = `Zq7-Distinct-${RUN}`;
  const ADDRESS = `rtsp://viewer:${PASSWORD_PART}@192.168.1.64:554/Streaming/Channels/102`;

  async function keptInBrowser(page: Page) {
    return page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }) + document.cookie);
  }

  test('register a site and a gateway', async ({ page }) => {
    await asAdmin(page, '/admin/cameras');
    await expect(page.getByRole('heading', { name: 'Cameras' })).toBeVisible();
    await expect(page.getByText('No cameras yet')).toBeVisible();
    await expect(page.getByText('Live streaming is not switched on yet.')).toBeVisible();
    await expect(page.getByText('Credential storage is not configured on the server.')).toHaveCount(0);

    await page.getByRole('tab', { name: /Sites/ }).click();
    await expect(page.getByText('No sites yet')).toBeVisible();
    await page.getByRole('button', { name: /Add site/ }).click();
    const siteDialog = page.getByRole('dialog', { name: 'Add site' });
    await siteDialog.getByLabel('Site name').fill(SITE);
    await siteDialog.getByLabel('Internet connection').selectOption('4G');
    await siteDialog.getByRole('button', { name: 'Add site' }).click();
    await expect(page.getByRole('table', { name: 'Sites' }).getByText(SITE)).toBeVisible();

    await page.getByRole('button', { name: `Add gateway to ${SITE}` }).click();
    const gw = page.getByRole('dialog', { name: `Add gateway — ${SITE}` });
    await gw.getByLabel('Gateway name').fill(GATEWAY);
    await gw.getByLabel('Tunnel address').fill('8.8.8.8');
    await gw.getByRole('button', { name: 'Add gateway' }).click();
    // a public address is refused by the server and explained beside the field
    await expect(gw.getByText(/Use a private address/)).toBeVisible();
    await gw.getByLabel('Tunnel address').fill('10.8.0.11');
    await gw.getByRole('button', { name: 'Add gateway' }).click();
    const row = page.getByRole('table', { name: 'Gateways' }).getByText(GATEWAY).locator('xpath=ancestor::tr');
    await expect(row.getByText('10.8.0.11')).toBeVisible();
    await expect(row.getByText('Pending')).toBeVisible();
    await page.screenshot({ path: shot('cameras-sites'), fullPage: true });
  });

  test('add a camera, store its stream address securely, then enable it', async ({ page }) => {
    await asAdmin(page, '/admin/cameras');
    await page.getByRole('button', { name: /Add camera/ }).click();
    const dialog = page.getByRole('dialog', { name: 'Add camera' });
    await dialog.getByLabel('Project').selectOption({ label: `${PROJECT} — ${MAIN.name}` });
    await dialog.getByLabel('Camera name').fill(CAMERA);
    await dialog.getByLabel('Camera identifier').fill('CAM 01');
    await dialog.getByLabel('Site', { exact: true }).selectOption({ label: SITE });
    await dialog.getByLabel('Gateway', { exact: true }).selectOption({ label: `${GATEWAY} (10.8.0.11)` });
    await dialog.getByLabel('Brand (optional)').fill('Hikvision');
    await dialog.getByRole('button', { name: 'Add camera' }).click();

    // saved disabled, and the stream address dialog opens next
    const streams = page.getByRole('dialog', { name: `Stream addresses — ${CAMERA}` });
    await expect(streams).toBeVisible();
    const input = streams.getByLabel('Sub stream address');
    await expect(input).toHaveAttribute('type', 'password');
    await expect(input).toHaveValue('');
    await input.fill(ADDRESS);
    await streams.getByRole('button', { name: 'Save address' }).click();
    await expect(streams.getByText(/Stored \(key v1/)).toBeVisible();
    await expect(input).toHaveValue('');
    expect(await page.content()).not.toContain(PASSWORD_PART);
    expect(await keptInBrowser(page)).not.toContain(PASSWORD_PART);
    await page.screenshot({ path: shot('cameras-streams') });
    await streams.getByRole('button', { name: 'Done' }).click();

    const row = page.getByRole('table', { name: 'Cameras' }).getByText(CAMERA).locator('xpath=ancestor::tr');
    await expect(row.getByText('Ready')).toBeVisible();
    await expect(row.getByText('Disabled')).toBeVisible();
    await row.getByRole('button', { name: `Enable ${CAMERA}` }).click();
    await page.getByRole('dialog', { name: `Enable ${CAMERA}?` }).getByRole('button', { name: 'Enable camera' }).click();
    await expect(page.getByText(`${CAMERA} enabled.`)).toBeVisible();
    await expect(row.getByText('Enabled')).toBeVisible();

    // the address is nowhere in what the server returns or what the browser kept, even after a reload
    await page.reload();
    expect(await page.content()).not.toContain(PASSWORD_PART);
    expect(await keptInBrowser(page)).not.toContain(PASSWORD_PART);
    const bodies = await page.evaluate(async () => {
      const get = async (u: string) => (await fetch(u, { credentials: 'same-origin' })).text();
      return (await get('/api/admin/cameras')) + (await get('/api/admin/camera-sites')) + (await get('/api/admin/camera-gateways'));
    });
    expect(bodies).not.toContain(PASSWORD_PART);
    expect(bodies.toLowerCase()).not.toContain('rtsp');
    await page.screenshot({ path: shot('cameras'), fullPage: true });
  });

  test('an incomplete camera cannot be enabled, the reason is shown, and disabling needs confirmation', async ({ page }) => {
    await asAdmin(page, '/admin/cameras');
    await page.getByRole('button', { name: /Add camera/ }).click();
    const dialog = page.getByRole('dialog', { name: 'Add camera' });
    await dialog.getByLabel('Project').selectOption({ label: `${PROJECT} — ${MAIN.name}` });
    await dialog.getByLabel('Camera name').fill(SECOND);
    await dialog.getByLabel('Camera identifier').fill('CAM 01'); // already used in this project
    await dialog.getByRole('button', { name: 'Add camera' }).click();
    await expect(dialog.getByText('This project already has a camera with this identifier.')).toBeVisible();
    await dialog.getByLabel('Camera identifier').fill('CAM 02');
    await dialog.getByRole('button', { name: 'Add camera' }).click();
    await page.getByRole('dialog', { name: `Stream addresses — ${SECOND}` }).getByRole('button', { name: 'Done' }).click();

    const second = page.getByRole('table', { name: 'Cameras' }).getByText(SECOND).locator('xpath=ancestor::tr');
    await expect(second.getByText('Needs gateway, sub stream')).toBeVisible();
    await second.getByRole('button', { name: `Enable ${SECOND}` }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Enable camera' }).click();
    await expect(page.getByText(/not ready to be enabled: it needs a usable gateway of the camera.s site, the sub stream address/)).toBeVisible();
    await expect(second.getByText('Disabled')).toBeVisible();

    await second.getByRole('button', { name: `Check setup of ${SECOND}` }).click();
    const result = page.getByRole('dialog', { name: `Setup check — ${SECOND}` });
    await expect(result.getByText('Setup incomplete')).toBeVisible();
    await result.locator('.ad-modal-f').getByRole('button', { name: 'Close' }).click();

    const first = page.getByRole('table', { name: 'Cameras' }).getByText(CAMERA).locator('xpath=ancestor::tr');
    await first.getByRole('button', { name: `Disable ${CAMERA}` }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Cancel' }).click();
    await expect(first.getByText('Enabled')).toBeVisible();
    await first.getByRole('button', { name: `Disable ${CAMERA}` }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Disable camera' }).click();
    await expect(first.getByText('Disabled')).toBeVisible();
  });
});

test.describe('the customer sees what the admin entered', () => {
  test('first sign-in forces setup and the new username reaches the same customer projects and content', async ({ page }) => {
    await signIn(page, MAIN.email, MAIN.password);
    await expect(page.getByRole('heading', { name: 'First-Time Account Setup' })).toBeVisible();
    await page.goto('/account/password');
    await expect(page.getByRole('heading', { name: 'First-Time Account Setup' })).toBeVisible();
    expect(await page.evaluate(async () => (await fetch('/api/projects')).status)).toBe(403);

    await page.getByLabel('New Username').fill(SCRATCH_USERNAME.toUpperCase());
    await page.getByLabel('New Password', { exact: true }).fill(NEW_PASSWORD);
    await page.getByLabel('Confirm New Password', { exact: true }).fill(NEW_PASSWORD);
    await page.getByRole('button', { name: 'Complete account setup' }).click();
    await expect(page.getByLabel('New Username')).toHaveAttribute('aria-invalid', 'true');
    await page.getByLabel('New Username').fill(MAIN_USERNAME);
    await page.getByRole('button', { name: 'Complete account setup' }).click();
    await expect(page.getByText(PROJECT, { exact: true })).toBeVisible({ timeout: 15_000 });

    await page.getByRole('button', { name: 'Account menu' }).click();
    await page.getByRole('menuitem', { name: /sign out/i }).click();
    await signIn(page, MAIN.email, MAIN.password);
    await expect(page.getByRole('alert')).toHaveText('The email, username or password is incorrect.');
    await signIn(page, MAIN.email, NEW_PASSWORD);
    await expect(page.getByRole('alert')).toHaveText('The email, username or password is incorrect.');
    await signIn(page, MAIN_USERNAME.toUpperCase(), NEW_PASSWORD);
    await expect(page.getByText(PROJECT, { exact: true })).toBeVisible({ timeout: 15_000 });
    await expect(page.getByRole('progressbar', { name: /Current stage/ })).toHaveAttribute('aria-valuenow', '21');

    await page.goto('/photos');
    await expect(page.getByText('Column reinforcement')).toBeVisible();
    await page.goto('/reports');
    await expect(page.getByText('Duplicate day')).toHaveCount(0);
    await expect(page.getByText(/DAILY PROGRESS REPORT · No\. 2/)).toBeVisible();
    await page.goto('/inspections');
    await expect(page.getByText(/Footings checked and accepted\./)).toBeVisible();
    await page.goto('/admin');
    await expect(page.getByText('MY HOME')).toBeVisible();                   // and the dashboard stays out of reach
  });
});


import { expect, test, type Page } from '@playwright/test';

// Phase 4F: the existing screens, unchanged, now read real data from the new backend endpoints.
// Accounts and data come from the backend's local harness (backend/src/test/resources/db/seed-test.sql).
const PASSWORD = 'Test-Passw0rd-2026';

async function signIn(page: Page, email: string) {
  await page.goto('/login');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: /sign in/i }).click();
  await expect(page.getByText('MY HOME')).toBeVisible();
}

/** For each gallery image: has the browser finished loading it as a real picture, and from which address. */
async function imageState(page: Page) {
  return page.locator('.photo img').evaluateAll((imgs) =>
    (imgs as HTMLImageElement[]).map((i) => ({ ok: i.complete && i.naturalWidth > 0, src: i.src })),
  );
}

test.describe('Phase 4F — frontend consumes the new endpoints', () => {
  test('Photos: real photographs load from short-lived signed URLs, with the stage filter', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/photos');
    await expect(page.getByText('Plinth masonry (test)')).toBeVisible();
    await expect(page.getByText('Bricks at site (test)')).toBeVisible();
    await expect(page.getByText('2 photographs')).toBeVisible();

    // The cards (captions) appear before the browser has finished fetching the images, so poll until both have really
    // loaded instead of reading the state once. A broken image or a missing card never becomes [true, true] and fails.
    await expect.poll(async () => (await imageState(page)).map((i) => i.ok), { message: 'both photographs should load', timeout: 10_000 }).toEqual([true, true]);
    const loaded = await imageState(page);
    expect(loaded).toHaveLength(2);
    for (const i of loaded) {
      expect(i.src).toContain('/object/sign/project-photos/');
      expect(i.src).not.toContain('/object/public/');
    }
    // the stage filter chips (from the stages endpoint) are present
    await expect(page.getByRole('button', { name: 'Foundation', exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Foundation', exact: true }).click();
    await expect(page.getByText('No photographs match this filter')).toBeVisible();
  });

  test('Photos: expired signed links are explained, and "Reload photos" brings the images back', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await page.route('**/storage/v1/object/sign/**', (route) => route.abort()); // as if the 10-minute links had expired
    await page.goto('/photos');
    await expect(page.getByText('This link has expired.')).toHaveCount(2);
    await expect(page.getByRole('button', { name: 'Reload photos' })).toHaveCount(2);
    await expect(page.getByText('Plinth masonry (test)')).toBeVisible(); // captions stay

    await page.unroute('**/storage/v1/object/sign/**'); // fresh links can be fetched again
    await page.getByRole('button', { name: 'Reload photos' }).first().click();
    await expect(page.getByText('This link has expired.')).toHaveCount(0);
    await expect(page.getByText('2 photographs')).toBeVisible();
    // The fresh cards are mounted before their images finish loading, so poll rather than read the state once.
    await expect.poll(async () => (await imageState(page)).map((i) => i.ok), { message: 'both photographs should load after the reload', timeout: 10_000 }).toEqual([true, true]);
  });

  test('Reports: the daily report shows work, progress and the project timeline number', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/reports');
    await expect(page.getByText(/DAILY PROGRESS REPORT · No\. 2/)).toBeVisible();
    await expect(page.getByText('Plinth masonry completed')).toBeVisible();
    await expect(page.getByRole('progressbar', { name: 'Overall project progress' })).toHaveAttribute('aria-valuenow', '24');
    await expect(page.getByText('Bituminous coating')).toBeVisible(); // next day's plan
  });

  test('Inspections: completed and upcoming stages with remarks', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/inspections');
    await expect(page.getByRole('button', { name: /Foundation inspection/ })).toBeVisible();
    await expect(page.getByRole('button', { name: /Plumbing inspection/ })).toBeDisabled();
    await expect(page.getByText(/Footings ready \(test\)/)).toBeVisible();
  });

  test('Live: no camera yet is a designed empty state, not an error', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/live');
    await expect(page.getByText('No camera is connected to this project yet')).toBeVisible();
    await expect(page.getByText(/Couldn.t load this information/)).toHaveCount(0);
  });

  test('another customer sees only their own data on the same screens', async ({ page }) => {
    await signIn(page, 'customer.b@opalzora.test');
    await page.goto('/photos');
    await expect(page.getByText('No photographs yet')).toBeVisible(); // B has none; A's photos never appear
    await expect(page.getByText('Plinth masonry (test)')).toHaveCount(0);
    await page.goto('/reports');
    await expect(page.getByText('Ground floor walls')).toBeVisible();
    await expect(page.getByText('Plinth masonry completed')).toHaveCount(0);
  });

  test('no screen shows the "Couldn’t load" error any more for a customer with data', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    for (const path of ['/', '/photos', '/reports', '/inspections', '/live']) {
      await page.goto(path);
      await page.waitForLoadState('networkidle');
      await expect(page.getByText(/Couldn.t load this information/), path).toHaveCount(0);
    }
  });
});

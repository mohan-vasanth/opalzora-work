import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/errors';
import type { LiveViewApi, Photo, PhotoQuery } from '../api/types';
import { demoApi } from '../demo/demoApi';
import { renderAt, signIn } from '../test/render';

/**
 * Signed photo links last 10 minutes. These tests simulate the expiry (the browser fires `error` on the <img>) and
 * check that the customer is told what happened and can fetch fresh links without losing their place.
 */

/** The demo data source, but every listPhotos call returns URLs carrying a version, as freshly signed links would. */
function signedApi() {
  let version = 0;
  const calls: Array<{ projectId: string; query: PhotoQuery }> = [];
  const state = { failNext: false };
  const listPhotos = vi.fn(async (projectId: string, query: PhotoQuery): Promise<Photo[]> => {
    calls.push({ projectId, query: { ...query } });
    if (state.failNext) {
      state.failNext = false;
      throw new ApiError('NETWORK', 'offline');
    }
    version += 1;
    return (await demoApi.listPhotos(projectId, query)).map((p) => ({ ...p, url: `${p.url}?signed=v${version}` }));
  });
  const api: LiveViewApi = { ...demoApi, listPhotos };
  return { api, calls, state, listPhotos };
}

const gallery = () => document.querySelector('.gal') as HTMLElement;
const galleryImages = () => [...gallery().querySelectorAll('img')] as HTMLImageElement[];
const expire = (imgs: HTMLElement[]) => imgs.forEach((i) => fireEvent.error(i));

describe('customer Photos: expired signed links', () => {
  it('explains the expiry and "Reload photos" restores the images with fresh links, for the same project, day and stage', async () => {
    await signIn();
    const user = userEvent.setup();
    const { api, calls, listPhotos } = signedApi();
    renderAt('/photos', api);
    await screen.findByText('PCC 1:4:8 flooring base');
    expect(screen.getByText('3 photographs')).toBeInTheDocument();
    const firstCall = calls[0];
    const oldSources = galleryImages().map((i) => i.getAttribute('src'));
    expect(oldSources.every((s) => s?.includes('signed=v1'))).toBe(true);

    expire(galleryImages());
    // no broken image icons are left: each tile says what happened and offers the reload
    expect(galleryImages()).toHaveLength(0);
    expect(screen.getAllByText('This link has expired.')).toHaveLength(3);
    expect(screen.getAllByRole('button', { name: 'Reload photos' })).toHaveLength(3);
    expect(screen.getByText('PCC 1:4:8 flooring base')).toBeInTheDocument(); // captions stay

    const before = listPhotos.mock.calls.length;
    await user.click(screen.getAllByRole('button', { name: 'Reload photos' })[0]);

    await waitFor(() => expect(galleryImages()).toHaveLength(3));
    expect(listPhotos.mock.calls.length).toBe(before + 1); // one request, not one per tile
    expect(calls.at(-1)).toEqual(firstCall); // same project, same day, same stage
    expect(galleryImages().every((i) => i.getAttribute('src')?.includes('signed=v2'))).toBe(true);
    expect(screen.queryByText('This link has expired.')).not.toBeInTheDocument();
    expect(screen.getByText('3 photographs')).toBeInTheDocument();
  });

  it('asks for only one reload even if two "Reload photos" buttons are pressed at the same moment', async () => {
    await signIn();
    const { api, listPhotos } = signedApi();
    renderAt('/photos', api);
    await screen.findByText('PCC 1:4:8 flooring base');
    expire(galleryImages());
    const [first, second] = screen.getAllByRole('button', { name: 'Reload photos' });
    const before = listPhotos.mock.calls.length;
    // two tiles pressed in the same tick: the reloads are batched into a single request
    act(() => {
      first.click();
      second.click();
    });
    await waitFor(() => expect(galleryImages()).toHaveLength(3));
    expect(listPhotos.mock.calls.length).toBe(before + 1);
    // and once the reload has started the buttons are gone, so a further click cannot start another one
    expect(screen.queryByRole('button', { name: 'Reload photos' })).not.toBeInTheDocument();
  });

  it('keeps the chosen day and construction stage through a reload', async () => {
    await signIn();
    const user = userEvent.setup();
    const { api, calls } = signedApi();
    renderAt('/photos', api);
    await screen.findByText('PCC 1:4:8 flooring base');
    await user.click(screen.getByRole('button', { name: 'All dates' }));
    await user.click(screen.getByRole('button', { name: 'Foundation' }));
    expect(await screen.findByText('4 photographs')).toBeInTheDocument();
    const shown = galleryImages().map((i) => i.alt);

    expire(galleryImages());
    await user.click(screen.getAllByRole('button', { name: 'Reload photos' })[0]);
    await waitFor(() => expect(galleryImages()).toHaveLength(4));

    expect(calls.at(-1)?.query.date).toBeUndefined(); // "All dates"
    expect(calls.at(-1)?.query.stageId).toBe('s1'); // Foundation
    expect(screen.getByRole('button', { name: 'Foundation' })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: 'All dates' })).toHaveAttribute('aria-pressed', 'true');
    expect(galleryImages().map((i) => i.alt)).toEqual(shown);
  });

  it('shows a useful error when the reload fails, and "Try again" brings the photos back', async () => {
    await signIn();
    const user = userEvent.setup();
    const { api, state } = signedApi();
    renderAt('/photos', api);
    await screen.findByText('PCC 1:4:8 flooring base');
    expire(galleryImages());

    state.failNext = true;
    await user.click(screen.getAllByRole('button', { name: 'Reload photos' })[0]);
    const alert = await screen.findByRole('alert');
    expect(within(alert).getByText(/Unable to reach Opalzora Live View/)).toBeInTheDocument();
    // the day and stage selectors are still there
    expect(screen.getByRole('group', { name: 'Choose a day' })).toBeInTheDocument();

    await user.click(within(alert).getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(galleryImages()).toHaveLength(3));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('a photo viewer whose image link expired says so, and next / Escape still work', async () => {
    await signIn();
    const user = userEvent.setup();
    const { api } = signedApi();
    renderAt('/photos', api);
    await screen.findByText('PCC 1:4:8 flooring base');
    await user.click(screen.getByRole('button', { name: 'Open photo: PCC 1:4:8 flooring base' }));
    const dialog = screen.getByRole('dialog', { name: 'Photo viewer' });

    fireEvent.error(within(dialog).getByRole('img'));
    expect(within(dialog).getByText(/This link has expired/)).toBeInTheDocument();
    expect(within(dialog).queryByRole('img')).not.toBeInTheDocument();

    await user.keyboard('{ArrowRight}');
    expect(within(dialog).getByText(/2 of 3/)).toBeInTheDocument();
    expect(within(dialog).getByRole('img')).toBeInTheDocument(); // the next photo is shown normally
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('healthy photos are unchanged: no expiry message, tiles still open the viewer', async () => {
    await signIn();
    const user = userEvent.setup();
    renderAt('/photos', signedApi().api);
    await screen.findByText('PCC 1:4:8 flooring base');
    expect(screen.queryByText(/link has expired/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Reload photos' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Open photo: PCC 1:4:8 flooring base' }));
    expect(screen.getByRole('dialog', { name: 'Photo viewer' })).toBeInTheDocument();
  });
});

describe('customer Inspections: expired photo link', () => {
  it('explains the expiry without offering a reload button that could not work there', async () => {
    await signIn();
    renderAt('/inspections');
    await screen.findByText('Masonry inspection');
    const photos = document.querySelectorAll('.ph2 img');
    expect(photos.length).toBeGreaterThan(0);
    fireEvent.error(photos[0]);
    expect(screen.getByText('This link has expired. Reload the page.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Reload photos' })).not.toBeInTheDocument();
  });
});

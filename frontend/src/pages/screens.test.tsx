import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { formatDate } from '../lib/time';
import { renderAt, signIn } from '../test/render';

function daysAgo(n: number) {
  const d = new Date();
  d.setDate(d.getDate() - n);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}
const chipName = (n: number) => formatDate(daysAgo(n), { day: 'numeric', month: 'long', year: 'numeric' });

describe('navigation and layout', () => {
  it('moves between the five screens and marks the active tab', async () => {
    await signIn();
    const user = userEvent.setup();
    renderAt('/');
    await screen.findByText('Demo Residence');
    const nav = screen.getByRole('navigation', { name: 'Live View sections' });

    for (const [tab, heading] of [
      ['Live CCTV', 'Live CCTV Access'],
      ['Photos', 'Daily Progress Photographs'],
      ['Reports', 'Daily Progress Report'],
      ['Inspections', 'Stage-wise Quality Inspections'],
      ['Home', null],
    ] as const) {
      await user.click(within(nav).getByRole('button', { name: new RegExp(tab) }));
      expect(within(nav).getByRole('button', { name: new RegExp(tab) })).toHaveAttribute('aria-current', 'page');
      if (heading) expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument();
    }
    expect(await screen.findByText('MY HOME')).toBeInTheDocument();
  });

  it('hides the project switcher when the customer has one project', async () => {
    await signIn();
    renderAt('/');
    await screen.findByText('Demo Residence');
    expect(screen.queryByLabelText('Project')).not.toBeInTheDocument();
  });

  it('shows the switcher for two projects and switches all data', async () => {
    await signIn('multi@opalzora.test');
    const user = userEvent.setup();
    renderAt('/');
    const select = await screen.findByLabelText('Project');
    expect(await screen.findByText('Demo Residence')).toBeInTheDocument();
    await user.selectOptions(select, 'demo-p2');
    expect(await screen.findByText('Demo Villa (new)')).toBeInTheDocument();
    expect(screen.getByText('No photos yet')).toBeInTheDocument();
    expect(screen.getByText('No report yet')).toBeInTheDocument();
  });
});

describe('Home', () => {
  it('shows project information, progress and stages from the data source', async () => {
    await signIn();
    renderAt('/');
    expect(await screen.findByText('Demo Customer')).toBeInTheDocument();
    expect(screen.getByText('Start date')).toBeInTheDocument();
    expect(screen.getByText('Expected completion')).toBeInTheDocument();
    expect(screen.getByRole('progressbar', { name: /Current stage: Plinth & floor base/ })).toHaveAttribute('aria-valuenow', '24');
    const stages = screen.getByRole('list', { name: 'Construction stages' });
    expect(within(stages).getAllByRole('listitem')).toHaveLength(5);
    // The Home camera card shows a labelled still photo, never a LIVE badge.
    expect(screen.getByText(/LATEST PHOTO ·/)).toBeInTheDocument();
    expect(screen.queryByText('Live')).not.toBeInTheDocument();
  });
});

describe('Photos', () => {
  it('filters by construction stage and by date, and opens the viewer', async () => {
    await signIn();
    const user = userEvent.setup();
    renderAt('/photos');
    expect(await screen.findByText('PCC 1:4:8 flooring base')).toBeInTheDocument();
    expect(screen.getByText('3 photographs')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Foundation' }));
    expect(await screen.findByText('No photographs match this filter')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'All dates' }));
    expect(await screen.findByText('Column concreting')).toBeInTheDocument();
    expect(screen.getByText('4 photographs')).toBeInTheDocument();
    expect(screen.queryByText('PCC 1:4:8 flooring base')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Open photo: Column concreting' }));
    const dialog = screen.getByRole('dialog', { name: 'Photo viewer' });
    // "Column concreting" is the second of the four foundation photos.
    expect(within(dialog).getByText(/2 of 4/)).toBeInTheDocument();
    await user.keyboard('{ArrowRight}');
    expect(within(dialog).getByText(/3 of 4/)).toBeInTheDocument();
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });
});

describe('Reports', () => {
  it('shows the latest report and switches by date', async () => {
    await signIn();
    const user = userEvent.setup();
    renderAt('/reports');
    expect(await screen.findByText(/DAILY PROGRESS REPORT · No\. 24/)).toBeInTheDocument();
    expect(screen.getByRole('progressbar', { name: 'Overall project progress' })).toHaveAttribute('aria-valuenow', '24');

    await user.click(screen.getByRole('button', { name: chipName(2) }));
    expect(await screen.findByText(/No\. 22/)).toBeInTheDocument();
    expect(screen.getByText('Plinth masonry with fly ash bricks in CM 1:5 completed')).toBeInTheDocument();
    expect(screen.getByText('Fly ash bricks')).toBeInTheDocument();
    expect(screen.getByText('1,500 nos')).toBeInTheDocument();
    expect(screen.getByText('Total on site').previousElementSibling).toHaveTextContent('11');
    expect(screen.getByText('Masonry inspection completed by the site engineer.')).toBeInTheDocument();
  });
});

describe('Inspections', () => {
  it('summarises statuses, opens details and keeps upcoming stages closed', async () => {
    await signIn();
    const user = userEvent.setup();
    renderAt('/inspections');
    expect(await screen.findByText('Masonry inspection')).toBeInTheDocument();
    const counts = screen.getAllByText(/^(Completed|In progress|Upcoming)$/, { selector: '.sum span' }).map((el) => el.previousElementSibling?.textContent);
    expect(counts).toEqual(['3', '1', '2']);

    // Latest inspection (masonry, in progress) is open by default and shows an unfinished item.
    expect(screen.getByText('Super structure walls: line, level and plumb')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Foundation inspection/ }));
    expect(await screen.findByText('PCC bed level checked')).toBeInTheDocument();
    expect(screen.getByText(/Footings ready for reinforcement/)).toBeInTheDocument();

    expect(screen.getByRole('button', { name: /Plumbing inspection/ })).toBeDisabled();
  });
});

import { useState } from 'react';
import { useApi } from '../app/ApiContext';
import { useCurrentProject } from '../app/ProjectContext';
import { ALL, DayChips } from '../components/DayChips';
import { Lightbox, PhotoCard } from '../components/Photos';
import { EmptyState, ErrorState, Loading, PageTitle, Tag } from '../components/ui';
import { formatClock, formatDate, longDate } from '../lib/time';
import { useAsync } from '../lib/useAsync';

export function PhotosPage() {
  const api = useApi();
  const project = useCurrentProject();
  const dates = useAsync(() => api.listPhotoDates(project.id), [api, project.id]);
  const stages = useAsync(() => api.getStages(project.id), [api, project.id]);
  const [pickedDate, setPickedDate] = useState<string | null>(null);
  const [stageId, setStageId] = useState<string>(ALL);
  const [viewer, setViewer] = useState<number | null>(null);

  const dateList = dates.data ?? [];
  const date = pickedDate && (pickedDate === ALL || dateList.includes(pickedDate)) ? pickedDate : (dateList[0] ?? null);

  const photos = useAsync(
    () =>
      date
        ? api.listPhotos(project.id, { date: date === ALL ? undefined : date, stageId: stageId === ALL ? undefined : stageId })
        : Promise.resolve([]),
    [api, project.id, date, stageId],
  );
  const list = photos.data ?? [];
  const stageList = [...(stages.data ?? [])].sort((a, b) => a.position - b.position);

  const tagText = date === ALL ? 'PHOTOS · ALL DATES' : date ? `PHOTOS · ${formatDate(date, { day: 'numeric', month: 'short', year: 'numeric' }).toUpperCase()}` : 'PHOTOS';
  const meta = (d: string, t: string | null) => [date === ALL ? formatDate(d, { day: 'numeric', month: 'short' }) : null, t ? formatClock(t) : null].filter(Boolean).join(' · ');

  return (
    <section className="wrap" data-view="photos">
      <PageTitle title="Daily Progress Photographs" lead="Daily photographs showing actual construction activities and the work completed at the site." />

      {dates.status === 'loading' && <Loading label="Loading photographs…" />}
      {dates.status === 'error' && <ErrorState error={dates.error} onRetry={dates.reload} />}
      {dates.status === 'success' && dateList.length === 0 && (
        <EmptyState icon="camera" title="No photographs yet">
          Daily photographs from your site will appear here as soon as the Opalzora team uploads them.
        </EmptyState>
      )}

      {dateList.length > 0 && date && (
        <>
          <div className="sec">
            <DayChips dates={dateList} selected={date} onSelect={setPickedDate} tz={project.timezone} label="Choose a day" allowAll />
            {stageList.length > 0 && (
              <>
                <div className="filter-label" id="stage-filter-label">
                  Construction stage
                </div>
                <div className="chips" role="group" aria-labelledby="stage-filter-label">
                  <button className="chip chip-t" aria-pressed={stageId === ALL} onClick={() => setStageId(ALL)}>
                    <b>All stages</b>
                  </button>
                  {stageList.map((s) => (
                    <button key={s.id} className="chip chip-t" aria-pressed={stageId === s.id} onClick={() => setStageId(s.id)}>
                      <b>{s.name}</b>
                    </button>
                  ))}
                </div>
              </>
            )}
          </div>

          <div className="dayhead">
            <Tag>{tagText}</Tag>
            <span className="cnt">{photos.status === 'success' ? `${list.length} photograph${list.length === 1 ? '' : 's'}` : ''}</span>
          </div>

          {photos.status === 'loading' && <Loading label="Loading photographs…" />}
          {photos.status === 'error' && <ErrorState error={photos.error} onRetry={photos.reload} />}
          {photos.status === 'success' && list.length === 0 && (
            <EmptyState icon="camera" title="No photographs match this filter">
              Try another day or choose “All stages”.
            </EmptyState>
          )}
          {list.length > 0 && (
            <div className="gal">
              {list.map((p, i) => (
                <PhotoCard key={p.id} url={p.url} caption={p.caption} meta={meta(p.photoDate, p.takenAt)} onOpen={() => setViewer(i)} onReload={photos.reload} />
              ))}
            </div>
          )}
        </>
      )}

      {viewer !== null && list.length > 0 && (
        <Lightbox
          items={list.map((p) => ({
            url: p.url,
            caption: p.caption,
            sub: [longDate(p.photoDate), p.takenAt ? formatClock(p.takenAt) : null, p.stageName].filter(Boolean).join(' · '),
          }))}
          index={viewer}
          onIndex={setViewer}
          onClose={() => setViewer(null)}
        />
      )}
    </section>
  );
}

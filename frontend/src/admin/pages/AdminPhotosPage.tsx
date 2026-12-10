import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { friendlyMessage } from '../../api/errors';
import { Lightbox } from '../../components/Photos';
import { ErrorState, Icon } from '../../components/ui';
import { formatClock, longDate, shortDate, todayIn } from '../../lib/time';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { Field, ProjectSelect, Skeleton } from '../ui/Controls';
import { useConfirm, useToast } from '../ui/Feedback';
import { PhotoUploader } from '../ui/PhotoUploader';
import type { Photo } from '../types';

/** One photo. If its signed link has expired (they last 10 minutes) it says so and offers to fetch fresh links. */
function Tile({ photo, onOpen, onDelete, onRefresh }: { photo: Photo; onOpen(): void; onDelete(): void; onRefresh(): void }) {
  const [broken, setBroken] = useState(false);
  return (
    <li className="ad-ph" style={{ listStyle: 'none' }}>
      {broken ? (
        <div className="gone" role="status">
          <span>This link has expired.</span>
          <button className="ad-btn ghost sm" onClick={onRefresh}>Reload photos</button>
        </div>
      ) : (
        <>
          <img src={photo.url} alt={photo.caption} loading="lazy" onError={() => setBroken(true)} />
          <button className="open" aria-label={`Open photo: ${photo.caption}`} onClick={onOpen} style={{ background: 'transparent' }} />
        </>
      )}
      <button className="del" aria-label={`Delete photo: ${photo.caption}`} onClick={onDelete}><Icon name="x" /></button>
      <div className="cap">{photo.caption}</div>
    </li>
  );
}

export function AdminPhotosPage() {
  const api = useAdminApi();
  const toast = useToast();
  const confirm = useConfirm();
  const [params, setParams] = useSearchParams();
  const projectId = params.get('project') ?? '';
  const [date, setDate] = useState('');
  const [stageId, setStageId] = useState('');
  const [viewer, setViewer] = useState<number | null>(null);
  // upload form fields
  const [photoDate, setPhotoDate] = useState(() => todayIn('Asia/Kolkata'));
  const [uploadStage, setUploadStage] = useState('');
  const [takenAt, setTakenAt] = useState('');

  const project = useAsync(() => (projectId ? api.getProject(projectId) : Promise.resolve(null)), [api, projectId], { keepPrevious: true });
  const stages = useAsync(() => (projectId ? api.listStages(projectId) : Promise.resolve([])), [api, projectId]);
  const dates = useAsync(() => (projectId ? api.listPhotoDates(projectId) : Promise.resolve([] as string[])), [api, projectId], { keepPrevious: true });
  const photos = useAsync(
    () => (projectId ? api.listPhotos(projectId, { date: date || undefined, stageId: stageId || undefined }) : Promise.resolve([] as Photo[])),
    [api, projectId, date, stageId],
    { keepPrevious: true },
  );
  const list = photos.data ?? [];

  const refreshAll = () => {
    photos.reload();
    dates.reload();
  };

  const remove = async (p: Photo) => {
    const ok = await confirm({
      title: 'Delete this photo?',
      message: <>“{p.caption}” ({shortDate(p.photoDate)}) will be removed permanently. Customers will no longer see it.</>,
      confirmLabel: 'Delete photo',
      danger: true,
    });
    if (!ok) return;
    try {
      await api.deletePhoto(p.id);
      toast.success('Photo deleted.');
      refreshAll();
    } catch (e) {
      toast.error(friendlyMessage(e));
    }
  };

  return (
    <>
      <PageHeader title="Photos" lead="Upload the day's site photographs and manage what customers see." />
      <div className="ad-filters">
        <ProjectSelect value={projectId} onChange={(id) => { setParams(id ? { project: id } : {}, { replace: true }); setDate(''); setStageId(''); }} />
      </div>

      {!projectId && <div className="ad-empty"><b>Choose a project</b>Photos are managed one project at a time.</div>}

      {projectId && (
        <>
          <section className="ad-card" aria-labelledby="up-h" style={{ marginBottom: 18 }}>
            <div className="ad-card-h"><h2 id="up-h">Upload photos</h2></div>
            <PhotoUploader
              upload={(files, captions, onProgress) => api.uploadPhotos(projectId, { files, captions, photoDate, stageId: uploadStage || undefined, takenAt: takenAt || undefined }, onProgress)}
              onDone={refreshAll}
              extraProblem={() => (photoDate ? null : 'Choose the date the photos were taken.')}
              extra={
                <>
                  <Field label="Photo date">{(p) => <input className="ad-in" {...p} type="date" value={photoDate} onChange={(e) => setPhotoDate(e.target.value)} />}</Field>
                  <Field label="Construction stage (optional)">
                    {(p) => (
                      <select className="ad-in" {...p} value={uploadStage} onChange={(e) => setUploadStage(e.target.value)}>
                        <option value="">No stage</option>
                        {(stages.data ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                      </select>
                    )}
                  </Field>
                  <Field label="Time taken (optional)">{(p) => <input className="ad-in" {...p} type="time" value={takenAt} onChange={(e) => setTakenAt(e.target.value)} />}</Field>
                </>
              }
            />
          </section>

          <section className="ad-card" aria-labelledby="gal-h">
            <div className="ad-card-h">
              <h2 id="gal-h">Gallery {photos.status === 'success' && <span className="ad-hint">({list.length})</span>}</h2>
            </div>
            <div className="ad-filters">
              <Field label="Date">
                {(p) => (
                  <select className="ad-in" {...p} value={date} onChange={(e) => setDate(e.target.value)}>
                    <option value="">All dates</option>
                    {(dates.data ?? []).map((d) => <option key={d} value={d}>{shortDate(d)}</option>)}
                  </select>
                )}
              </Field>
              <Field label="Stage">
                {(p) => (
                  <select className="ad-in" {...p} value={stageId} onChange={(e) => setStageId(e.target.value)}>
                    <option value="">All stages</option>
                    {(stages.data ?? []).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                  </select>
                )}
              </Field>
            </div>
            {photos.status === 'loading' && <Skeleton rows={4} tall />}
            {photos.status === 'error' && <ErrorState error={photos.error} onRetry={photos.reload} />}
            {photos.status === 'success' && list.length === 0 && <div className="ad-empty"><b>No photos {date || stageId ? 'match these filters' : 'yet'}</b>Upload the first photographs above.</div>}
            {list.length > 0 && (
              <ul className="ad-gal" aria-label="Photo gallery" style={{ padding: 0 }}>
                {list.map((p, i) => (
                  <Tile key={p.id + p.url} photo={p} onOpen={() => setViewer(i)} onDelete={() => void remove(p)} onRefresh={photos.reload} />
                ))}
              </ul>
            )}
          </section>
        </>
      )}

      {viewer !== null && list.length > 0 && (
        <Lightbox
          items={list.map((p) => ({ url: p.url, caption: p.caption, sub: [longDate(p.photoDate), p.takenAt ? formatClock(p.takenAt) : null, p.stageName].filter(Boolean).join(' · ') }))}
          index={viewer}
          onIndex={setViewer}
          onClose={() => setViewer(null)}
        />
      )}

      {project.data && (
        <div className="ad-onb-nav">
          <Link className="ad-btn ghost" to={`/admin/onboarding/${project.data.customerId}`}>
            <Icon name="left" /> Back
          </Link>
          <Link className="ad-btn" to={`/admin/onboarding/${project.data.customerId}`}>
            Continue <Icon name="right" />
          </Link>
        </div>
      )}
    </>
  );
}

import { useEffect, useRef, useState, type ReactNode } from 'react';
import { friendlyMessage } from '../../api/errors';
import { Icon } from '../../components/ui';
import type { UploadResponse } from '../types';
import { useToast } from './Feedback';

export const ACCEPTED_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const;
export const MAX_BYTES = 10 * 1024 * 1024;
export const MAX_FILES = 10;

export interface FileProblem {
  name: string;
  reason: string;
}

/**
 * Browser-side pre-check so obvious mistakes are explained before anything is sent. The backend repeats every check
 * on the real file contents, so this is a convenience, not a security control.
 */
export function checkPhotoFiles(files: File[], alreadySelected = 0): { valid: File[]; problems: FileProblem[] } {
  const valid: File[] = [];
  const problems: FileProblem[] = [];
  for (const f of files) {
    if (!(ACCEPTED_TYPES as readonly string[]).includes(f.type)) {
      problems.push({ name: f.name, reason: 'Only JPEG, PNG and WebP images are accepted.' });
    } else if (f.size > MAX_BYTES) {
      problems.push({ name: f.name, reason: 'The file is larger than 10 MB.' });
    } else if (f.size === 0) {
      problems.push({ name: f.name, reason: 'The file is empty.' });
    } else if (alreadySelected + valid.length >= MAX_FILES) {
      problems.push({ name: f.name, reason: `Only ${MAX_FILES} photos can be uploaded at a time.` });
    } else {
      valid.push(f);
    }
  }
  return { valid, problems };
}

interface Item {
  id: number;
  file: File;
  url: string;
  caption: string;
}

/** Choose photos, preview them, add captions, upload with progress. Used for project photos and inspection photos. */
export function PhotoUploader({
  upload,
  onDone,
  extra,
  extraProblem,
  label = 'Photos',
}: {
  upload(files: File[], captions: string[], onProgress: (p: number) => void): Promise<UploadResponse>;
  onDone(r: UploadResponse): void;
  extra?: ReactNode;
  /** return a message to block the upload (for example a missing date), or null */
  extraProblem?(): string | null;
  label?: string;
}) {
  const toast = useToast();
  const [items, setItems] = useState<Item[]>([]);
  const [problems, setProblems] = useState<FileProblem[]>([]);
  const [progress, setProgress] = useState<number | null>(null);
  const [result, setResult] = useState<UploadResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const seq = useRef(0);
  const urls = useRef<Set<string>>(new Set());
  const input = useRef<HTMLInputElement>(null);
  const busy = progress !== null;

  useEffect(() => {
    const all = urls.current;
    return () => all.forEach((u) => URL.revokeObjectURL(u));
  }, []);

  const pick = (list: FileList | null) => {
    if (!list) return;
    const { valid, problems: bad } = checkPhotoFiles([...list], items.length);
    const added = valid.map((file) => {
      const url = URL.createObjectURL(file);
      urls.current.add(url);
      return { id: ++seq.current, file, url, caption: '' };
    });
    setItems((cur) => [...cur, ...added]);
    setProblems(bad);
    setResult(null);
    setError(null);
    if (input.current) input.current.value = '';
  };

  const remove = (id: number) =>
    setItems((cur) => {
      const gone = cur.find((i) => i.id === id);
      if (gone) {
        URL.revokeObjectURL(gone.url);
        urls.current.delete(gone.url);
      }
      return cur.filter((i) => i.id !== id);
    });

  const start = async () => {
    const block = extraProblem?.();
    if (block) {
      setError(block);
      return;
    }
    setError(null);
    setProgress(0);
    try {
      const r = await upload(items.map((i) => i.file), items.map((i) => i.caption.trim()), setProgress);
      setResult(r);
      items.forEach((i) => {
        URL.revokeObjectURL(i.url);
        urls.current.delete(i.url);
      });
      setItems([]);
      if (r.created > 0) toast.success(`${r.created} photo${r.created === 1 ? '' : 's'} uploaded.`);
      if (r.rejected > 0) toast.error(`${r.rejected} file${r.rejected === 1 ? ' was' : 's were'} not uploaded. See the list below.`);
      onDone(r);
    } catch (e) {
      setError(friendlyMessage(e));
    } finally {
      setProgress(null);
    }
  };

  return (
    <div className="ad-drop" aria-label={`Upload ${label.toLowerCase()}`}>
      <div className="ad-form">
        {extra}
        <div className="ad-field full">
          <label htmlFor="photo-files">{label} (JPEG, PNG or WebP, up to 10 MB each, {MAX_FILES} at a time)</label>
          <input id="photo-files" ref={input} className="ad-in" type="file" multiple accept={ACCEPTED_TYPES.join(',')} disabled={busy} onChange={(e) => pick(e.target.files)} style={{ height: 'auto', padding: 10 }} />
        </div>
      </div>

      {problems.length > 0 && (
        <div className="alert bad" role="alert">
          <Icon name="x" />
          <div>
            <b>Some files were not added:</b>
            <ul style={{ marginTop: 4, paddingLeft: 18 }}>
              {problems.map((p, i) => <li key={i}>{p.name}: {p.reason}</li>)}
            </ul>
          </div>
        </div>
      )}

      {items.length > 0 && (
        <ul className="ad-prev" aria-label="Selected photos">
          {items.map((i) => (
            <li key={i.id}>
              <img src={i.url} alt={`Preview of ${i.file.name}`} />
              <div className="meta">
                <span style={{ overflowWrap: 'anywhere' }}>{i.file.name} · {(i.file.size / 1024 / 1024).toFixed(2)} MB</span>
                <input className="ad-in" aria-label={`Caption for ${i.file.name}`} placeholder="Caption (optional)" maxLength={200} value={i.caption} disabled={busy}
                  onChange={(e) => setItems((cur) => cur.map((x) => (x.id === i.id ? { ...x, caption: e.target.value } : x)))} />
                <button className="ad-link" disabled={busy} onClick={() => remove(i.id)}>Remove</button>
              </div>
            </li>
          ))}
        </ul>
      )}

      {busy && (
        <div>
          <div className="ad-bar" role="progressbar" aria-label="Upload progress" aria-valuenow={progress ?? 0} aria-valuemin={0} aria-valuemax={100}>
            <i style={{ width: `${progress}%` }} />
          </div>
          <span className="ad-hint">Uploading… {progress}%</span>
        </div>
      )}
      {error && <div className="alert bad" role="alert"><Icon name="x" /><span>{error}</span></div>}

      {result && (
        <ul className="ad-results" aria-label="Upload results">
          {result.results.map((r, i) => (
            <li key={i}>
              <span className={r.status === 'CREATED' ? 'ok' : 'no'}>{r.status === 'CREATED' ? 'Uploaded' : r.status === 'REJECTED' ? 'Rejected' : 'Failed'}</span>
              <span style={{ overflowWrap: 'anywhere' }}>{r.fileName}{r.reason ? ` — ${r.reason}` : ''}</span>
            </li>
          ))}
        </ul>
      )}

      <div className="ad-actions">
        <button className="ad-btn" onClick={() => void start()} disabled={busy || items.length === 0}>
          <Icon name="camera" /> {busy ? 'Uploading…' : items.length === 0 ? 'Upload photos' : `Upload ${items.length} photo${items.length === 1 ? '' : 's'}`}
        </button>
      </div>
    </div>
  );
}

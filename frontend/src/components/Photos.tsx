import { useEffect, useRef, useState } from 'react';
import { Icon } from './ui';

/** Shown in place of a photo whose signed link (valid for 10 minutes) has expired or could not be loaded. */
const GONE_PANEL: React.CSSProperties = {
  aspectRatio: '4 / 3',
  display: 'grid',
  placeContent: 'center',
  justifyItems: 'center',
  gap: 10,
  padding: '10px 10px 44px',
  textAlign: 'center',
  fontSize: 13,
  color: 'var(--gray)',
  background: '#efeadf',
};

/**
 * Photo with the navy caption bar and green top edge (pamphlet style). Opens the viewer on click.
 * If the image cannot be loaded (typically an expired signed link) it says so instead of showing a broken icon;
 * `onReload` adds a "Reload photos" button that asks the page for fresh links.
 */
export function PhotoCard({
  url,
  caption,
  meta,
  onOpen,
  onReload,
}: {
  url: string;
  caption: string;
  meta?: string;
  onOpen?: () => void;
  onReload?: () => void;
}) {
  // Remember which URL failed, so a card that receives a fresh URL shows the photo again by itself.
  const [badUrl, setBadUrl] = useState<string | null>(null);
  const cap = (
    <div className="cap">
      {caption}
      {meta && <span>{meta}</span>}
    </div>
  );

  if (badUrl === url) {
    // A plain <div>: a button cannot be nested inside the clickable photo button.
    return (
      <div className="photo">
        <div style={GONE_PANEL} role="status">
          <span>{onReload ? 'This link has expired.' : 'This link has expired. Reload the page.'}</span>
          {onReload && (
            <button type="button" className="btn ghost" style={{ height: 36, padding: '0 14px', fontSize: 12 }} onClick={onReload}>
              Reload photos
            </button>
          )}
        </div>
        {cap}
      </div>
    );
  }

  const body = (
    <>
      <img src={url} alt={caption} loading="lazy" onError={() => setBadUrl(url)} />
      {cap}
    </>
  );
  return onOpen ? (
    <button className="photo" onClick={onOpen} aria-label={`Open photo: ${caption}`}>
      {body}
    </button>
  ) : (
    <div className="photo">{body}</div>
  );
}

export interface LightboxItem {
  url: string;
  caption: string;
  sub: string;
}

/** Full-screen photo viewer with previous / next, keyboard (←, →, Esc) and focus handling. */
export function Lightbox({ items, index, onIndex, onClose }: { items: LightboxItem[]; index: number; onIndex(i: number): void; onClose(): void }) {
  const closeRef = useRef<HTMLButtonElement>(null);
  const [badUrl, setBadUrl] = useState<string | null>(null);
  const n = items.length;
  const item = items[((index % n) + n) % n];

  useEffect(() => {
    const opener = document.activeElement as HTMLElement | null;
    closeRef.current?.focus();
    return () => opener?.focus?.();
  }, []);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
      if (e.key === 'ArrowLeft') onIndex((index - 1 + n) % n);
      if (e.key === 'ArrowRight') onIndex((index + 1) % n);
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [index, n, onClose, onIndex]);

  if (!item) return null;
  return (
    <div className="lb" role="dialog" aria-modal="true" aria-label="Photo viewer" onClick={(e) => e.target === e.currentTarget && onClose()}>
      <button className="x" ref={closeRef} aria-label="Close" onClick={onClose}>
        <Icon name="x" />
      </button>
      <figure onClick={(e) => e.target === e.currentTarget && onClose()}>
        <div>
          {badUrl === item.url ? (
            <div role="status" style={{ ...GONE_PANEL, padding: 24, minWidth: 'min(80vw, 420px)', color: '#fff', background: 'rgba(255,255,255,.1)' }}>
              This link has expired. Close the viewer and reload the photos.
            </div>
          ) : (
            <img src={item.url} alt={item.caption} onError={() => setBadUrl(item.url)} />
          )}
          <figcaption>
            <b>{item.caption}</b>
            <span>
              {item.sub} · {(((index % n) + n) % n) + 1} of {n}
            </span>
          </figcaption>
        </div>
      </figure>
      {n > 1 && (
        <div className="nv">
          <button aria-label="Previous photo" onClick={() => onIndex((index - 1 + n) % n)}>
            <Icon name="left" />
          </button>
          <button aria-label="Next photo" onClick={() => onIndex((index + 1) % n)}>
            <Icon name="right" />
          </button>
        </div>
      )}
    </div>
  );
}

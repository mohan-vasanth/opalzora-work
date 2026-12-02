import { useEffect, useRef } from 'react';
import { Icon } from './ui';

/** Photo with the navy caption bar and green top edge (pamphlet style). Opens the viewer on click. */
export function PhotoCard({ url, caption, meta, onOpen }: { url: string; caption: string; meta?: string; onOpen?: () => void }) {
  const body = (
    <>
      <img src={url} alt={caption} loading="lazy" />
      <div className="cap">
        {caption}
        {meta && <span>{meta}</span>}
      </div>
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
          <img src={item.url} alt={item.caption} />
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

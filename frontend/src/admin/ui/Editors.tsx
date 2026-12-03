import { Icon } from '../../components/ui';

/** A list of single-line text items (work completed, next day's plan). */
export function StringListEditor({
  label,
  items,
  onChange,
  placeholder,
  error,
  max = 30,
}: {
  label: string;
  items: string[];
  onChange(items: string[]): void;
  placeholder?: string;
  error?: string;
  max?: number;
}) {
  return (
    <fieldset className="ad-field full" style={{ border: 0, padding: 0 }}>
      <legend style={{ fontSize: 11, fontWeight: 700, letterSpacing: 1.2, color: 'var(--navy)', textTransform: 'uppercase', marginBottom: 6 }}>{label}</legend>
      <div className="ad-rows">
        {items.map((v, i) => (
          <div className="ad-rowf" key={i}>
            <input className="ad-in" aria-label={`${label} ${i + 1}`} placeholder={placeholder} maxLength={300} value={v}
              onChange={(e) => onChange(items.map((x, j) => (j === i ? e.target.value : x)))} />
            <button type="button" className="ad-icon-btn" aria-label={`Remove ${label} ${i + 1}`} onClick={() => onChange(items.filter((_, j) => j !== i))}>
              <Icon name="x" />
            </button>
          </div>
        ))}
      </div>
      <div style={{ marginTop: 8 }}>
        <button type="button" className="ad-btn ghost sm" disabled={items.length >= max} onClick={() => onChange([...items, ''])}>+ Add</button>
      </div>
      {error && <span className="ad-err">{error}</span>}
    </fieldset>
  );
}

export interface ManpowerRow { role: string; headcount: string }
export interface MaterialRow { material: string; quantity: string; unit: string }

export function ManpowerEditor({ rows, onChange, error }: { rows: ManpowerRow[]; onChange(r: ManpowerRow[]): void; error?: string }) {
  return (
    <fieldset className="ad-field full" style={{ border: 0, padding: 0 }}>
      <legend style={{ fontSize: 11, fontWeight: 700, letterSpacing: 1.2, color: 'var(--navy)', textTransform: 'uppercase', marginBottom: 6 }}>Manpower deployed</legend>
      <div className="ad-rows">
        {rows.map((r, i) => (
          <div className="ad-rowf two" key={i}>
            <input className="ad-in" aria-label={`Role ${i + 1}`} placeholder="Role, e.g. Masons" maxLength={60} value={r.role}
              onChange={(e) => onChange(rows.map((x, j) => (j === i ? { ...x, role: e.target.value } : x)))} />
            <input className="ad-in" aria-label={`Head count ${i + 1}`} placeholder="Count" inputMode="numeric" value={r.headcount}
              onChange={(e) => onChange(rows.map((x, j) => (j === i ? { ...x, headcount: e.target.value } : x)))} />
            <button type="button" className="ad-icon-btn" aria-label={`Remove role ${i + 1}`} onClick={() => onChange(rows.filter((_, j) => j !== i))}><Icon name="x" /></button>
          </div>
        ))}
      </div>
      <div style={{ marginTop: 8 }}>
        <button type="button" className="ad-btn ghost sm" disabled={rows.length >= 20} onClick={() => onChange([...rows, { role: '', headcount: '' }])}>+ Add role</button>
      </div>
      {error && <span className="ad-err">{error}</span>}
    </fieldset>
  );
}

export function MaterialsEditor({ rows, onChange, error }: { rows: MaterialRow[]; onChange(r: MaterialRow[]): void; error?: string }) {
  return (
    <fieldset className="ad-field full" style={{ border: 0, padding: 0 }}>
      <legend style={{ fontSize: 11, fontWeight: 700, letterSpacing: 1.2, color: 'var(--navy)', textTransform: 'uppercase', marginBottom: 6 }}>Materials received</legend>
      <div className="ad-rows">
        {rows.map((r, i) => (
          <div className="ad-rowf three" key={i}>
            <input className="ad-in" aria-label={`Material ${i + 1}`} placeholder="Material" maxLength={100} value={r.material}
              onChange={(e) => onChange(rows.map((x, j) => (j === i ? { ...x, material: e.target.value } : x)))} />
            <input className="ad-in" aria-label={`Quantity ${i + 1}`} placeholder="Qty" inputMode="decimal" value={r.quantity}
              onChange={(e) => onChange(rows.map((x, j) => (j === i ? { ...x, quantity: e.target.value } : x)))} />
            <input className="ad-in" aria-label={`Unit ${i + 1}`} placeholder="Unit" maxLength={20} value={r.unit}
              onChange={(e) => onChange(rows.map((x, j) => (j === i ? { ...x, unit: e.target.value } : x)))} />
            <button type="button" className="ad-icon-btn" aria-label={`Remove material ${i + 1}`} onClick={() => onChange(rows.filter((_, j) => j !== i))}><Icon name="x" /></button>
          </div>
        ))}
      </div>
      <div style={{ marginTop: 8 }}>
        <button type="button" className="ad-btn ghost sm" disabled={rows.length >= 50} onClick={() => onChange([...rows, { material: '', quantity: '', unit: '' }])}>+ Add material</button>
      </div>
      {error && <span className="ad-err">{error}</span>}
    </fieldset>
  );
}

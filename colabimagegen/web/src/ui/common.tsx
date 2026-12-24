// Shared UI pieces: the web versions of the Android app's Common.kt helpers.
import { ReactNode, useEffect, useRef, useState } from "react";
import { LucideIcon, Zap, X, Loader2, Film, Image as ImageIcon, Layers, Star, Copy, CornerDownLeft, Search, Info } from "lucide-react";
import { HELP } from "../help";
import { useApp, A, say } from "../store";
import { LlmModel, familyColor, familyKey, familyLabel, isReady, llmBusy, llmReady } from "../api";

export function Card({ title, icon: Icon, children, className, action }: { title?: ReactNode; icon?: LucideIcon; children: ReactNode; className?: string; action?: ReactNode }) {
  return (
    <section className={"card " + (className ?? "")}>
      {title != null && <h3 className="card-title">{Icon && <Icon size={18} className="accent" />}<span className="grow">{title}</span>{action}</h3>}
      {children}
    </section>
  );
}

type BtnKind = "filled" | "outlined" | "text" | "danger" | "danger-outlined";
export function Btn({ kind = "filled", icon: Icon, children, onClick, disabled, big, full, title, type }: {
  kind?: BtnKind; icon?: LucideIcon; children?: ReactNode; onClick?: () => void; disabled?: boolean; big?: boolean; full?: boolean; title?: string; type?: "submit" | "button";
}) {
  return (
    <button type={type ?? "button"} title={title} className={`btn btn-${kind}${big ? " btn-big" : ""}${full ? " full" : ""}`} onClick={onClick} disabled={disabled}>
      {Icon && <Icon size={big ? 20 : 18} />}{children != null && <span>{children}</span>}
    </button>
  );
}

export function IconBtn({ icon: Icon, label, onClick, disabled, className }: { icon: LucideIcon; label: string; onClick?: () => void; disabled?: boolean; className?: string }) {
  return <button type="button" className={"icon-btn " + (className ?? "")} title={label} aria-label={label} onClick={onClick} disabled={disabled}><Icon size={22} /></button>;
}

/** A small button: an icon with its name under it, for rows of actions. */
/** Copies text; falls back to a hidden text box where the clipboard API is missing (plain http). */
export function copyText(text: string) {
  const done = () => say("Copied");
  if (navigator.clipboard?.writeText) { navigator.clipboard.writeText(text).then(done, () => fallback()); return; }
  fallback();
  function fallback() {
    const t = document.createElement("textarea");
    t.value = text; t.style.position = "fixed"; t.style.opacity = "0";
    document.body.appendChild(t); t.select();
    try { document.execCommand("copy"); done(); } catch { say("Could not copy: select the text and copy it"); }
    t.remove();
  }
}

/** Under a chat message: Copy it, or put it into the message box again (to change and send). */
export function MsgTools({ text, onReuse }: { text: string; onReuse?: (text: string) => void }) {
  if (!text.trim()) return null;
  return (
    <div className="msg-tools">
      <button type="button" title="Copy" aria-label="Copy" onClick={() => copyText(text)}><Copy size={14} /></button>
      {onReuse && <button type="button" title="Use again: put it into the message box" aria-label="Use again" onClick={() => onReuse(text)}><CornerDownLeft size={14} /></button>}
    </div>
  );
}

export function SmallAction({ icon: Icon, label, onClick, disabled }: { icon: LucideIcon; label: string; onClick?: () => void; disabled?: boolean }) {
  return <button type="button" className="small-action" onClick={onClick} disabled={disabled}><Icon size={22} /><span>{label}</span></button>;
}

/** 1-5 stars. With onRate: tap a star to rate, tap the same star again to clear. */
export function Stars({ value, onRate, size = 18 }: { value: number | null; onRate?: (r: number) => void; size?: number }) {
  if (!onRate && !value) return null;
  return (
    <span className="stars" role={onRate ? "radiogroup" : undefined} aria-label={value ? `${value} of 5 stars` : "Not rated"} onClick={(e) => onRate && e.stopPropagation()}>
      {[1, 2, 3, 4, 5].map((n) => onRate
        ? <button key={n} type="button" className={"star" + (n <= (value ?? 0) ? " on" : "")} aria-label={`${n} star${n > 1 ? "s" : ""}`}
            onClick={() => onRate(n === value ? 0 : n)}><Star size={size} fill={n <= (value ?? 0) ? "currentColor" : "none"} /></button>
        : <Star key={n} size={size} className={"star" + (n <= (value ?? 0) ? " on" : "")} fill={n <= (value ?? 0) ? "currentColor" : "none"} />)}
    </span>
  );
}

export function Chip({ on, onClick, children, disabled }: { on: boolean; onClick?: () => void; children: ReactNode; disabled?: boolean }) {
  return <button type="button" className={"chip" + (on ? " on" : "")} onClick={onClick} disabled={disabled}>{children}</button>;
}

export function Chips({ children, wrap }: { children: ReactNode; wrap?: boolean }) {
  return <div className={wrap ? "chips wrap" : "chips"}>{children}</div>;
}

export function Field({ label, value, onChange, placeholder, rows, type, onEnter, hint, error, disabled, autoFocus }: {
  label?: string; value: string; onChange: (v: string) => void; placeholder?: string; rows?: number; type?: string;
  onEnter?: () => void; hint?: ReactNode; error?: boolean; disabled?: boolean; autoFocus?: boolean;
}) {
  return (
    <label className={"field" + (error ? " error" : "")}>
      {label && <span className="field-label">{label}</span>}
      {rows ? (
        <textarea value={value} rows={rows} placeholder={placeholder} disabled={disabled} autoFocus={autoFocus} onChange={(e) => onChange(e.target.value)} />
      ) : (
        <input value={value} type={type ?? "text"} placeholder={placeholder} disabled={disabled} autoFocus={autoFocus} onChange={(e) => onChange(e.target.value)}
          onKeyDown={(e) => { if (e.key === "Enter" && onEnter) { e.preventDefault(); onEnter(); } }} />
      )}
      {hint != null && <span className="field-hint">{hint}</span>}
    </label>
  );
}

/** A dropdown: shows text(value), lets the user pick one of options. */
export function Picker<T>({ label, value, options, text, onPick, disabled }: {
  label: string; value: T; options: T[]; text?: (t: T) => string; onPick: (t: T) => void; disabled?: boolean;
}) {
  const t = text ?? ((x: T) => String(x));
  const i = options.indexOf(value);
  return (
    <label className="field">
      <span className="field-label">{label}</span>
      <select value={i < 0 ? "" : String(i)} disabled={disabled} onChange={(e) => onPick(options[+e.target.value])}>
        {i < 0 && <option value="">{value == null ? "" : t(value)}</option>}
        {options.map((o, k) => <option key={k} value={k}>{t(o)}</option>)}
      </select>
    </label>
  );
}

/** A small coloured capsule with a model family ("Pony", "Illustrious"...). */
export function FamilyTag({ family }: { family?: string | null }) {
  const f = familyKey(family), c = familyColor(f);
  return <span className="family-tag" style={{ color: c, background: `color-mix(in srgb, ${c} 16%, transparent)`, borderColor: `color-mix(in srgb, ${c} 45%, transparent)` }}>{familyLabel(f)}</span>;
}

/** A model dropdown that shows each model's family as a coloured capsule. */
export function ModelPicker({ label, value, options, family, onPick, disabled }: {
  label: string; value: string; options: string[]; family: (m: string) => string | null | undefined; onPick: (m: string) => void; disabled?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const away = (e: MouseEvent) => { if (box.current && !box.current.contains(e.target as Node)) setOpen(false); };
    const key = (e: KeyboardEvent) => { if (e.key === "Escape") { e.stopPropagation(); setOpen(false); } };
    document.addEventListener("mousedown", away);
    window.addEventListener("keydown", key, true);
    return () => { document.removeEventListener("mousedown", away); window.removeEventListener("keydown", key, true); };
  }, [open]);
  return (
    <div className="field" ref={box} style={{ position: "relative" }}>
      <span className="field-label">{label}</span>
      <button type="button" className="model-pick" disabled={disabled} aria-haspopup="listbox" aria-expanded={open} onClick={() => setOpen(!open)}>
        <span className="grow ellipsis">{value || "Choose a model"}</span>
        {value && <FamilyTag family={family(value)} />}
        <span className="muted" aria-hidden>▾</span>
      </button>
      {open && <div className="model-list" role="listbox" aria-label={label}>
        {options.map((m) => (
          <button type="button" key={m} role="option" aria-selected={m === value} className={m === value ? "on" : ""}
            onClick={() => { setOpen(false); if (m !== value) onPick(m); }}>
            <span className="grow ellipsis">{m}</span><FamilyTag family={family(m)} />
          </button>
        ))}
      </div>}
    </div>
  );
}

export function Switch({ on, onChange, label, hint }: { on: boolean; onChange: (v: boolean) => void; label: string; hint?: string }) {
  return (
    <label className="switch-row">
      <span className="grow"><span className="body">{label}</span>{hint && <span className="small muted block">{hint}</span>}</span>
      <input type="checkbox" className="switch" checked={on} onChange={(e) => onChange(e.target.checked)} />
    </label>
  );
}

export function Slider({ value, min, max, step, onChange, onCommit }: { value: number; min: number; max: number; step: number; onChange: (v: number) => void; onCommit?: (v: number) => void }) {
  return <input type="range" className="slider" value={value} min={min} max={max} step={step}
    onChange={(e) => onChange(+e.target.value)} onMouseUp={(e) => onCommit?.(+(e.target as HTMLInputElement).value)}
    onTouchEnd={(e) => onCommit?.(+(e.target as HTMLInputElement).value)} onKeyUp={(e) => onCommit?.(+(e.target as HTMLInputElement).value)} />;
}

export function Progress({ value }: { value?: number }) {
  return <div className={"progress" + (value == null ? " indeterminate" : "")}><div style={value == null ? undefined : { width: `${Math.max(2, Math.min(100, value * 100))}%` }} /></div>;
}

export const Spinner = ({ size = 18 }: { size?: number }) => <Loader2 size={size} className="spin" />;

export function Dialog({ title, children, actions, onClose, wide }: { title: ReactNode; children?: ReactNode; actions?: ReactNode; onClose: () => void; wide?: boolean }) {
  useEffect(() => {
    const k = (e: KeyboardEvent) => { if (e.key === "Escape") onClose(); };
    window.addEventListener("keydown", k);
    return () => window.removeEventListener("keydown", k);
  }, [onClose]);
  return (
    <div className="scrim" onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }}>
      <div className={"dialog" + (wide ? " wide" : "")} role="dialog" aria-modal="true">
        <div className="dialog-head"><h2>{title}</h2><IconBtn icon={X} label="Close" onClick={onClose} /></div>
        <div className="dialog-body">{children}</div>
        {actions && <div className="dialog-actions">{actions}</div>}
      </div>
    </div>
  );
}

export function minutesText(m: number) {
  if (m < 1) return "less than a minute";
  if (m < 60) return `${Math.floor(m)} min`;
  const r = Math.floor(m % 60);
  return `${Math.floor(m / 60)} h` + (r > 0 ? ` ${r} min` : "");
}

/** "Start the GPU first" card for the tabs that need a running session. */
export function GpuNeeded({ what }: { what: string }) {
  const s = useApp((x) => x.state);
  if (isReady(s)) return null;
  const starting = s?.state === "starting";
  return (
    <div className="notice" role="status" title={`${what[0].toUpperCase() + what.slice(1)} needs the GPU`}>
      <span className="dot" style={{ background: starting ? "var(--busy)" : "var(--off)" }} />
      <span className="grow">{starting ? "The GPU is starting…" : "The GPU is off"}</span>
      {!starting && <Btn kind="outlined" icon={Zap} onClick={() => A.setTab("SESSION")}>Start GPU</Btn>}
    </div>
  );
}

export function llmStateText(m: LlmModel) {
  switch (m.state) {
    case "ready": return "Loaded and ready";
    case "starting": return m.progress || "Starting…";
    case "downloading": case "loading": return m.progress || m.state[0].toUpperCase() + m.state.slice(1) + "…";
    case "error": return "Failed: " + (m.error ?? "unknown error");
    default: return "Not loaded";
  }
}

/** Pick a chat model of one role, see its state, start or stop it. */
export function LlmModelCard({ title, models, current, note, onPick }: { title: string; models: LlmModel[]; current: LlmModel | null; note: string; onPick: (n: string) => void }) {
  const gpuOk = useApp((x) => isReady(x.state));
  return (
    <Card title={title}>
      {current == null ? <p className="body">No model of this kind on the server.</p> : <>
        {models.length > 1 ? (
          <Picker label="Model" value={current} options={models} disabled={llmBusy(current)} onPick={(m) => onPick(m.name)}
            text={(m) => m.name + (m.sizeGb != null ? `  · ${m.sizeGb.toFixed(1)} GB` : "") + (llmReady(m) ? "  ✓" : "")} />
        ) : <p className="title-m">{current.name}</p>}
        {current.title && <p className="small muted">{current.title}</p>}
        <p className={"body " + (current.state === "ready" ? "ok" : current.state === "error" ? "err" : "")}>{llmStateText(current)}</p>
        {llmBusy(current) && <Progress />}
        <div className="row">
          {llmReady(current) || llmBusy(current)
            ? <Btn kind="outlined" disabled={!gpuOk} onClick={() => A.stopLlm(current.name)}>Stop and unload</Btn>
            : <Btn disabled={!gpuOk} onClick={() => A.startLlm(current.name)}>Start</Btn>}
        </div>
      </>}
      {note && <p className="small muted">{note}</p>}
    </Card>
  );
}

/** A LoRA's keywords as chips: click one to add it to the prompt. Chips of words already in the prompt are ticked. */
export function LoraKeywords({ words, prompt, onAdd }: { words: string[]; prompt: string; onAdd: (w: string) => void }) {
  const list = [...new Set(words.flatMap((w) => w.split(",")).map((w) => w.trim()).filter((w) => w))];
  return (
    <div className="chips wrap indent">
      <span className="small muted">Keywords (click to add):</span>
      {list.map((w) => {
        const inPrompt = prompt.toLowerCase().includes(w.toLowerCase());
        return <Chip key={w} on={inPrompt} onClick={() => { if (!inPrompt) onAdd(w); }}>{w}</Chip>;
      })}
    </div>
  );
}

/** Search box over a LoRA list: words in the name or keywords, any case. */
export function LoraSearch({ value, onChange, shown, total }: { value: string; onChange: (v: string) => void; shown: number; total: number }) {
  return (
    <div className="lora-search">
      <Search size={16} className="muted" />
      <input value={value} onChange={(e) => onChange(e.target.value)} placeholder="Search LoRAs by name or keyword" aria-label="Search LoRAs" />
      {value && <span className="small muted nowrap">{shown} of {total}</span>}
      {value && <IconBtn icon={X} label="Clear search" onClick={() => onChange("")} />}
    </div>
  );
}

export function LoraName({ name, words, on }: { name: string; words: string[]; on: boolean }) {
  return <span className="grow lora-name"><span className="body">{name}</span>{!on && words.length > 0 && <span className="small muted ellipsis block">{words.join(", ")}</span>}</span>;
}

export const appendKeyword = (prompt: string, word: string) => {
  const p = prompt.trimEnd().replace(/,$/, "");
  return p.trim() ? `${p}, ${word}` : word;
};

// -- pictures and videos from the server: fetched with the key, shown from memory
const cache = new Map<string, Promise<string>>();
const MAX = 500;
function blobUrl(name: string, thumb: boolean): Promise<string> {
  const k = (thumb ? "t:" : "f:") + name;
  const hit = cache.get(k);
  if (hit) { cache.delete(k); cache.set(k, hit); return hit; }
  const c = useApp.getState().client;
  if (!c) return Promise.reject(new Error("Not connected"));
  const p = c.imageBlob(name, thumb).then((b) => URL.createObjectURL(b));
  p.catch(() => cache.delete(k));
  cache.set(k, p);
  while (cache.size > MAX) {
    const [old, op] = cache.entries().next().value as [string, Promise<string>];
    cache.delete(old);
    op.then((u) => URL.revokeObjectURL(u)).catch(() => undefined);
  }
  return p;
}

export function useBlob(name: string | null, thumb: boolean) {
  const [url, setUrl] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);
  useEffect(() => {
    let live = true;
    setUrl(null); setErr(null);
    if (name) blobUrl(name, thumb).then((u) => live && setUrl(u)).catch((e) => live && setErr(e.message ?? "Could not load"));
    return () => { live = false; };
  }, [name, thumb]);
  return { url, err };
}

export function Thumb({ name, className, onClick, full, alt }: { name: string; className?: string; onClick?: () => void; full?: boolean; alt?: string }) {
  const { url } = useBlob(name, !full);
  return url ? <img src={url} className={"thumb " + (className ?? "")} onClick={onClick} alt={alt ?? ""} draggable={false} />
    : <div className={"thumb placeholder " + (className ?? "")} onClick={onClick} />;
}

/** Downloads the video once (with the key), then plays it on a loop. */
export function VideoPlayer({ name, className }: { name: string; className?: string }) {
  const { url, err } = useBlob(name, false);
  return (
    <div className={"video-box " + (className ?? "")}>
      {err ? <p className="body white">{err}</p> : url ? <video src={url} autoPlay loop controls playsInline /> : <Spinner size={36} />}
    </div>
  );
}


/** Create's Photo / Video switch at the top of both screens: they share one bottom-bar icon. */
/** Create's Photo / Video / Multi switch. Multi stays a God-mode feature. */
export function MediaSwitch({ kind }: { kind: "CREATE" | "VIDEO" | "MULTI" }) {
  const god = useApp((s) => s.mode) === "god";
  return (
    <div className="segmented">
      <button className={kind === "CREATE" ? "on" : ""} onClick={() => A.setCreateKind("CREATE")}><ImageIcon size={18} />Photo</button>
      <button className={kind === "VIDEO" ? "on" : ""} onClick={() => A.setCreateKind("VIDEO")}><Film size={18} />Video</button>
      {god && <button className={kind === "MULTI" ? "on" : ""} onClick={() => A.setCreateKind("MULTI")}><Layers size={18} />Multi</button>}
    </div>
  );
}

/** The i button: opens this screen's help (help/help.json). */
export function HelpButton({ topic, className }: { topic: string; className?: string }) {
  const [open, setOpen] = useState(false);
  const h = HELP[topic];
  if (!h) return null;
  return <>
    <IconBtn icon={Info} label={`Help: ${h.title}`} className={className} onClick={() => setOpen(true)} />
    {open && <Dialog title={h.title} onClose={() => setOpen(false)}>
      <div className="help-text">{h.text.map((t, k) => <p key={k}>{t}</p>)}</div>
    </Dialog>}
  </>;
}

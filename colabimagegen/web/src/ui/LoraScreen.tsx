import { useEffect, useMemo, useRef, useState } from "react";
import { ChevronLeft, ChevronRight, ExternalLink } from "lucide-react";
import { useApp, A } from "../store";
import { CatalogEntry, categoryText, civitaiPictures, familyKey, familyLabel, inMode, modeLabel } from "../api";
import { Chip, FamilyTag, IconBtn, Spinner } from "./common";

const pictureCache = new Map<string, Promise<string[]>>();
const picturesOf = (url: string) => {
  let p = pictureCache.get(url);
  if (!p) { p = civitaiPictures(url).catch(() => []); pictureCache.set(url, p); }
  return p;
};

/** LoRA explorer: every LoRA on the server, the model family it works with, its Civitai page and pictures. */
export function LoraScreen() {
  const cat = useApp((x) => x.catalog);
  const mode = useApp((x) => x.mode);
  const [q, setQ] = useState("");
  const [family, setFamily] = useState<string | null>(null);
  const [allModes, setAllModes] = useState(false);
  useEffect(() => { if (!cat) A.refreshCatalog(); }, [cat]);
  const loras = useMemo(() => (cat?.loras ?? []).filter((l) => allModes || inMode(l.category, mode)), [cat, mode, allModes]);
  const families = useMemo(() => [...new Set(loras.map((l) => familyKey(l.family)))].sort(), [loras]);
  const words = q.toLowerCase().split(/\s+/).filter(Boolean);
  const shown = loras.filter((l) => (family == null || familyKey(l.family) === family) &&
    words.every((w) => `${l.name} ${l.title ?? ""} ${l.triggerWords.join(" ")}`.toLowerCase().includes(w)));
  if (!cat) return <div className="page"><Spinner /></div>;
  return (
    <div className="page">
      <label className="field"><span className="field-label">Search LoRAs</span>
        <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="name or keyword" /></label>
      <div className="chips wrap">
        <Chip on={family == null} onClick={() => setFamily(null)}>All families</Chip>
        {families.map((f) => <Chip key={f} on={family === f} onClick={() => setFamily(family === f ? null : f)}>{familyLabel(f)}</Chip>)}
        <Chip on={allModes} onClick={() => setAllModes(!allModes)}>{mode ? `Every mode, not only ${modeLabel(mode)}` : "Every mode"}</Chip>
      </div>
      <p className="small muted">{shown.length} of {loras.length} LoRAs</p>
      <div className="lora-grid">{shown.map((l) => <LoraCard key={l.name} l={l} />)}</div>
    </div>
  );
}

function LoraCard({ l }: { l: CatalogEntry }) {
  return (
    <div className="lora-card">
      <LoraPictures l={l} />
      <div className="row nowrap" style={{ gap: 6, alignItems: "center" }}>
        <span className="grow ellipsis body" title={l.name}>{l.title || l.name}</span>
        <FamilyTag family={l.family} />
      </div>
      <div className="row nowrap" style={{ gap: 6, alignItems: "center" }}>
        <span className="small muted grow ellipsis" title={l.name}>{l.name} · {categoryText(l.category)}</span>
        {l.civitaiUrl && <a className="btn-link small" href={l.civitaiUrl} target="_blank" rel="noreferrer noopener"><ExternalLink size={14} /> Page</a>}
      </div>
      {l.triggerWords.length > 0 && <span className="small muted ellipsis" title={l.triggerWords.join(", ")}>{l.triggerWords.join(", ")}</span>}
    </div>
  );
}

/** The sample pictures of a LoRA's or model's Civitai page, loaded when it scrolls into view, with arrows. */
export function LoraPictures({ l }: { l: CatalogEntry }) {
  const ref = useRef<HTMLDivElement>(null);
  const [seen, setSeen] = useState(false);
  const [pics, setPics] = useState<string[] | null>(null);
  const [i, setI] = useState(0);
  useEffect(() => {
    const el = ref.current;
    if (!el || seen) return;
    const io = new IntersectionObserver((es) => { if (es.some((e) => e.isIntersecting)) { setSeen(true); io.disconnect(); } }, { rootMargin: "200px" });
    io.observe(el);
    return () => io.disconnect();
  }, [seen]);
  useEffect(() => {
    if (!seen || !l.civitaiUrl) return;
    let live = true;
    picturesOf(l.civitaiUrl).then((p) => { if (live) setPics(p); });
    return () => { live = false; };
  }, [seen, l.civitaiUrl]);
  const n = pics?.length ?? 0;
  return (
    <div ref={ref}>
      <div className="lora-pic">
        {!l.civitaiUrl ? <span className="small muted">No Civitai page</span>
          : pics == null ? <Spinner />
          : n === 0 ? <span className="small muted">No pictures</span>
          : <img src={pics[i % n]} alt={`${l.title ?? l.name}, picture ${(i % n) + 1} of ${n}`} loading="lazy" referrerPolicy="no-referrer" />}
        {n > 1 && <>
          <span className="lora-nav left"><IconBtn icon={ChevronLeft} label="Previous picture" onClick={() => setI((i - 1 + n) % n)} /></span>
          <span className="lora-nav right"><IconBtn icon={ChevronRight} label="Next picture" onClick={() => setI((i + 1) % n)} /></span>
          <span className="lora-count small">{(i % n) + 1}/{n}</span>
        </>}
      </div>
    </div>
  );
}

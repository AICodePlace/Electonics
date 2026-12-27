import { useEffect, useState } from "react";
import { ArrowLeft, Bot, Download, ExternalLink, KeyRound, Pencil, Plus, Star, ThumbsDown, ThumbsUp, Trash2 } from "lucide-react";
import { useApp, A } from "../store";
import { CATEGORIES, CatalogEntry, MANUAL_SITES, categoriesOf, categoryText, familiesFor, familyLabel, isVideoArch, manualSource, modeLabel, searchLoras, shortCount } from "../api";
import { LoraPictures } from "./LoraScreen";
import { Btn, Card, Chip, Dialog, Field, HelpButton, IconBtn, LoraSearch, Picker, Slider, Spinner } from "./common";

const categoryLabel = categoryText;
/** Where something added in [mode] goes: that mode; in God mode, Sex. */
export const defaultCategory = (mode: string) => (mode === "god" ? "sex" : mode);

/** Tap one mode or several ("sex,bdsm"). Every mode stands alone, and Gore never goes with a sexual mode. */
export function nextCategories(selected: string, c: string): string | null {
  const cs = categoriesOf(selected);
  if (c === "any") return "any";
  let next = cs.filter((x) => x !== "any");
  next = next.includes(c) ? next.filter((x) => x !== c) : [...next, c];
  next = c === "gore" ? (next.includes("gore") ? ["gore"] : next) : next.filter((x) => x !== "gore");
  return next.length ? CATEGORIES.filter((x) => next.includes(x)).join(",") : null;
}

export function CategoryChips({ selected, onSelect }: { selected: string; onSelect: (c: string) => void }) {
  const cs = categoriesOf(selected);
  return <>
    <span className="small">Shows in <span className="muted">(tap several for more than one mode)</span></span>
    <div className="chips wrap">{CATEGORIES.map((c) => <Chip key={c} on={cs.includes(c)} onClick={() => { const n = nextCategories(selected, c); if (n) onSelect(n); }}>{c === "any" ? "Every mode" : modeLabel(c)}</Chip>)}</div>
  </>;
}

/** The family a model or LoRA is made for: picks which LoRAs and models go together. Auto: from Civitai's base model. */
function FamilyPicker({ e }: { e: CatalogEntry }) {
  const fams = familiesFor(e.arch, e.kind);
  if (!fams.length) return null;
  const cur = e.family ?? fams[0];
  return <>
    <span className="small">Family <span className="muted">(which {e.kind === "loras" ? "models it works with" : "LoRAs go with it"})</span></span>
    <div className="chips wrap">
      {fams.map((f) => <Chip key={f} on={cur === f} onClick={() => { if (f !== cur) A.setFamily(e.kind, e.name, f); }}>{f === "any" ? "Every family" : familyLabel(f)}</Chip>)}
      <Chip on={false} onClick={() => A.setFamily(e.kind, e.name, "auto")}>Auto (from Civitai)</Chip>
    </div>
  </>;
}

export function KeywordsField({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  return <Field label="Keywords (comma-separated)" rows={2} value={value} onChange={onChange} placeholder="e.g. shibari, rope"
    hint="Click-to-add chips on Create, and Prompt AI puts them in the prompt." />;
}

/** The server's models and LoRAs: add from Civitai or by hand, remove, set default, tokens. */
export function CatalogScreen({ embedded = false, show = "all" }: { embedded?: boolean; show?: "all" | "models" | "loras" } = {}) {
  const cat = useApp((x) => x.catalog);
  const tokens = useApp((x) => x.tokens);
  const [civitai, setCivitai] = useState(false);
  const [byLink, setByLink] = useState(false);
  const [tokenFor, setTokenFor] = useState<string | null>(null);
  const [deleting, setDeleting] = useState<CatalogEntry | null>(null);
  const [q, setQ] = useState("");
  const stats = useApp((x) => x.civitaiStats);
  const [sort, setSortState] = useState(() => localStorage.getItem("imagegen.manage_sort") || "default");
  const setSort = (v: string) => { setSortState(v); localStorage.setItem("imagegen.manage_sort", v); };
  // Most likes: Civitai's thumbs up; ones without Civitai numbers go last (the catalog's own order otherwise).
  const sorted = (l: CatalogEntry[]) => sort === "default" ? l : [...l].sort((a, b) =>
    ((sort === "likes" ? stats[b.name]?.up : stats[b.name]?.downloads) ?? -1) - ((sort === "likes" ? stats[a.name]?.up : stats[a.name]?.downloads) ?? -1));
  const sortChips = <SortChips value={sort} onChange={setSort} />;
  return (
    <>
      {!embedded && <div className="subpage-bar"><IconBtn icon={ArrowLeft} label="Back" onClick={() => A.setPage(null)} /><h1 className="grow">Models & LoRAs</h1><HelpButton topic="CATALOG" /></div>}
      <Wrap embedded={embedded}>
        {show === "all" && <Card title="Download tokens" icon={KeyRound}>
          <TokenRow label="Civitai" set={tokens.civitai_token} hint="Needed for many Civitai downloads." onEdit={() => setTokenFor("civitai")} />
          <TokenRow label="civitai.red" set={tokens.civitai_red_token} hint="Civitai's adult site. Optional: the Civitai key is used if not set." onEdit={() => setTokenFor("civitai_red")} />
          <TokenRow label="Hugging Face" set={tokens.hf_token} hint="Only for gated Hugging Face models." onEdit={() => setTokenFor("hf")} />
        </Card>}
        <div className="row even">
          <Btn icon={Plus} onClick={() => { A.setCivitaiPreview(null); setCivitai(true); }}>Add from Civitai</Btn>
          <Btn kind="outlined" icon={Pencil} onClick={() => setByLink(true)}>Add by hand</Btn>
        </div>
        {!cat ? <Spinner size={32} /> : <>
          {show !== "loras" && <>
            <h3 className="title-m">Models{show === "models" ? ` (${cat.models.length})` : ""}</h3>
            {show === "models" && <div className="sticky-search"><LoraSearch value={q} onChange={setQ} shown={searchLoras(cat.models, q).length} total={cat.models.length} />{sortChips}</div>}
            {sorted(show === "models" ? searchLoras(cat.models, q) : cat.models).map((e) => <EntryCard key={"m/" + e.name} e={e} isDefault={e.name === cat.defaultModel} onDelete={() => setDeleting(e)} agent={embedded} />)}
          </>}
          {show !== "models" && <>
            <h3 className="title-m" style={{ marginTop: 8 }}>LoRAs{show === "loras" ? ` (${cat.loras.length})` : ""}</h3>
            {!cat.loras.length && <p className="muted">None yet.</p>}
            {cat.loras.length > 0 && <div className={embedded ? "sticky-search" : ""}><LoraSearch value={q} onChange={setQ} shown={searchLoras(cat.loras, q).length} total={cat.loras.length} />{sortChips}</div>}
            {sorted(searchLoras(cat.loras, q)).map((e) => <EntryCard key={"l/" + e.name} e={e} isDefault={false} onDelete={() => setDeleting(e)} agent={embedded} />)}
          </>}
        </>}
        <div style={{ height: 24 }} />
      </Wrap>
      {civitai && <CivitaiDialog onClose={() => setCivitai(false)} />}
      {byLink && <ManualAddDialog onClose={() => setByLink(false)} />}
      {tokenFor && <TokenDialog which={tokenFor} onClose={() => setTokenFor(null)} />}
      {deleting && (
        <Dialog title={`Remove ${deleting.name}?`} onClose={() => setDeleting(null)} actions={<>
          <Btn kind="text" onClick={() => setDeleting(null)}>Cancel</Btn>
          <Btn kind="danger" onClick={() => { const e = deleting; setDeleting(null); A.removeEntry(e); }}>Remove</Btn>
        </>}><p className="body">It is removed from the server's list. You can add it again later.</p></Dialog>
      )}
    </>
  );
}

/** A page of its own (with its scroll area), or the body of a tab that already has one. */
export function Wrap({ embedded, children }: { embedded: boolean; children: React.ReactNode }) {
  return embedded ? <div className="page">{children}</div> : <div className="content"><div className="page">{children}</div></div>;
}

function TokenRow({ label, set, hint, onEdit }: { label: string; set?: boolean; hint: string; onEdit: () => void }) {
  return (
    <div className="row nowrap">
      <div className="grow"><p className={"body " + (set ? "ok" : "")}>{label}: {set ? "set ✓" : "not set"}</p><p className="small muted">{hint}</p></div>
      <Btn kind="text" onClick={onEdit}>{set ? "Change" : "Set"}</Btn>
    </div>
  );
}

/** Sort order of the Manage lists: as added, most thumbs up (likes) on Civitai, or most downloads. */
function SortChips({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  return <div className="chips" style={{ marginTop: 6 }}>
    {([["default", "As added"], ["likes", "Most likes"], ["downloads", "Most downloads"]] as const).map(([k, l]) =>
      <Chip key={k} on={value === k} onClick={() => onChange(k)}>{l}</Chip>)}
  </div>;
}

/** Civitai's downloads, thumbs up (likes) and thumbs down for a model or LoRA, when it has a Civitai page. */
function CivitaiNumbers({ name }: { name: string }) {
  const st = useApp((x) => x.civitaiStats[name]);
  if (!st) return null;
  const item = (Icon: typeof Download, n: number | null, label: string) => n == null ? null
    : <span className="small muted row nowrap" style={{ gap: 4 }} title={label}><Icon size={14} />{shortCount(n)}</span>;
  return <div className="row" style={{ gap: 12 }}>{item(Download, st.downloads, "Downloads on Civitai")}{item(ThumbsUp, st.up, "Thumbs up (likes) on Civitai")}{item(ThumbsDown, st.down, "Thumbs down on Civitai")}</div>;
}

function EntryCard({ e, isDefault, onDelete, agent }: { e: CatalogEntry; isDefault: boolean; onDelete: () => void; agent?: boolean }) {
  const [editing, setEditing] = useState(false);
  const [w, setW] = useState(e.defaultWeight);
  useEffect(() => setW(e.defaultWeight), [e.defaultWeight]);
  return (
    <Card>
      <div className="row nowrap top">
        <div className="grow col">
          <span className="title-m">{e.name}</span>
          <div className="row">
            <span className="tag">{familyLabel(e.family ?? e.arch)}</span><span className="tag">{categoryLabel(e.category)}</span>
            {isDefault && <span className="tag">default</span>}
            {e.sizeMb != null && e.sizeMb > 0 && <span className="tag">{e.sizeMb >= 1024 ? `${(e.sizeMb / 1024).toFixed(1)} GB` : `${e.sizeMb} MB`}</span>}
          </div>
          {e.title && <span className="small muted">{e.title}</span>}
          <CivitaiNumbers name={e.name} />
        </div>
        {e.kind === "models" && <IconBtn icon={Star} label="Make default" className={isDefault ? "tert" : ""} onClick={() => { if (!isDefault) A.setDefaultModel(e.name); }} />}
        {e.civitaiUrl && <IconBtn icon={ExternalLink} label="Open on Civitai" onClick={() => window.open(e.civitaiUrl!, "_blank", "noopener,noreferrer")} />}
        {agent && !isVideoArch(e.arch) && <IconBtn icon={Bot} label="Use with the Agent" onClick={() => (e.kind === "loras" ? A.agentPickLora(e.name, e.defaultWeight, e.triggerWords) : A.agentPickModel(e.name))} />}
        <IconBtn icon={Trash2} label="Remove" disabled={isDefault} onClick={onDelete} />
      </div>
      {e.civitaiUrl && <div className="entry-pics"><LoraPictures l={e} /></div>}
      <FamilyPicker e={e} />
      {e.kind === "models" && <CategoryChips selected={e.category} onSelect={(c) => { if (c !== e.category) A.setModelCategory(e.name, c); }} />}
      {e.kind === "loras" ? <>
        <div className="row nowrap"><span className="small grow">Keywords: {e.triggerWords.join(", ") || "none"}</span><Btn kind="text" onClick={() => setEditing(true)}>Edit</Btn></div>
        <span className="small">Default weight: {w.toFixed(2)}</span>
        <Slider value={w} min={-1} max={2} step={0.05} onChange={(v) => setW(Math.round(v * 20) / 20)} onCommit={(v) => A.setLoraWeight(e.name, Math.round(v * 20) / 20)} />
        <CategoryChips selected={e.category} onSelect={(c) => { if (c !== e.category) A.setLoraCategory(e.name, c); }} />
      </> : e.triggerWords.length > 0 && <p className="small">Trigger words: {e.triggerWords.join(", ")}</p>}
      {editing && <KeywordsDialog name={e.name} initial={e.triggerWords.join(", ")} onClose={() => setEditing(false)} />}
    </Card>
  );
}

function KeywordsDialog({ name, initial, onClose }: { name: string; initial: string; onClose: () => void }) {
  const [t, setT] = useState(initial);
  return (
    <Dialog title={`Keywords for ${name}`} onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn><Btn onClick={() => { A.setLoraKeywords(name, t); onClose(); }}>Save</Btn>
    </>}><KeywordsField value={t} onChange={setT} /></Dialog>
  );
}

function CivitaiDialog({ onClose }: { onClose: () => void }) {
  const mode = useApp((x) => x.mode);
  const busy = useApp((x) => x.actionBusy);
  const tokens = useApp((x) => x.tokens);
  const p = useApp((x) => x.civitaiPreview);
  const [url, setUrl] = useState("");
  const [name, setName] = useState("");
  const [weight, setWeight] = useState(1);
  const [category, setCategory] = useState(defaultCategory(mode));
  const [keywords, setKeywords] = useState("");
  useEffect(() => { if (p) { setName(p.name); setWeight(p.defaultWeight); setKeywords(p.triggerWords.join(", ")); } }, [p]);
  return (
    <Dialog title="Add from Civitai" onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      {!p ? <Btn disabled={!url.trim() || busy} onClick={() => A.lookupCivitai(url)}>{busy ? <Spinner /> : "Look up"}</Btn>
        : <Btn disabled={!name.trim() || busy} onClick={() => A.addFromCivitai(url, name, weight, category, p.kind === "loras" ? keywords : null, onClose)}>Add</Btn>}
    </>}>
      <Field label="Civitai link" value={url} onChange={(v) => { setUrl(v); A.setCivitaiPreview(null); }} placeholder="https://civitai.com or civitai.red/models/…" onEnter={() => !p && url.trim() && A.lookupCivitai(url)} />
      {!p ? <p className="small muted">Paste the page link of a checkpoint or a LoRA (SDXL, Pony, Illustrious or SD 1.5), or of a Wan 2.2 TI2V-5B video LoRA. Links from civitai.red work too, and a model Civitai only shows on civitai.red is found there. Add ?modelVersionId=… for a specific version.</p> : <>
        <p className="title-m">{p.kind === "models" ? "Checkpoint (model)" : "LoRA"}</p>
        {p.title && <p className="body">{p.title}</p>}
        <p className="small">{p.baseModel ?? ""} → {p.arch === "sd15" ? "SD 1.5" : isVideoArch(p.arch) ? "video (Wan 2.2)" : "SDXL"}{p.sizeMb ? ` · ${p.sizeMb} MB` : ""}</p>
        {!tokens.civitai_token && !tokens.civitai_red_token && <p className="small tert">No Civitai token is set: the download may be refused.</p>}
        <Field label="Name" value={name} onChange={setName} />
        {p.kind === "loras" && <>
          <span className="body">Default weight: {weight.toFixed(2)}</span>
          <Slider value={weight} min={-1} max={2} step={0.05} onChange={(v) => setWeight(Math.round(v * 20) / 20)} />
          <KeywordsField value={keywords} onChange={setKeywords} />
          <CategoryChips selected={category} onSelect={setCategory} />
        </>}
      </>}
    </Dialog>
  );
}

/** Add a LoRA or model by hand: where it is, its name, group, base model, keywords and weight. */
function ManualAddDialog({ onClose }: { onClose: () => void }) {
  const mode = useApp((x) => x.mode);
  const busy = useApp((x) => x.actionBusy);
  const [lora, setLora] = useState(true);
  const [site, setSite] = useState("hf");
  const [link, setLink] = useState("");
  const [name, setName] = useState("");
  const [category, setCategory] = useState(defaultCategory(mode));
  const [family, setFamily] = useState("sdxl");
  const [keywords, setKeywords] = useState("");
  const [weight, setWeight] = useState(0.8);
  const families = lora ? ["sdxl", "pony", "illustrious", "sd15", "wan5b", "wan14b"] : ["sdxl", "pony", "illustrious", "sd15"];
  const src = manualSource(site, link, lora);
  const siteLabel = MANUAL_SITES.find((s) => s[0] === site)![1];
  return (
    <Dialog title="Add by hand" onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn disabled={!name.trim() || !("ok" in src) || busy} onClick={() => {
        if (!("ok" in src)) return;
        const arch = family === "sd15" ? "sd15" : family === "wan5b" || family === "wan14b" ? family : "sdxl";
        A.addByLink(lora ? "loras" : "models", name.trim(), src.ok, arch, weight, lora ? keywords : "", family, category, onClose);
      }}>Add</Btn>
    </>}>
      <div className="segmented">
        <button className={lora ? "on" : ""} onClick={() => setLora(true)}>LoRA</button>
        <button className={!lora ? "on" : ""} onClick={() => { setLora(false); if (family === "wan5b" || family === "wan14b") setFamily("sdxl"); }}>Model</button>
      </div>
      <Picker label="From" value={site} options={MANUAL_SITES.map((s) => s[0])} text={(k) => MANUAL_SITES.find((s) => s[0] === k)![1]} onPick={setSite} />
      <Field label={`Link on ${siteLabel}`} value={link} onChange={setLink} error={!!link.trim() && "err" in src}
        placeholder={site === "hf" ? (lora ? "huggingface.co/owner/repo/blob/main/file.safetensors" : "owner/repo or a .safetensors link") : site === "link" ? "https://…/file.safetensors" : "…/models/123?modelVersionId=456"}
        hint={link.trim() ? ("ok" in src ? "→ " + src.ok : src.err) : undefined} />
      <Field label="Name" value={name} onChange={setName} placeholder="e.g. latex-catsuit-pony" />
      <Picker label="Group" value={category} options={CATEGORIES} text={(c) => (c === "any" ? "Every mode" : modeLabel(c))} onPick={setCategory} />
      <Picker label="Made for" value={family} options={families} text={(f) => familyLabel(f) + (f === "wan5b" ? " (Wan 2.2 5B)" : f === "wan14b" ? " (Wan 2.2 14B)" : "")} onPick={setFamily} />
      {lora && <>
        <KeywordsField value={keywords} onChange={setKeywords} />
        <span className="body">Default weight: {weight.toFixed(2)}</span>
        <Slider value={weight} min={-1} max={2} step={0.05} onChange={(v) => setWeight(Math.round(v * 20) / 20)} />
      </>}
    </Dialog>
  );
}

function TokenDialog({ which, onClose }: { which: string; onClose: () => void }) {
  const tokens = useApp((x) => x.tokens);
  const [value, setValue] = useState("");
  const label = which === "civitai" ? "Civitai API key" : which === "civitai_red" ? "civitai.red API key" : "Hugging Face token";
  return (
    <Dialog title={label} onClose={onClose} actions={<>
      {tokens[`${which}_token`] && <Btn kind="text" onClick={() => { A.setToken(which, ""); onClose(); }}>Remove</Btn>}
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn disabled={!value.trim()} onClick={() => { A.setToken(which, value); onClose(); }}>Save</Btn>
    </>}>
      <p className="small">{which === "civitai" ? "civitai.com → your avatar → Settings → API Keys → Add API key."
        : which === "civitai_red" ? "civitai.red → your avatar → Settings → API Keys → Add API key." : "huggingface.co → Settings → Access Tokens (read access)."}</p>
      <Field label={label} value={value} onChange={setValue} type="password" />
      <p className="small muted">It is stored only on your server and never shown again.</p>
    </Dialog>
  );
}

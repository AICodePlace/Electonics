import { useState } from "react";
import { ArrowLeft, ChevronDown, ExternalLink, Search } from "lucide-react";
import { useApp, A } from "../store";
import { SearchItem, familyLabel, modeLabel } from "../api";
import { Btn, Card, Chip, Chips, Field, HelpButton, IconBtn, Spinner } from "./common";
import { CategoryChips, KeywordsField, Wrap, defaultCategory } from "./CatalogScreen";

const SOURCES: [string, string][] = [["civitai_red", "civitai.red"], ["civitai", "Civitai"], ["hf", "Hugging Face"]];
const count = (n: number) => (n >= 1e6 ? `${(n / 1e6).toFixed(1)}M` : n >= 1e3 ? `${Math.round(n / 1e3)}k` : String(n));

/** The catalog name for a version: the model's name plus its family (-xl, -pony, -il...), as in the catalog. */
function nameFor(item: SearchItem, family: string | null) {
  const suffix = ({ sdxl: "xl", pony: "pony", illustrious: "il", sd15: "sd15", wan5b: "wan", wan14b: "wan14" } as Record<string, string>)[family ?? ""] ?? "";
  const base = item.suggestedName.slice(0, 40).replace(/-+$/, "");
  return !suffix || base.endsWith("-" + suffix) ? base : `${base}-${suffix}`;
}

/** Find LoRAs and checkpoints on civitai.red, Civitai or Hugging Face and add them to a group's catalog. */
export function SearchScreen({ embedded = false }: { embedded?: boolean } = {}) {
  const st = useApp();
  const [group, setGroup] = useState(defaultCategory(st.mode));
  return (
    <>
      {!embedded && <div className="subpage-bar"><IconBtn icon={ArrowLeft} label="Back" onClick={() => A.setPage(null)} /><h1 className="grow">Find models & LoRAs</h1><HelpButton topic="SEARCH" /></div>}
      <Wrap embedded={embedded}>
        <Card>
          <Field label="Search" value={st.searchQuery} onChange={(v) => A.setSearch({ searchQuery: v })} placeholder="e.g. shibari, latex, zombie, realistic" onEnter={() => A.search()} />
          <Chips>{SOURCES.map(([id, l]) => <Chip key={id} on={st.searchSource === id} onClick={() => A.setSearch({ searchSource: id })}>{l}</Chip>)}</Chips>
          <Chips>
            <Chip on={st.searchKind === "loras"} onClick={() => A.setSearch({ searchKind: "loras" })}>LoRAs</Chip>
            <Chip on={st.searchKind === "models"} onClick={() => A.setSearch({ searchKind: "models" })}>Checkpoints</Chip>
            <Chip on={st.searchKind.startsWith("video")} onClick={() => A.setSearch({ searchKind: "video" })}>Video LoRAs</Chip>
          </Chips>
          {st.searchKind.startsWith("video") && <Chips>
            {([["video", "All video"], ["video5b", "Small (5B)"], ["video14b", "Big (14B)"]] as const).map(([id, l]) =>
              <Chip key={id} on={st.searchKind === id} onClick={() => A.setSearch({ searchKind: id })}>{l}</Chip>)}
          </Chips>}
          <CategoryChips selected={group} onSelect={setGroup} />
          <Btn full icon={st.searching ? undefined : Search} disabled={st.searching} onClick={() => A.search()}>{st.searching ? <Spinner /> : "Search"}</Btn>
          <p className="small muted">Only what your server can run is listed (SDXL, Pony, Illustrious, SD 1.5, Wan 2.2 5B and 14B video LoRAs). Real people, characters, minors and non-consent themes are left out.</p>
        </Card>
        {st.searchError && <p className="body err">{st.searchError}</p>}
        {!st.searching && !st.searchResults.length && !st.searchError && <p className="small muted">Search to see results.</p>}
        {st.searchResults.map((it) => <ResultCard key={`${it.source}/${it.kind}/${it.id}`} item={it} group={group} />)}
        {st.searchNext && <Btn kind="outlined" icon={ChevronDown} full disabled={st.searching} onClick={() => A.search(true)}>{st.searching ? "Loading…" : "Load more"}</Btn>}
        <div style={{ height: 24 }} />
      </Wrap>
    </>
  );
}

function ResultCard({ item, group }: { item: SearchItem; group: string }) {
  const [vi, setVi] = useState(0);
  const v = item.versions[vi];
  const [name, setName] = useState(v ? nameFor(item, v.family) : "");
  const [keywords, setKeywords] = useState(v ? v.triggerWords.join(", ") : "");
  const added = useApp((x) => (v ? x.addedFromSearch.has(`${item.kind}/${item.id}/${v.id}`) : false));
  const s = useApp((x) => x.state);
  const busy = useApp((x) => x.actionBusy);
  if (!v) return null;
  const pick = (i: number) => { setVi(i); setName(nameFor(item, item.versions[i].family)); setKeywords(item.versions[i].triggerWords.join(", ")); };
  const exists = !!s && (item.kind === "loras" ? s.loras.some((l) => l.name === name) : name in s.models);
  const thumb = v.thumb ?? item.thumb;
  return (
    <Card>
      <div className="row nowrap top">
        {thumb && <img src={thumb} alt="" className="thumb thumb-96" referrerPolicy="no-referrer" loading="lazy" />}
        <div className="grow col">
          <span className="title-s clamp2">{item.name}</span>
          <span className="small muted">{[item.creator && `by ${item.creator}`, `${count(item.downloads)} downloads`, item.likes > 0 && `♥ ${count(item.likes)}`].filter(Boolean).join(" · ")}</span>
          {item.tags.length > 0 && <span className="small muted ellipsis">{item.tags.slice(0, 5).join(", ")}</span>}
        </div>
        <IconBtn icon={ExternalLink} label="Open the page" onClick={() => window.open(item.page, "_blank", "noopener,noreferrer")} />
      </div>
      {item.versions.length > 1 && <div className="chips wrap">{item.versions.slice(0, 8).map((x, i) => <Chip key={x.id} on={i === vi} onClick={() => pick(i)}>{`${familyLabel(x.family)} · ${x.name}`.slice(0, 32)}</Chip>)}</div>}
      <p className="small">{[familyLabel(v.family), item.source !== "hf" ? v.baseModel : null, v.sizeMb ? (v.sizeMb >= 1024 ? `${(v.sizeMb / 1024).toFixed(1)} GB` : `${v.sizeMb} MB`) : null].filter(Boolean).join(" · ")}</p>
      {item.kind === "loras" && <KeywordsField value={keywords} onChange={setKeywords} />}
      <div className="row nowrap">
        <div className="grow"><Field label="Name" value={name} onChange={setName} /></div>
        <Btn disabled={added || exists || !name.trim() || busy} onClick={() => A.addFromSearch(item, v, name.trim(), group, item.kind === "loras" ? keywords : null)}>
          {added ? "Added ✓" : exists ? "In catalog" : `Add to ${group === "any" ? "all" : modeLabel(group)}`}
        </Btn>
      </div>
    </Card>
  );
}

import { useState } from "react";
import { ChevronDown, ChevronUp, Dices, Layers, Sparkles } from "lucide-react";
import { useApp, A, createModel } from "../store";
import { SIZE_PRESETS, archOf, familyLabel, familyOf, imageModelsIn, isReady, jobFinished, lorasFor, modeLabel, presetSize, searchLoras } from "../api";
import { TemplatesButton } from "./Extras";
import { Btn, Card, GpuNeeded, Chip, Chips, Field, IconBtn, LoraKeywords, LoraName, LoraSearch, MediaSwitch, Picker, Progress, Slider, Thumb, appendKeyword } from "./common";

export function CreateScreen() {
  const s = useApp((x) => x.state);
  const d = useApp((x) => x.draft);
  const mode = useApp((x) => x.mode);
  const job = useApp((x) => x.job);
  const results = useApp((x) => x.results);
  const [more, setMore] = useState(false);
  const models = s ? imageModelsIn(s, mode) : [];
  const model = s ? createModel(s, d, mode) : null;
  const arch = s ? archOf(s, model) : "sdxl";
  const defaults = s?.defaults;
  const generating = job != null && !jobFinished(job);
  const up = A.updateDraft;
  const loras = s ? lorasFor(s, model, mode) : [];
  const n = loras.filter((l) => l.name in d.loras).length;
  const [q, setQ] = useState("");
  const shown = searchLoras(loras, q, (k) => k in d.loras);
  const [w, h] = presetSize(d.size, arch);

  return (
    <div className="page">
      <MediaSwitch kind="CREATE" />
      <GpuNeeded what="this" />
      <Card title="Prompt" action={<TemplatesButton kind="image" current={{ prompt: d.prompt, negative: d.negative ?? undefined, model: d.model ?? undefined, loras: d.loras, size: d.size }}
          onUse={(p, t) => up({ ...d, prompt: p, negative: t.negative ?? d.negative, model: t.model ?? d.model, loras: t.loras ?? d.loras, size: t.size ?? d.size })} />}>
        <Field label="" rows={4} value={d.prompt} onChange={(v) => up({ ...d, prompt: v })} placeholder="Describe the picture: photo of an old fisherman mending a net, golden hour, 85mm, film grain" />
        {s && models.length > 0 && (
          <Picker label="Model" value={model ?? ""} options={models} text={(m) => `${m}  (${familyLabel(familyOf(s, m) ?? s.models[m])})`} onPick={(m) => { const fit = new Set(lorasFor(s, m, mode).map((l) => l.name)); up({ ...d, model: m, loras: Object.fromEntries(Object.entries(d.loras).filter(([n]) => fit.has(n))) }); }} />
        )}
        <div className="col"><span className="field-label">Shape</span>
          <Chips>{SIZE_PRESETS.map((p) => { const [pw, ph] = presetSize(p.id, arch); return <Chip key={p.id} on={d.size === p.id} onClick={() => up({ ...d, size: p.id })}>{p.label} <span className="muted">{pw}×{ph}</span></Chip>; })}</Chips></div>
        <div className="col"><span className="field-label">Images</span>
          <div className="segmented">{[1, 2, 3, 4].map((k) => <button key={k} className={d.count === k ? "on" : ""} onClick={() => up({ ...d, count: k })}>{k}</button>)}</div></div>
      </Card>

      {loras.length > 0 && s && (
        <Card title={`${modeLabel(mode)} LoRAs for ${familyLabel(familyOf(s, model) ?? arch)}${n ? ` · ${n} on` : ""}`} icon={Layers}>
          <LoraSearch value={q} onChange={setQ} shown={shown.length} total={loras.length} />
          {shown.map((l) => {
            const on = l.name in d.loras;
            const wt = d.loras[l.name] ?? l.defaultWeight;
            return (
              <div key={l.name} className="col">
                <label className="row nowrap" style={{ cursor: "pointer" }}>
                  <input type="checkbox" className="checkbox" checked={on} onChange={(e) => {
                    const nl = { ...d.loras };
                    if (e.target.checked) nl[l.name] = l.defaultWeight; else delete nl[l.name];
                    up({ ...d, loras: nl });
                  }} />
                  <LoraName name={l.name} words={l.triggerWords} on={on} />
                  {on && <span className="label">{wt.toFixed(2)}</span>}
                </label>
                {on && l.triggerWords.length > 0 && <LoraKeywords words={l.triggerWords} prompt={d.prompt} onAdd={(kw) => up({ ...d, prompt: appendKeyword(d.prompt, kw) })} />}
                {on && <div className="indent"><Slider value={wt} min={-1} max={2} step={0.05} onChange={(v) => up({ ...d, loras: { ...d.loras, [l.name]: Math.round(v * 20) / 20 } })} /></div>}
              </div>
            );
          })}
        </Card>
      )}

      <div><Btn kind="text" onClick={() => setMore(!more)}>{more ? "Fewer options" : "More options"}{more ? <ChevronUp size={18} /> : <ChevronDown size={18} />}</Btn></div>
      {more && (
        <Card>
          <Field label="Negative prompt (what to avoid)" rows={2} value={d.negative ?? defaults?.negativePrompt ?? ""} onChange={(v) => up({ ...d, negative: v })} />
          <span className="body">Steps: {d.steps ?? defaults?.steps ?? 30}</span>
          <Slider value={d.steps ?? defaults?.steps ?? 30} min={10} max={60} step={1} onChange={(v) => up({ ...d, steps: Math.round(v) })} />
          <span className="body">Prompt strength (CFG): {(d.cfg ?? defaults?.cfg ?? 5.5).toFixed(1)}</span>
          <Slider value={d.cfg ?? defaults?.cfg ?? 5.5} min={1} max={12} step={0.5} onChange={(v) => up({ ...d, cfg: Math.round(v * 2) / 2 })} />
          {s && s.schedulers.length > 0 && (
            <Picker label="Sampler" value={d.scheduler ?? defaults?.scheduler ?? s.schedulers[0]} options={s.schedulers} onPick={(v) => up({ ...d, scheduler: v })} />
          )}
          <div className="row nowrap">
            <Field label="Seed (empty = random)" value={d.seed < 0 ? "" : String(d.seed)} onChange={(t) => { const v = t.replace(/\D/g, "").slice(0, 10); up({ ...d, seed: v ? +v : -1 }); }} />
            <IconBtn icon={Dices} label="Random seed" onClick={() => up({ ...d, seed: -1 })} />
          </div>
          <div><Btn kind="text" onClick={() => up({ ...d, negative: null, steps: null, cfg: null, scheduler: null, seed: -1 })}>Reset to defaults</Btn></div>
        </Card>
      )}

      <Btn big full icon={Sparkles} disabled={!isReady(s) || !d.prompt.trim() || generating} onClick={() => A.generate()}>{generating ? "Generating…" : "Generate"}</Btn>
      {job && (!jobFinished(job) ? <>
        <p className="body">{cap(job.progress || job.status)}</p><Progress />
      </> : job.status === "error" ? <p className="err">{job.error ?? "Failed"}</p>
        : job.seed != null ? <p className="small muted">Seed {job.seed} · {job.model}</p> : null)}
      {results.length > 0 && (
        <div className={"results" + (results.length === 1 ? " one" : "")}>
          {results.map((r, i) => <div key={r} style={{ aspectRatio: `${w} / ${h}` }}><Thumb name={r} className="" onClick={() => A.openViewer(results, i)} /></div>)}
        </div>
      )}
      <div style={{ height: 24 }} />
    </div>
  );
}

export const cap = (t: string) => (t ? t[0].toUpperCase() + t.slice(1) : t);

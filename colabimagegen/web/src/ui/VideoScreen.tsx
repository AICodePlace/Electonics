import { useState } from "react";
import { ChevronDown, ChevronUp, Dices, Film, Images, Layers, Maximize2, X } from "lucide-react";
import { useApp, A } from "../store";
import { VIDEO_SHAPES, isReady, jobFinished, lorasFor, searchLoras, videoModelsIn, videoShape, familyOf } from "../api";
import { TemplatesButton } from "./Extras";
import { Btn, Card, GpuNeeded, Chip, Chips, Field, IconBtn, LoraKeywords, LoraName, LoraSearch, MediaSwitch, Progress, Slider, Thumb, VideoPlayer, appendKeyword, ModelPicker } from "./common";
import { cap } from "./CreateScreen";

const LENGTHS = [2, 3, 4, 5];
export const VIDEO_DEFAULT_STEPS = 30;
export const VIDEO_DEFAULT_CFG = 5;

export function VideoScreen() {
  const s = useApp((x) => x.state);
  const d = useApp((x) => x.videoDraft);
  const mode = useApp((x) => x.mode);
  const job = useApp((x) => x.videoJob);
  const result = useApp((x) => x.videoResult);
  const [more, setMore] = useState(false);
  const models = s ? videoModelsIn(s, mode) : [];
  const model = d.model && models.includes(d.model) ? d.model : models[0] ?? null;
  const making = job != null && !jobFinished(job);
  const up = A.updateVideoDraft;
  const loras = s ? lorasFor(s, model, mode) : [];
  const shape = videoShape(d.shape);
  const n = loras.filter((l) => l.name in d.loras).length;
  const [q, setQ] = useState("");
  const shown = searchLoras(loras, q, (k) => k in d.loras);
  const p = job ? job.progress || job.status : "";
  const step = /video step (\d+)\/(\d+)/.exec(p);

  return (
    <div className="page">
      <MediaSwitch kind="VIDEO" />
      <GpuNeeded what="this" />
      {s && !models.length && <Card><p className="body">There is no video model on the server yet.</p></Card>}
      <Card title={d.startImage ? "Motion" : "Prompt"} action={<TemplatesButton kind="video" current={{ prompt: d.prompt, negative: d.negative ?? undefined, model: d.model ?? undefined, loras: d.loras, shape: d.shape }}
          onUse={(p, t) => up({ ...d, prompt: p, negative: t.negative ?? d.negative, model: t.model ?? d.model, loras: t.loras ?? d.loras, shape: t.shape ?? d.shape })} />}>
        {d.startImage == null
          ? <Btn kind="outlined" icon={Images} full onClick={() => A.setTab("GALLERY")}>Animate a picture from the Gallery</Btn>
          : <div className="row nowrap">
              <div className="thumb-96"><Thumb name={d.startImage} /></div>
              <p className="body grow">Starts from this picture. Describe how it moves.</p>
              <IconBtn icon={X} label="Remove start image" onClick={() => up({ ...d, startImage: null })} />
            </div>}
        <Field label="" rows={3} value={d.prompt} onChange={(v) => up({ ...d, prompt: v })}
          placeholder={d.startImage ? "she turns to the camera and smiles, hair moving in the wind" : "Describe the clip: a woman walks along a beach at sunset, waves rolling in"} />
        {models.length > 1 && <ModelPicker label="Video model" value={model ?? ""} options={models} family={(m) => (s ? familyOf(s, m) ?? s.models[m] : null)} onPick={(m) => { const fit = new Set(s ? lorasFor(s, m, mode).map((l) => l.name) : []); up({ ...d, model: m, loras: Object.fromEntries(Object.entries(d.loras).filter(([n]) => fit.has(n))) }); }} />}
        <div className="col"><span className="field-label">Shape</span>
          <Chips>{VIDEO_SHAPES.map((v) => <Chip key={v.id} on={d.shape === v.id} onClick={() => up({ ...d, shape: v.id })}>{v.label} <span className="muted">{v.width}×{v.height}</span></Chip>)}</Chips></div>
        <div className="col"><span className="field-label">Length</span>
          <div className="segmented">{LENGTHS.map((sec) => <button key={sec} className={d.seconds === sec ? "on" : ""} onClick={() => up({ ...d, seconds: sec })}>{sec} s</button>)}</div></div>
      </Card>

      {loras.length > 0 && (
        <Card title={"Video LoRAs" + (n ? ` · ${n} on` : "")} icon={Layers}>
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
                {on && <div className="indent"><Slider value={wt} min={0} max={1.5} step={0.05} onChange={(v) => up({ ...d, loras: { ...d.loras, [l.name]: Math.round(v * 20) / 20 } })} /></div>}
              </div>
            );
          })}
        </Card>
      )}

      <div><Btn kind="text" onClick={() => setMore(!more)}>{more ? "Fewer options" : "More options"}{more ? <ChevronUp size={18} /> : <ChevronDown size={18} />}</Btn></div>
      {more && (
        <Card>
          <Field label="Negative prompt (empty = server default)" rows={2} value={d.negative ?? ""} onChange={(v) => up({ ...d, negative: v.trim() ? v : null })} />
          <span className="body">Steps: {d.steps ?? VIDEO_DEFAULT_STEPS}</span>
          <Slider value={d.steps ?? VIDEO_DEFAULT_STEPS} min={10} max={50} step={1} onChange={(v) => up({ ...d, steps: Math.round(v) })} />
          <span className="body">Prompt strength (CFG): {(d.cfg ?? VIDEO_DEFAULT_CFG).toFixed(1)}</span>
          <Slider value={d.cfg ?? VIDEO_DEFAULT_CFG} min={1} max={10} step={0.5} onChange={(v) => up({ ...d, cfg: Math.round(v * 2) / 2 })} />
          <div className="row nowrap">
            <Field label="Seed (empty = random)" value={d.seed < 0 ? "" : String(d.seed)} onChange={(t) => { const v = t.replace(/\D/g, "").slice(0, 10); up({ ...d, seed: v ? +v : -1 }); }} />
            <IconBtn icon={Dices} label="Random seed" onClick={() => up({ ...d, seed: -1 })} />
          </div>
          <div><Btn kind="text" onClick={() => up({ ...d, negative: null, steps: null, cfg: null, seed: -1 })}>Reset to defaults</Btn></div>
        </Card>
      )}

      <Btn big full icon={Film} disabled={!isReady(s) || !d.prompt.trim() || making || !models.length} onClick={() => A.generateVideo()}>{making ? "Making the video…" : "Make video"}</Btn>
      {job && (!jobFinished(job) ? <>
        <p className="body">{cap(p) + (p.startsWith("loading") ? " (the first time takes a few minutes)" : "")}</p>
        <Progress value={step ? +step[1] / Math.max(1, +step[2]) : undefined} />
      </> : job.status === "error" ? <p className="err">{job.error ?? "Failed"}</p> : null)}
      {result && <>
        <VideoPlayer name={result} className="" />
        <style>{`.page .video-box{aspect-ratio:${shape.width}/${shape.height};max-height:80vh}`}</style>
        <Btn kind="outlined" icon={Maximize2} full onClick={() => A.openViewer([result], 0)}>Open (save, share, info)</Btn>
      </>}
      <div style={{ height: 24 }} />
    </div>
  );
}

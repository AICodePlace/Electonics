import { useState } from "react";
import { ChevronDown, ChevronUp, Dices, Film, Image as ImageIcon, Images, Layers, Maximize2, X, Zap } from "lucide-react";
import { useApp, A } from "../store";
import { VIDEO_SHAPES, isReady, jobFinished, lorasFor, videoModelsIn, videoShape } from "../api";
import { TemplatesButton } from "./Extras";
import { Btn, Card, Chip, Chips, Field, IconBtn, LoraKeywords, LoraName, MediaSwitch, Picker, Progress, Slider, Thumb, VideoPlayer, appendKeyword } from "./common";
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
  const n = Object.keys(d.loras).length;
  const p = job ? job.progress || job.status : "";
  const step = /video step (\d+)\/(\d+)/.exec(p);

  return (
    <div className="page">
      <MediaSwitch kind="VIDEO" />
      {!isReady(s) && (
        <Card>
          <p className="body">{s?.state === "starting" ? "The GPU is still starting. You can write your prompt meanwhile." : "The GPU is not running."}</p>
          {s?.state !== "starting" && <Btn kind="outlined" icon={Zap} full onClick={() => A.setTab("SESSION")}>Go to GPU and start it</Btn>}
        </Card>
      )}
      {s && !models.length && <Card><p className="body">There is no video model on the server yet.</p></Card>}
      <Card title="Start image" icon={ImageIcon}>
        {d.startImage == null ? <>
          <p className="body muted">None: the video is made from the prompt alone. To animate a picture, open it in the Gallery and click Animate.</p>
          <Btn kind="outlined" icon={Images} full onClick={() => A.setTab("GALLERY")}>Pick from the Gallery</Btn>
        </> : (
          <div className="row nowrap">
            <div className="thumb-96"><Thumb name={d.startImage} /></div>
            <p className="body grow">This image starts the video. Describe how it should move.</p>
            <IconBtn icon={X} label="Remove start image" onClick={() => up({ ...d, startImage: null })} />
          </div>
        )}
      </Card>
      <div className="row nowrap field-tools"><span className="grow" />
        <TemplatesButton kind="video" current={{ prompt: d.prompt, negative: d.negative ?? undefined, model: d.model ?? undefined, loras: d.loras, shape: d.shape }}
          onUse={(p, t) => up({ ...d, prompt: p, negative: t.negative ?? d.negative, model: t.model ?? d.model, loras: t.loras ?? d.loras, shape: t.shape ?? d.shape })} /></div>
      <Field label={d.startImage ? "Motion" : "Prompt"} rows={3} value={d.prompt} onChange={(v) => up({ ...d, prompt: v })}
        placeholder={d.startImage ? "she turns to the camera and smiles, hair moving in the wind" : "a woman walks along a beach at sunset, waves rolling in, realistic"} />
      {models.length > 1 && <Picker label="Video model" value={model ?? ""} options={models} onPick={(m) => up({ ...d, model: m })} />}
      <span className="label">Shape</span>
      <Chips>{VIDEO_SHAPES.map((v) => <Chip key={v.id} on={d.shape === v.id} onClick={() => up({ ...d, shape: v.id })}>{v.label} {v.width}×{v.height}</Chip>)}</Chips>
      <span className="label">Length</span>
      <Chips>{LENGTHS.map((sec) => <Chip key={sec} on={d.seconds === sec} onClick={() => up({ ...d, seconds: sec })}>{sec} s</Chip>)}</Chips>
      <p className="small muted">Longer and HD videos take much longer to make.</p>

      {loras.length > 0 && (
        <Card title={"Video LoRAs" + (n ? ` · ${n} on` : "")} icon={Layers}>
          {loras.map((l) => {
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

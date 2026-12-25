// The picture tools from the viewer: Upscale, Fix faces & hands, Variations, Outpaint and Pose. Each makes new
// pictures from a gallery picture on the GPU; the original stays.
import { useState } from "react";
import { X } from "lucide-react";
import { useApp, A, call, errorText } from "../store";
import { ImageInfo, Job, EditOp, familyOf, imageModelsIn, jobFinished } from "../api";
import { Btn, Chip, Chips, HelpButton, IconBtn, ModelPicker, Slider, Spinner, Switch, Thumb, useBlob } from "./common";

export const TOOL_TITLES: Record<EditOp, string> = { upscale: "Upscale", fix: "Fix faces & hands", vary: "Variations", outpaint: "Outpaint", pose: "Pose" };
const TOOL_NOTES: Record<EditOp, string> = {
  upscale: "Makes the picture twice as big and sharper (Real-ESRGAN). Nothing in it changes.",
  fix: "Finds the faces and hands and redraws each one at full resolution, with the picture's prompt.",
  vary: "New pictures close to this one. Low strength stays close; high strength changes more.",
  outpaint: "Makes the canvas bigger: the picture stays and the new strips are drawn to match it.",
  pose: "A new picture in the same pose as this one: describe who and where.",
};

export function ToolScreen({ op, name, info, onClose }: { op: EditOp; name: string; info?: ImageInfo; onClose: () => void }) {
  const st = useApp((x) => x.state);
  const mode = useApp((x) => x.mode);
  const cache = useApp((x) => x.infoCache);
  const [source, setSource] = useState(name);
  const srcInfo = source === name ? info : cache[source];
  const { url } = useBlob(source, false);
  const [prompt, setPrompt] = useState(op === "pose" ? "" : info?.prompt ?? "");
  const [strength, setStrength] = useState(op === "fix" ? 0.4 : 0.5);
  const [count, setCount] = useState(op === "vary" || op === "pose" ? 2 : 1);
  const [faces, setFaces] = useState(true);
  const [hands, setHands] = useState(true);
  const [sides, setSides] = useState({ left: 0, right: 0, top: 0, bottom: 0 });
  const [shape, setShape] = useState<string>("");
  const [control, setControl] = useState(0.8);
  const [model, setModel] = useState<string | null>(info?.model ?? null);
  const [keepLoras, setKeepLoras] = useState(op !== "pose");
  const [job, setJob] = useState<Job | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const models = st ? imageModelsIn(st, mode) : [];
  const usesModel = op !== "upscale";

  const run = async () => {
    setErr(null);
    try {
      const body: Record<string, unknown> = { op, image: source, mode };
      if (usesModel) {
        Object.assign(body, { prompt: prompt.trim(), model: model || undefined, count });
        if (!keepLoras || model !== srcInfo?.model) body.loras = [];
      }
      if (op === "fix") Object.assign(body, { strength, parts: [faces && "face", hands && "hand"].filter(Boolean) });
      if (op === "vary") body.strength = strength;
      if (op === "outpaint") Object.assign(body, sides);
      if (op === "pose") Object.assign(body, { control, shape: shape || undefined });
      const id = await call((c) => c.edit(body));
      setJob({ status: "queued", progress: "Sending…", images: [], error: null, seed: null, model: null });
      for (;;) {
        await new Promise((r) => setTimeout(r, 1500));
        const j = await call((c) => c.job(id));
        setJob(j);
        if (jobFinished(j)) { if (j.status === "done") A.refreshGallery(); break; }
      }
    } catch (e) { setErr(errorText(e)); setJob(null); }
  };
  const busy = job != null && !jobFinished(job);
  const ready = !usesModel || (!!model && !!prompt.trim() && (op !== "fix" || faces || hands) &&
    (op !== "outpaint" || Object.values(sides).some((v) => v > 0)));
  const side = (k: keyof typeof sides, label: string) => (
    <div key={k}>
      <label className="small">{label}: {sides[k] ? `+${Math.round(sides[k] * 100)}%` : "no"}</label>
      <Slider value={sides[k]} min={0} max={1} step={0.25} onChange={(v) => setSides({ ...sides, [k]: v })} />
    </div>
  );

  return (
    <div className="viewer inpaint">
      <div className="viewer-top">
        <IconBtn icon={X} label="Close" onClick={onClose} />
        <span className="title-m grow">{TOOL_TITLES[op]}</span>
        <HelpButton topic="TOOLS" />
      </div>
      <div className="inpaint-body">
        <div className="inpaint-stage">
          {url ? <div className="inpaint-pic"><img src={url} alt="" draggable={false} /></div> : <Spinner />}
        </div>
        <div className="inpaint-side">
          <p className="small muted">{TOOL_NOTES[op]}</p>
          {op === "fix" && <div className="row nowrap">
            <Chip on={faces} onClick={() => setFaces(!faces)}>Faces</Chip>
            <Chip on={hands} onClick={() => setHands(!hands)}>Hands</Chip>
          </div>}
          {op === "outpaint" && <>{side("left", "Left")}{side("right", "Right")}{side("top", "Top")}{side("bottom", "Bottom")}</>}
          {op === "pose" && <>
            <label className="small">Shape</label>
            <Chips>{[["", "Same"], ["portrait", "Portrait"], ["landscape", "Landscape"], ["square", "Square"]].map(([v, l]) =>
              <Chip key={v} on={shape === v} onClick={() => setShape(v)}>{l}</Chip>)}</Chips>
            <label className="small">How closely to follow the pose {control.toFixed(2)}</label>
            <Slider value={control} min={0.3} max={1.3} step={0.05} onChange={setControl} />
          </>}
          {usesModel && <>
            <label className="small">{op === "pose" ? "The new picture: who, clothes, place, light" : "Prompt (the picture's own; change it if you like)"}</label>
            <textarea className="input" rows={3} value={prompt} onChange={(e) => setPrompt(e.target.value)} />
          </>}
          {(op === "fix" || op === "vary") && <>
            <label className="small">Strength {strength.toFixed(2)} ({op === "fix" ? "0.3-0.5 touches up, higher redraws more" : "0.3 close, 0.7 loose"})</label>
            <Slider value={strength} min={op === "fix" ? 0.2 : 0.2} max={op === "fix" ? 0.7 : 0.85} step={0.05} onChange={setStrength} />
          </>}
          {usesModel && st && <ModelPicker label="Model" value={model ?? ""} options={models} family={(m) => familyOf(st, m) ?? st.models[m]} onPick={setModel} />}
          {usesModel && srcInfo && srcInfo.loras.length > 0 && <Switch on={keepLoras} onChange={setKeepLoras} label={`Keep the picture's LoRAs (${srcInfo.loras.length})`}
            hint={model !== srcInfo.model ? "Only with the picture's own model" : undefined} />}
          {usesModel && <Chips>{(op === "fix" ? [1, 2] : [1, 2, 3, 4]).map((n) => <Chip key={n} on={count === n} onClick={() => setCount(n)}>{n}</Chip>)}</Chips>}
          <Btn full big disabled={busy || !ready} onClick={run}>{busy ? job?.progress || "Working…" : TOOL_TITLES[op]}</Btn>
          {err && <p className="small err">{err}</p>}
          {job?.status === "error" && <p className="small err">{job.error}</p>}
          {job?.images?.length ? <>
            <p className="small muted">New pictures (saved to the gallery). Tap one to use it here.</p>
            <div className="inpaint-results">{job.images.map((n) => <Thumb key={n} name={n} onClick={() => { setSource(n); setJob(null); }} />)}</div>
          </> : null}
        </div>
      </div>
    </div>
  );
}

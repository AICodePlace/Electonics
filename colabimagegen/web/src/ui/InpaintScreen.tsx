// Inpaint: paint over the part of a picture to redraw, describe it, and the GPU redraws only that part
// (cut out at full resolution, then blended back). Results are new pictures; the original stays.
import { useEffect, useRef, useState } from "react";
import { Brush, Eraser, Paintbrush, RotateCcw, Trash2, X } from "lucide-react";
import { useApp, A, call, errorText } from "../store";
import { ImageInfo, Job, familyOf, imageModelsIn, jobFinished } from "../api";
import { Btn, Chip, Chips, HelpButton, IconBtn, ModelPicker, Slider, Spinner, Switch, Thumb, useBlob } from "./common";

export function InpaintScreen({ name, info, onClose }: { name: string; info?: ImageInfo; onClose: () => void }) {
  const st = useApp((x) => x.state);
  const mode = useApp((x) => x.mode);
  const [source, setSource] = useState(name);
  const { url } = useBlob(source, false);
  const img = useRef<HTMLImageElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const undo = useRef<ImageData[]>([]);
  const drawing = useRef(false);
  const [brush, setBrush] = useState(6);  // % of the picture's width
  const [erase, setErase] = useState(false);
  const [painted, setPainted] = useState(false);
  const [prompt, setPrompt] = useState("");
  const [negative, setNegative] = useState(info?.negativePrompt ?? "");
  const [strength, setStrength] = useState(0.7);
  const [onlyMasked, setOnlyMasked] = useState(true);
  const [padding, setPadding] = useState(64);
  const [count, setCount] = useState(1);
  const [model, setModel] = useState<string | null>(info?.model ?? null);
  const [keepLoras, setKeepLoras] = useState(true);
  const [job, setJob] = useState<Job | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const models = st ? imageModelsIn(st, mode) : [];

  const fit = () => {  // the mask canvas has the picture's own size
    const c = canvas.current, i = img.current;
    if (!c || !i || !i.naturalWidth) return;
    if (c.width !== i.naturalWidth || c.height !== i.naturalHeight) { c.width = i.naturalWidth; c.height = i.naturalHeight; }
  };
  const clear = () => {
    const c = canvas.current; if (!c) return;
    c.getContext("2d")!.clearRect(0, 0, c.width, c.height); undo.current = []; setPainted(false);
  };
  useEffect(() => { clear(); }, [source]);  // eslint-disable-line react-hooks/exhaustive-deps

  const at = (e: React.PointerEvent) => {
    const c = canvas.current!, r = c.getBoundingClientRect();
    return { x: (e.clientX - r.left) * (c.width / r.width), y: (e.clientY - r.top) * (c.height / r.height) };
  };
  const dot = (x: number, y: number) => {
    const c = canvas.current!, g = c.getContext("2d")!;
    g.globalCompositeOperation = erase ? "destination-out" : "source-over";
    g.fillStyle = "rgba(255,40,40,1)";
    g.beginPath(); g.arc(x, y, (brush / 100) * c.width / 2, 0, Math.PI * 2); g.fill();
  };
  const last = useRef<{ x: number; y: number } | null>(null);
  const down = (e: React.PointerEvent) => {
    fit();
    const c = canvas.current!; (e.target as Element).setPointerCapture(e.pointerId);
    undo.current.push(c.getContext("2d")!.getImageData(0, 0, c.width, c.height));
    if (undo.current.length > 20) undo.current.shift();
    drawing.current = true; const p = at(e); last.current = p; dot(p.x, p.y); if (!erase) setPainted(true);
  };
  const move = (e: React.PointerEvent) => {
    if (!drawing.current) return;
    const p = at(e), l = last.current ?? p, c = canvas.current!;
    const step = Math.max(1, (brush / 100) * c.width / 6), n = Math.ceil(Math.hypot(p.x - l.x, p.y - l.y) / step);
    for (let k = 1; k <= n; k++) dot(l.x + (p.x - l.x) * k / n, l.y + (p.y - l.y) * k / n);
    last.current = p;
  };
  const up = () => { drawing.current = false; last.current = null; };
  const back = () => {
    const c = canvas.current, d = undo.current.pop(); if (!c || !d) return;
    c.getContext("2d")!.putImageData(d, 0, 0);
  };

  const maskPng = () => {  // white where painted, black elsewhere
    const c = canvas.current!, out = document.createElement("canvas");
    out.width = c.width; out.height = c.height;
    const g = out.getContext("2d")!, src = c.getContext("2d")!.getImageData(0, 0, c.width, c.height), dst = g.createImageData(c.width, c.height);
    for (let k = 0; k < src.data.length; k += 4) {
      const v = src.data[k + 3] > 20 ? 255 : 0;
      dst.data[k] = dst.data[k + 1] = dst.data[k + 2] = v; dst.data[k + 3] = 255;
    }
    g.putImageData(dst, 0, 0);
    return out.toDataURL("image/png");
  };

  const run = async () => {
    setErr(null);
    try {
      const loras = keepLoras && model === info?.model ? (info?.loras ?? []).map(([n, w]) => ({ name: n, weight: w })) : [];
      const id = await call((c) => c.inpaint({ image: source, mask: maskPng(), prompt: prompt.trim(), negativePrompt: negative, strength,
        onlyMasked, padding, count, model, loras, mode }));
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

  return (
    <div className="viewer inpaint">
      <div className="viewer-top">
        <IconBtn icon={X} label="Close" onClick={onClose} />
        <span className="title-m grow">Inpaint</span>
        <HelpButton topic="INPAINT" />
      </div>
      <div className="inpaint-body">
        <div className="inpaint-stage">
          {url ? <div className="inpaint-pic">
            <img ref={img} src={url} alt="" draggable={false} onLoad={fit} />
            <canvas ref={canvas} onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up} />
          </div> : <Spinner />}
        </div>
        <div className="inpaint-side">
          <p className="small muted">Paint over the part to redraw, a little past its edges.</p>
          <div className="row nowrap">
            <Chip on={!erase} onClick={() => setErase(false)}><Paintbrush size={16} /> Brush</Chip>
            <Chip on={erase} onClick={() => setErase(true)}><Eraser size={16} /> Eraser</Chip>
            <IconBtn icon={RotateCcw} label="Undo" onClick={back} />
            <IconBtn icon={Trash2} label="Clear" onClick={clear} />
          </div>
          <label className="small"><Brush size={14} /> Brush size {brush}%</label>
          <Slider value={brush} min={1} max={25} step={1} onChange={setBrush} />
          <label className="small">What the painted part should show</label>
          <textarea className="input" rows={3} value={prompt} onChange={(e) => setPrompt(e.target.value)} />
          <label className="small">Negative prompt</label>
          <input className="input" value={negative} onChange={(e) => setNegative(e.target.value)} />
          <label className="small">Strength {strength.toFixed(2)} (how much changes: 0.65-0.8 redraws, 0.3-0.5 touches up)</label>
          <Slider value={strength} min={0.3} max={0.95} step={0.05} onChange={setStrength} />
          <Switch on={onlyMasked} onChange={setOnlyMasked} label="Only the masked area" hint="Drawn at full resolution (1024 px), then blended back" />
          {onlyMasked && <><label className="small">Padding round the mask {padding} px</label>
            <Slider value={padding} min={0} max={256} step={8} onChange={setPadding} /></>}
          {st && <ModelPicker label="Model" value={model ?? ""} options={models} family={(m) => familyOf(st, m) ?? st.models[m]} onPick={setModel} />}
          {info && info.loras.length > 0 && <Switch on={keepLoras} onChange={setKeepLoras} label={`Keep the picture's LoRAs (${info.loras.length})`}
            hint={model !== info.model ? "Only with the picture's own model" : undefined} />}
          <Chips>{[1, 2, 3, 4].map((n) => <Chip key={n} on={count === n} onClick={() => setCount(n)}>{n}</Chip>)}</Chips>
          <Btn full big disabled={busy || !painted || !prompt.trim() || !model} onClick={run}>{busy ? job?.progress || "Working…" : "Inpaint"}</Btn>
          {err && <p className="small err">{err}</p>}
          {job?.status === "error" && <p className="small err">{job.error}</p>}
          {job?.images?.length ? <>
            <p className="small muted">New pictures (saved to the gallery). Tap one to inpaint it again.</p>
            <div className="inpaint-results">{job.images.map((n) => <Thumb key={n} name={n} onClick={() => { setSource(n); setJob(null); }} />)}</div>
          </> : null}
        </div>
      </div>
    </div>
  );
}

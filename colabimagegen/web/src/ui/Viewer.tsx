import { useEffect, useRef, useState } from "react";
import { BookOpen, ChevronLeft, ChevronRight, Download, Expand, FileText, Film, Heart, Info, Maximize2, Paintbrush, PersonStanding, ScanFace, Shuffle, RotateCcw, Share2, Star, Trash2, X } from "lucide-react";
import { InpaintScreen } from "./InpaintScreen";
import { ToolScreen } from "./ToolScreen";
import { SaveTemplateDialog } from "./Extras";
import { useApp, A } from "../store";
import { EditOp, infoSeconds, isVideoName, videoModels } from "../api";
import { Btn, Dialog, IconBtn, SmallAction, Spinner, VideoPlayer, useBlob } from "./common";

/** Full-screen viewer: arrows or swipe between images, wheel or pinch or double-click to zoom. */
export function Viewer({ names, start }: { names: string[]; start: number }) {
  const [i, setI] = useState(Math.max(0, Math.min(start, names.length - 1)));
  const [showInfo, setShowInfo] = useState(false);
  const [saveTpl, setSaveTpl] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [inpaint, setInpaint] = useState(false);
  const [tool, setTool] = useState<EditOp | null>(null);
  const hasVideo = useApp((x) => (x.state ? videoModels(x.state).length > 0 : false));
  const cache = useApp((x) => x.infoCache);
  useEffect(() => { setI((k) => Math.min(k, names.length - 1)); }, [names.length]);
  const current = names[i];
  const info = current ? cache[current] : undefined;
  const go = (d: number) => setI((k) => Math.max(0, Math.min(names.length - 1, k + d)));

  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      if (showInfo || confirmDelete || inpaint || tool) return;
      if (e.key === "Escape") A.closeViewer();
      else if (e.key === "ArrowLeft") go(-1);
      else if (e.key === "ArrowRight") go(1);
    };
    window.addEventListener("keydown", k);
    return () => window.removeEventListener("keydown", k);
  }); // eslint-disable-line react-hooks/exhaustive-deps

  if (!current) return null;
  return (
    <div className="viewer">
      <div className="viewer-top">
        <IconBtn icon={X} label="Close" onClick={() => A.closeViewer()} />
        <span className="grow">{i + 1} / {names.length}</span>
        {info && <Stars value={info.rating} onRate={(r) => A.rate(current, r === info.rating ? 0 : r)} />}
        <button type="button" className={"icon-btn" + (info?.fav ? " fav-on" : "")} title="Favourite" aria-label="Favourite" onClick={() => A.toggleFav(current)}>
          <Heart size={20} fill={info?.fav ? "currentColor" : "none"} /></button>
        <IconBtn icon={Download} label="Save" onClick={() => A.saveToDevice(current)} />
        <IconBtn icon={Share2} label="Share" onClick={() => A.share(current)} />
      </div>
      <div className="viewer-stage">
        {isVideoName(current) ? <VideoPlayer key={current} name={current} /> : <ZoomImage key={current} name={current} onSwipe={go} />}
        {i > 0 && <IconBtn icon={ChevronLeft} label="Previous" className="viewer-nav prev" onClick={() => go(-1)} />}
        {i < names.length - 1 && <IconBtn icon={ChevronRight} label="Next" className="viewer-nav next" onClick={() => go(1)} />}
      </div>
      <div className="viewer-bar">
        {!isVideoName(current) && hasVideo && <SmallAction icon={Film} label="Animate" onClick={() => A.animate(current)} />}
        {!isVideoName(current) && <SmallAction icon={Paintbrush} label="Inpaint" onClick={() => setInpaint(true)} />}
        {!isVideoName(current) && <SmallAction icon={Maximize2} label="Upscale" onClick={() => setTool("upscale")} />}
        {!isVideoName(current) && <SmallAction icon={ScanFace} label="Fix" onClick={() => setTool("fix")} />}
        {!isVideoName(current) && <SmallAction icon={Shuffle} label="Vary" onClick={() => setTool("vary")} />}
        {!isVideoName(current) && <SmallAction icon={Expand} label="Outpaint" onClick={() => setTool("outpaint")} />}
        {!isVideoName(current) && <SmallAction icon={PersonStanding} label="Pose" onClick={() => setTool("pose")} />}
        {info && <SmallAction icon={RotateCcw} label="Reuse" onClick={() => A.reuse(info, false)} />}
        {info && <SmallAction icon={FileText} label="Template" onClick={() => setSaveTpl(true)} />}
        {info && !isVideoName(current) && info.prompt && <SmallAction icon={BookOpen} label="Story" onClick={() => A.storyFromPicture(info.prompt)} />}
        {info && <SmallAction icon={Info} label="Info" onClick={() => setShowInfo(true)} />}
        <SmallAction icon={Trash2} label="Delete" onClick={() => setConfirmDelete(true)} />
      </div>
      {saveTpl && info && <SaveTemplateDialog onClose={() => setSaveTpl(false)} t={{ prompt: info.prompt, kind: isVideoName(current) ? "video" : "image",
        negative: info.negativePrompt ?? undefined, model: info.model ?? undefined, loras: Object.fromEntries(info.loras) }} />}
      {showInfo && (
        <Dialog title="Settings used" onClose={() => setShowInfo(false)} actions={<>
          <Btn kind="text" onClick={() => setShowInfo(false)}>Close</Btn>
          {info && <Btn kind="text" onClick={() => { setShowInfo(false); A.reuse(info, true); }}>Reuse with same seed</Btn>}
        </>}>
          {!info ? <p className="body">No details saved for this image.</p> : <div style={{ userSelect: "text" }} className="col">
            <p className="body">{info.prompt}</p>
            {[info.negativePrompt && `Negative: ${info.negativePrompt}`, info.model && `Model: ${info.model}`,
              info.loras.length ? "LoRAs: " + info.loras.map(([n, w]) => `${n} ${w}`).join(", ") : null,
              info.seed != null && `Seed: ${info.seed}`, info.width != null && `Size: ${info.width}×${info.height}`,
              info.steps != null && `Steps: ${info.steps} · CFG ${info.cfg} · ${info.scheduler ?? ""}`,
              infoSeconds(info) != null && `Length: ${infoSeconds(info)!.toFixed(1)} s (${info.frames} frames, ${info.fps} fps)`,
              info.startImage && `Start image: ${info.startImage}`].filter(Boolean).map((t, k) => <p key={k} className="small">{t}</p>)}
          </div>}
        </Dialog>
      )}
      {inpaint && <InpaintScreen name={current} info={info} onClose={() => setInpaint(false)} />}
      {tool && <ToolScreen key={tool + current} op={tool} name={current} info={info} onClose={() => setTool(null)} />}
      {confirmDelete && (
        <Dialog title={isVideoName(current) ? "Delete this video?" : "Delete this image?"} onClose={() => setConfirmDelete(false)} actions={<>
          <Btn kind="text" onClick={() => setConfirmDelete(false)}>Cancel</Btn>
          <Btn kind="danger" onClick={() => { setConfirmDelete(false); A.deleteImage(current); }}>Delete</Btn>
        </>}><p className="body">It is removed from your server. Copies you saved stay.</p></Dialog>
      )}
    </div>
  );
}

function ZoomImage({ name, onSwipe }: { name: string; onSwipe: (d: number) => void }) {
  const full = useBlob(name, false);
  const thumb = useBlob(name, true);
  const [scale, setScale] = useState(1);
  const [off, setOff] = useState({ x: 0, y: 0 });
  const pointers = useRef(new Map<number, { x: number; y: number }>());
  const last = useRef<{ dist: number; x: number; y: number; startX: number } | null>(null);
  const reset = () => { setScale(1); setOff({ x: 0, y: 0 }); };
  const src = full.url ?? thumb.url;

  const onDown = (e: React.PointerEvent) => {
    (e.target as Element).setPointerCapture?.(e.pointerId);
    pointers.current.set(e.pointerId, { x: e.clientX, y: e.clientY });
    last.current = null;
    if (pointers.current.size === 1) last.current = { dist: 0, x: e.clientX, y: e.clientY, startX: e.clientX };
  };
  const onMove = (e: React.PointerEvent) => {
    if (!pointers.current.has(e.pointerId)) return;
    pointers.current.set(e.pointerId, { x: e.clientX, y: e.clientY });
    const ps = [...pointers.current.values()];
    if (ps.length === 2) {
      const dist = Math.hypot(ps[0].x - ps[1].x, ps[0].y - ps[1].y);
      const prev = last.current?.dist;
      if (prev) setScale((s) => Math.max(1, Math.min(6, (s * dist) / prev)));
      last.current = { dist, x: 0, y: 0, startX: 0 };
    } else if (ps.length === 1 && last.current && scale > 1) {
      const dx = e.clientX - last.current.x, dy = e.clientY - last.current.y;
      setOff((o) => ({ x: o.x + dx, y: o.y + dy }));
      last.current = { ...last.current, x: e.clientX, y: e.clientY };
    }
  };
  const onUp = (e: React.PointerEvent) => {
    if (pointers.current.size === 1 && last.current && scale === 1) {
      const dx = e.clientX - last.current.startX;
      if (Math.abs(dx) > 60) onSwipe(dx < 0 ? 1 : -1);
    }
    pointers.current.delete(e.pointerId);
    if (scale <= 1) setOff({ x: 0, y: 0 });
  };
  if (!src) return <Spinner size={36} />;
  return (
    <img src={src} alt="" draggable={false}
      style={{ transform: `translate(${off.x}px, ${off.y}px) scale(${scale})`, cursor: scale > 1 ? "grab" : "zoom-in" }}
      onDoubleClick={() => (scale > 1 ? reset() : setScale(2.5))}
      onWheel={(e) => setScale((s) => { const n = Math.max(1, Math.min(6, s * (e.deltaY < 0 ? 1.15 : 1 / 1.15))); if (n === 1) setOff({ x: 0, y: 0 }); return n; })}
      onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} onPointerCancel={onUp} />
  );
}

/** 1-5 stars; tapping the stars it already has clears them. */
function Stars({ value, onRate }: { value: number; onRate: (r: number) => void }) {
  return (
    <span className="stars viewer-stars" role="group" aria-label="Rating">
      {[1, 2, 3, 4, 5].map((k) => (
        <button key={k} type="button" className={"star" + (k <= value ? " on" : "")} title={k === value ? "Clear the rating" : `${k} star${k === 1 ? "" : "s"}`}
          aria-label={`${k} star${k === 1 ? "" : "s"}`} onClick={() => onRate(k)}><Star size={15} fill={k <= value ? "currentColor" : "none"} /></button>
      ))}
    </span>
  );
}

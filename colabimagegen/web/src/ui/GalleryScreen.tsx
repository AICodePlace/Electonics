import { useEffect, useRef, useState } from "react";
import { Check, CheckSquare, Heart, PlayCircle, RefreshCw, Trash2, X } from "lucide-react";
import { useApp, A } from "../store";
import { infoSeconds, isVideoName } from "../api";
import { Btn, Chip, Chips, Dialog, Field, IconBtn, Spinner, Thumb } from "./common";

export function GalleryScreen() {
  const items = useApp((x) => x.gallery);
  const total = useApp((x) => x.galleryTotal);
  const loading = useApp((x) => x.galleryLoading);
  const kind = useApp((x) => x.galleryKind);
  const query = useApp((x) => x.galleryQuery);
  const end = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = end.current;
    if (!el) return;
    const io = new IntersectionObserver((e) => { if (e[0].isIntersecting) A.loadMoreGallery(); }, { rootMargin: "600px" });
    io.observe(el);
    return () => io.disconnect();
  }, [items.length]);
  const names = items.map((i) => i.name);
  const busy = useApp((x) => x.actionBusy);
  const [selecting, setSelecting] = useState(false);
  const [picked, setPicked] = useState<Set<string>>(new Set());
  const [confirm, setConfirm] = useState(false);
  const stopSelecting = () => { setSelecting(false); setPicked(new Set()); };
  const toggle = (n: string) => setPicked((p) => { const q = new Set(p); if (q.has(n)) q.delete(n); else q.add(n); return q; });
  return (
    <div className="page wide">
      <div className="row nowrap">
        <Chips>{([["all", "All"], ["image", "Photos"], ["video", "Videos"], ["fav", "♥"]] as const).map(([k, l]) =>
          <Chip key={k} on={kind === k} onClick={() => { setSelecting(false); setPicked(new Set()); A.setGalleryKind(k); }}>{l}</Chip>)}</Chips>
        <span className="label muted grow">{items.length ? `${total} ${kind === "image" ? "photos" : kind === "video" ? "videos" : kind === "fav" ? "favourites" : "photos and videos"}` : loading ? "" : query.trim() ? "Nothing matches." : kind === "video" ? "No videos yet." : kind === "image" ? "No photos yet." : kind === "fav" ? "No favourites yet: tap ♥ on a picture." : "No images yet."}</span>
        {selecting ? <>
          <span className="label">{picked.size} selected</span>
          <Btn kind="text" icon={Trash2} disabled={!picked.size || busy} onClick={() => setConfirm(true)}>Delete</Btn>
          <IconBtn icon={X} label="Done selecting" onClick={stopSelecting} />
        </> : <>
          {items.length > 0 && <IconBtn icon={CheckSquare} label="Select to delete" onClick={() => setSelecting(true)} />}
          {loading ? <Spinner /> : <IconBtn icon={RefreshCw} label="Refresh" onClick={() => A.refreshGallery()} />}
        </>}
      </div>
      <Field value={query} onChange={(v) => A.setGalleryQuery(v)} placeholder="Search prompts… (e.g. beach sunset)" />
      <div className="thumb-grid">
        {items.map((info, i) => {
          const secs = infoSeconds(info);
          return (
            <div key={info.name} className={"thumb-cell" + (picked.has(info.name) ? " selected" : "")} title={info.prompt}>
              <Thumb name={info.name} alt={info.prompt} onClick={() => (selecting ? toggle(info.name) : A.openViewer(names, i))} />
              {info.fav && !selecting && <span className="fav-mark"><Heart size={16} fill="currentColor" /></span>}
              {selecting && <span className="tick">{picked.has(info.name) && <Check size={16} />}</span>}
              {isVideoName(info.name) && <>
                <span className="play"><PlayCircle size={36} /></span>
                {secs != null && <span className="secs">{secs.toFixed(0)} s</span>}
              </>}
            </div>
          );
        })}
      </div>
      <div ref={end} style={{ height: 1 }} />
      {confirm && (
        <Dialog title={`Delete ${picked.size} item${picked.size === 1 ? "" : "s"}?`} onClose={() => setConfirm(false)} actions={<>
          <Btn kind="text" onClick={() => setConfirm(false)}>Cancel</Btn>
          <Btn kind="danger" onClick={() => { setConfirm(false); A.deleteImages([...picked]); stopSelecting(); }}>Delete</Btn>
        </>}><p className="body">They are removed from your server for good.</p></Dialog>
      )}
    </div>
  );
}

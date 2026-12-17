import { useEffect, useRef } from "react";
import { PlayCircle, RefreshCw } from "lucide-react";
import { useApp, A } from "../store";
import { infoSeconds, isVideoName } from "../api";
import { IconBtn, Spinner, Thumb } from "./common";

export function GalleryScreen() {
  const items = useApp((x) => x.gallery);
  const total = useApp((x) => x.galleryTotal);
  const loading = useApp((x) => x.galleryLoading);
  const end = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = end.current;
    if (!el) return;
    const io = new IntersectionObserver((e) => { if (e[0].isIntersecting) A.loadMoreGallery(); }, { rootMargin: "600px" });
    io.observe(el);
    return () => io.disconnect();
  }, [items.length]);
  const names = items.map((i) => i.name);
  return (
    <div className="page wide">
      <div className="row nowrap">
        <span className="label muted grow">{items.length ? `${total} images and videos, kept on your server` : loading ? "" : "No images yet."}</span>
        {loading ? <Spinner /> : <IconBtn icon={RefreshCw} label="Refresh" onClick={() => A.refreshGallery()} />}
      </div>
      <div className="thumb-grid">
        {items.map((info, i) => {
          const secs = infoSeconds(info);
          return (
            <div key={info.name} className="thumb-cell" title={info.prompt}>
              <Thumb name={info.name} alt={info.prompt} onClick={() => A.openViewer(names, i)} />
              {isVideoName(info.name) && <>
                <span className="play"><PlayCircle size={36} /></span>
                {secs != null && <span className="secs">{secs.toFixed(0)} s</span>}
              </>}
            </div>
          );
        })}
      </div>
      <div ref={end} style={{ height: 1 }} />
    </div>
  );
}

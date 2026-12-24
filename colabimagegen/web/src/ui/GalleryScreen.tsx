import { useEffect, useRef, useState } from "react";
import { Check, CheckSquare, Download, FolderMinus, FolderPlus, Heart, Pencil, PlayCircle, RefreshCw, Star, Trash2, Wand2, X } from "lucide-react";
import { useApp, A, call } from "../store";
import { infoSeconds, isVideoName } from "../api";
import { Btn, Chip, Chips, Dialog, Field, IconBtn, Spinner, Thumb } from "./common";

const DAYS = ["none", "today", "yesterday"];

export function GalleryScreen() {
  const items = useApp((x) => x.gallery);
  const total = useApp((x) => x.galleryTotal);
  const loading = useApp((x) => x.galleryLoading);
  const kind = useApp((x) => x.galleryKind);
  const query = useApp((x) => x.galleryQuery);
  const album = useApp((x) => x.galleryAlbum);
  const sort = useApp((x) => x.gallerySort);
  const albums = useApp((x) => x.albums);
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
  // album dialogs: "add" (put the picked items in one), "new", "rename", "delete"
  const [albumDlg, setAlbumDlg] = useState<null | "add" | "new" | "rename" | "delete">(null);
  const [sorted, setSorted] = useState<null | "busy" | { added: Record<string, number>; moved: Record<string, number>; checked: number; days: number } | string>(null);
  const sortNow = (days = 2) => {
    setSorted("busy");
    call((c) => c.autoAlbums(days)).then((r) => { setSorted(r); A.loadAlbums(); A.refreshGallery(); }).catch((e) => setSorted(String(e?.message ?? e)));
  };
  const [albumName, setAlbumName] = useState("");
  const current = albums.find((a) => a.id === album);
  const inAlbum = !!current;
  const stopSelecting = () => { setSelecting(false); setPicked(new Set()); };
  const toggle = (n: string) => setPicked((p) => { const q = new Set(p); if (q.has(n)) q.delete(n); else q.add(n); return q; });
  return (
    <div className="page wide">
      <div className="row nowrap">
        <Chips>{([["all", "All"], ["image", "Photos"], ["video", "Videos"], ["fav", "♥"]] as const).map(([k, l]) =>
          <Chip key={k} on={kind === k} onClick={() => { setSelecting(false); setPicked(new Set()); A.setGalleryKind(k); }}>{l}</Chip>)}</Chips>
        <span className="grow" />
        {selecting ? <>
          <span className="label">{picked.size} selected</span>
          <Btn kind="text" icon={FolderPlus} disabled={!picked.size || busy} onClick={() => { setAlbumName(""); setAlbumDlg("add"); }}>Album</Btn>
          {inAlbum && <Btn kind="text" icon={FolderMinus} disabled={!picked.size || busy} title={`Take them out of "${current!.name}" (they stay in the gallery)`}
            onClick={() => { A.removeFromAlbum(album, [...picked]); stopSelecting(); }}>Remove</Btn>}
          <Btn kind="text" icon={Trash2} disabled={!picked.size || busy} onClick={() => setConfirm(true)}>Delete</Btn>
          <IconBtn icon={X} label="Done selecting" onClick={stopSelecting} />
        </> : <>
          {items.length > 0 && <IconBtn icon={CheckSquare} label="Select (albums, delete)" onClick={() => setSelecting(true)} />}
          {loading ? <Spinner /> : <IconBtn icon={RefreshCw} label="Refresh" onClick={() => A.refreshGallery()} />}
        </>}
      </div>
      {!selecting && <p className="small muted gallery-status">{!items.length && !loading && album && !query.trim() ? (album === "none" ? "Everything is in an album." : album === "today" ? "Nothing made today yet." : album === "yesterday" ? "Nothing made yesterday." : "This album is empty: tap Select, pick pictures, then Album.") : items.length ? `${total} ${kind === "image" ? "photos" : kind === "video" ? "videos" : kind === "fav" ? "favourites" : "photos and videos"}` : loading ? "" : query.trim() ? "Nothing matches." : kind === "video" ? "No videos yet." : kind === "image" ? "No photos yet." : kind === "fav" ? "No favourites yet: tap ♥ on a picture." : "No images yet."}</p>}
      <div className="row nowrap">
        <label className="field grow" style={{ margin: 0 }}>
          <select value={album} onChange={(e) => { stopSelecting(); A.setGalleryAlbum(e.target.value); }} aria-label="Album">
            <option value="">All albums</option>
            <option value="today">Today (all albums)</option>
            <option value="yesterday">Yesterday (all albums)</option>
            <option value="none">Not in an album</option>
            {albums.map((a) => <option key={a.id} value={a.id}>{a.name} ({a.count})</option>)}
            {album && !DAYS.includes(album) && !current && <option value={album}>…</option>}
          </select>
        </label>
        <label className="field" style={{ margin: 0, width: "auto", flex: "none" }}>
          <select value={sort} onChange={(e) => A.setGallerySort(e.target.value)} aria-label="Order">
            <option value="new">Newest</option>
            <option value="best">Best rated</option>
          </select>
        </label>
        {inAlbum && !selecting && <>
          <IconBtn icon={Download} label="Download album (zip)" disabled={busy || !current!.count} onClick={() => A.downloadAlbum(current!.id, current!.name)} />
          <IconBtn icon={Pencil} label="Rename album" onClick={() => { setAlbumName(current!.name); setAlbumDlg("rename"); }} />
          <IconBtn icon={Trash2} label="Delete album (keeps the pictures)" onClick={() => setAlbumDlg("delete")} />
        </>}
        {!selecting && <IconBtn icon={FolderPlus} label="New album" onClick={() => { setAlbumName(""); setAlbumDlg("new"); }} />}
        {!selecting && <IconBtn icon={Wand2} label="Sort today's and yesterday's pictures into albums (by your auto-album rules)" disabled={sorted === "busy"} onClick={() => sortNow(2)} />}
      </div>
      <Field value={query} onChange={(v) => A.setGalleryQuery(v)} placeholder="Search prompts… (e.g. beach sunset)" />
      <div className="thumb-grid">
        {items.map((info, i) => {
          const secs = infoSeconds(info);
          return (
            <div key={info.name} className={"thumb-cell" + (picked.has(info.name) ? " selected" : "")} title={info.prompt}>
              <Thumb name={info.name} alt={info.prompt} onClick={() => (selecting ? toggle(info.name) : A.openViewer(names, i))} />
              {info.fav && !selecting && <span className="fav-mark"><Heart size={16} fill="currentColor" /></span>}
              {info.rating > 0 && !selecting && <span className="stars-mark"><Star size={12} fill="currentColor" />{info.rating}</span>}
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
      {albumDlg === "add" && (
        <Dialog title={`Put ${picked.size} item${picked.size === 1 ? "" : "s"} in an album`} onClose={() => setAlbumDlg(null)} actions={<>
          <Btn kind="text" onClick={() => setAlbumDlg(null)}>Cancel</Btn>
          <Btn disabled={!albumName.trim()} onClick={() => { setAlbumDlg(null); A.createAlbum(albumName.trim(), [...picked]); stopSelecting(); }}>New album</Btn>
        </>}>
          {albums.filter((a) => a.id !== album).length > 0 && <div className="col">
            {albums.filter((a) => a.id !== album).map((a) =>
              <Btn key={a.id} kind="outlined" full onClick={() => { setAlbumDlg(null); A.addToAlbum(a.id, [...picked]); stopSelecting(); }}>{a.name} ({a.count})</Btn>)}
          </div>}
          <Field label={albums.some((a) => a.id !== album) ? "Or a new album" : "New album"} value={albumName} onChange={setAlbumName} placeholder="e.g. Kate, Beach, Best of" autoFocus={!albums.length}
            onEnter={() => { if (albumName.trim()) { setAlbumDlg(null); A.createAlbum(albumName.trim(), [...picked]); stopSelecting(); } }} />
        </Dialog>
      )}
      {(albumDlg === "new" || albumDlg === "rename") && (
        <Dialog title={albumDlg === "new" ? "New album" : "Rename album"} onClose={() => setAlbumDlg(null)} actions={<>
          <Btn kind="text" onClick={() => setAlbumDlg(null)}>Cancel</Btn>
          <Btn disabled={!albumName.trim()} onClick={() => { setAlbumDlg(null); albumDlg === "new" ? A.createAlbum(albumName.trim(), [], true) : A.renameAlbum(album, albumName.trim()); }}>
            {albumDlg === "new" ? "Make" : "Rename"}</Btn>
        </>}>
          <Field label="Name" value={albumName} onChange={setAlbumName} autoFocus
            onEnter={() => { if (albumName.trim()) { setAlbumDlg(null); albumDlg === "new" ? A.createAlbum(albumName.trim(), [], true) : A.renameAlbum(album, albumName.trim()); } }}
            hint={albumDlg === "new" ? "Then tap Select, pick pictures and tap Album to put them in it." : undefined} />
        </Dialog>
      )}
      {albumDlg === "delete" && current && (
        <Dialog title={`Delete the album "${current.name}"?`} onClose={() => setAlbumDlg(null)} actions={<>
          <Btn kind="text" onClick={() => setAlbumDlg(null)}>Cancel</Btn>
          <Btn kind="danger" onClick={() => { setAlbumDlg(null); A.deleteAlbum(album); }}>Delete album</Btn>
        </>}><p className="body">Only the album goes: its {current.count} pictures and videos stay in the gallery.</p></Dialog>
      )}
      {confirm && (
        <Dialog title={`Delete ${picked.size} item${picked.size === 1 ? "" : "s"}?`} onClose={() => setConfirm(false)} actions={<>
          <Btn kind="text" onClick={() => setConfirm(false)}>Cancel</Btn>
          <Btn kind="danger" onClick={() => { setConfirm(false); A.deleteImages([...picked]); stopSelecting(); }}>Delete</Btn>
        </>}><p className="body">They are removed from your server for good.</p></Dialog>
      )}
      {sorted && <Dialog title="Sort into albums" onClose={() => setSorted(null)} actions={<>
        {typeof sorted === "object" && sorted.days > 0 && <Btn kind="text" onClick={() => sortNow(0)}>Whole gallery</Btn>}
        <Btn onClick={() => setSorted(null)} disabled={sorted === "busy"}>Done</Btn></>}>
        {sorted === "busy" ? <div className="row"><Spinner /> Sorting…</div>
          : typeof sorted === "string" ? <p className="error-text">{sorted}</p>
          : <>
            <p className="small muted">{sorted.checked} pictures {sorted.days ? "from today and yesterday" : "in the gallery"} checked against your rules.</p>
            {Object.entries(sorted.added).sort((a, b) => b[1] - a[1]).map(([k, n]) => <div key={k} className="row" style={{ justifyContent: "space-between" }}><span>{k}</span><b>{n ? `+${n}` : "nothing new"}</b></div>)}
            {!Object.keys(sorted.added).length && <p>No picture matched a rule.</p>}
            {Object.entries(sorted.moved).map(([k, n]) => <p key={k} className="small muted">{n} taken out of {k}</p>)}
          </>}
      </Dialog>}
    </div>
  );
}

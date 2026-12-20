import { useEffect, useRef, useState } from "react";
import { ArrowLeft, Bookmark, Copy, BookmarkMinus, BookmarkPlus, FileCode, FileDown, ImagePlus, Images, LibraryBig, ListPlus, RefreshCw, Pause, Pencil, Play, Save, SlidersHorizontal, Square, Trash2, Type, Undo2, X } from "lucide-react";
import { useApp, A } from "../store";
import { STORY_LENGTHS, Story, isReady, storyParagraphs, storyRunning } from "../api";
import { Btn, Card, Chip, Chips, Dialog, Field, IconBtn, Progress, SmallAction, Stars, Thumb, copyText } from "./common";
import { ContinueRow, progressOf, statusText } from "./StoryScreen";
import { fmtDay } from "./MultiScreen";

const wordsIn = (t: string) => t.split(/\s+/).filter((w) => w).length;

/** The Library: stories kept for good. Read them, rename and edit them, export them and bookmark where you are. */
export function LibraryScreen() {
  const st = useApp();
  const [query, setQuery] = useState("");
  const [best, setBest] = useState(() => localStorage.getItem("imggen_lib_best") === "1");
  useEffect(() => {
    A.refreshStories();
    const t = setInterval(() => A.refreshStories(), 6000);
    return () => clearInterval(t);
  }, []);
  if (st.libraryStory) return <LibraryReader key={st.libraryStory.id} s={st.libraryStory} />;
  const q = query.trim().toLowerCase();
  const kept = st.stories.filter((s) => s.kept && (!q || s.title.toLowerCase().includes(q)));
  if (best) kept.sort((a, b) => (b.rating ?? 0) - (a.rating ?? 0) || b.created - a.created);
  const any = st.stories.some((s) => s.kept);
  return (
    <div className="page">
      <Card title="Your kept stories" icon={LibraryBig}>
        {any && <Chips>
          <Chip on={!best} onClick={() => { setBest(false); localStorage.setItem("imggen_lib_best", "0"); }}>Newest first</Chip>
          <Chip on={best} onClick={() => { setBest(true); localStorage.setItem("imggen_lib_best", "1"); }}>Best rated first</Chip>
        </Chips>}
        {any ? <Field label="Find by title" value={query} onChange={setQuery} placeholder="Title…" />
          : <p className="small muted">No stories here yet. Open a story on the Story tab and tap Keep: kept stories stay on the server for good, and you can read, edit and bookmark them here.</p>}
        {kept.map((s) => (
          <div key={s.id} className="row nowrap" style={{ cursor: "pointer", padding: "6px 0" }} onClick={() => A.showLibraryStory(s.id)}>
            {s.cover ? <Thumb name={s.cover} className="story-cover" /> : <span className="story-cover empty"><LibraryBig size={20} /></span>}
            <div className="grow col">
              <span className="title-s ellipsis">{s.title || "Story"}</span>
              <Stars value={s.rating} size={14} />
              <span className="small muted">{fmtDay(s.created)} · {storyRunning(s) ? statusText(s) : s.model}{s.edited ? " · edited" : ""}</span>
            </div>
            {s.bookmark != null && <Bookmark size={18} aria-label="Bookmarked" />}
          </div>
        ))}
        {any && !kept.length && <p className="small muted">No title matches "{query}".</p>}
      </Card>
    </div>
  );
}

// ---- reading settings, kept on this device
const SIZES = [14, 16, 18, 21, 24];
const SPACINGS: [string, number][] = [["Tight", 1.4], ["Normal", 1.65], ["Wide", 1.9]];
const THEMES = ["dark", "sepia", "light"] as const;
const SPEEDS = [18, 30, 45, 65, 95];  // pixels per second at the normal size
interface ReadPrefs { size: number; spacing: number; theme: string; speed: number }
const RP = "imagegen.read";
const loadPrefs = (): ReadPrefs => { try { return { size: 1, spacing: 1, theme: "dark", speed: 1, ...JSON.parse(localStorage.getItem(RP) || "{}") }; } catch { return { size: 1, spacing: 1, theme: "dark", speed: 1 }; } };

function LibraryReader({ s }: { s: Story }) {
  const busy = useApp((x) => x.actionBusy);
  const ready = useApp((x) => isReady(x.state));
  const [editing, setEditing] = useState(false);
  const [title, setTitle] = useState(s.title);
  const [text, setText] = useState(s.text);
  const [confirm, setConfirm] = useState(false);
  const [showAa, setShowAa] = useState(false);
  // The extras (status, Continue, Restore, cover, bookmark, play speed, Aa) are hidden until Options is tapped.
  const [opts, setOpts] = useState(() => localStorage.getItem("imagegen.read_opts") === "1");
  const toggleOpts = () => setOpts((o) => { localStorage.setItem("imagegen.read_opts", o ? "0" : "1"); return !o; });
  const [prefs, setPrefs] = useState<ReadPrefs>(loadPrefs);
  const [progress, setProgress] = useState(0);
  const [playing, setPlaying] = useState(false);
  const scroller = useRef<HTMLDivElement>(null);
  const paras = storyParagraphs(s.text);
  const running = storyRunning(s);
  const pref = (p: Partial<ReadPrefs>) => setPrefs((o) => { const n = { ...o, ...p }; localStorage.setItem(RP, JSON.stringify(n)); return n; });

  const goTo = (i: number) => {
    const el = scroller.current?.querySelector<HTMLElement>(`[data-p="${i}"]`);
    if (el && scroller.current) scroller.current.scrollTop = el.offsetTop - 8;  // offsetTop: from the scroller (position: relative)
  };
  // Opens at the bookmark, once.
  useEffect(() => { if (s.bookmark != null) requestAnimationFrame(() => goTo(s.bookmark!)); }, []); // eslint-disable-line react-hooks/exhaustive-deps

  /** The paragraph at the top of the reading area. */
  const current = () => {
    const box = scroller.current;
    if (!box) return 0;
    const top = box.getBoundingClientRect().top + 8;
    const els = Array.from(box.querySelectorAll<HTMLElement>("[data-p]"));
    const hit = els.find((el) => el.getBoundingClientRect().bottom > top);
    return hit ? Number(hit.dataset.p) : Math.max(0, els.length - 1);
  };
  const onScroll = () => {
    const b = scroller.current;
    if (b) setProgress(b.scrollHeight <= b.clientHeight ? 1 : b.scrollTop / (b.scrollHeight - b.clientHeight));
  };

  useEffect(() => { requestAnimationFrame(onScroll); }, [prefs.size, prefs.spacing, s.text]); // eslint-disable-line react-hooks/exhaustive-deps

  // Play: scrolls smoothly; stops at the end and bookmarks the last paragraph. The screen stays on meanwhile.
  useEffect(() => {
    if (!playing) return;
    let raf = 0, last = performance.now(), carry = 0, lock: { release: () => Promise<void> } | null = null;
    (navigator as any).wakeLock?.request("screen").then((l: any) => { lock = l; }).catch(() => {});
    const step = (now: number) => {
      const b = scroller.current;
      if (!b) return;
      carry += ((now - last) / 1000) * SPEEDS[prefs.speed] * (SIZES[prefs.size] / 16);
      last = now;
      if (carry >= 1) { b.scrollTop += Math.floor(carry); carry -= Math.floor(carry); }
      if (b.scrollTop + b.clientHeight >= b.scrollHeight - 2) {
        setPlaying(false);
        if (paras.length) A.bookmarkStory(s.id, paras.length - 1);
        return;
      }
      raf = requestAnimationFrame(step);
    };
    raf = requestAnimationFrame(step);
    return () => { cancelAnimationFrame(raf); lock?.release().catch(() => {}); };
  }, [playing, prefs.speed, prefs.size]); // eslint-disable-line react-hooks/exhaustive-deps

  const startEdit = () => { setPlaying(false); setTitle(s.title); setText(s.text); setEditing(true); };
  const save = () => { A.patchStory(s.id, { title, text }, "Saved"); setEditing(false); };
  const play = () => {
    if (!playing && s.bookmark != null && scroller.current && scroller.current.scrollTop < 4) goTo(s.bookmark);
    setPlaying(!playing);
  };

  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%" }}>
      <div className="subpage-bar">
        <IconBtn icon={ArrowLeft} label="Back" onClick={() => A.closeLibraryStory()} />
        <h1 className="ellipsis">{s.title || "Story"}</h1>
        {!editing && <>
          <SmallAction icon={Pencil} label="Edit" disabled={running || busy} onClick={startEdit} />
          <SmallAction icon={FileDown} label=".txt" disabled={!s.text.trim()} onClick={() => A.exportStory(s, "txt")} />
          <SmallAction icon={FileCode} label=".md" disabled={!s.text.trim()} onClick={() => A.exportStory(s, "md")} />
          <SmallAction icon={Trash2} label="Delete" disabled={running} onClick={() => setConfirm(true)} />
          <SmallAction icon={SlidersHorizontal} label={opts ? "Hide" : "Options"} onClick={toggleOpts} />
        </>}
      </div>
      {editing ? (
        <div className="col" style={{ padding: "0 16px 16px", maxWidth: 760, margin: "0 auto", width: "100%", gap: 12 }}>
          <Field label="Title" value={title} onChange={setTitle} />
          <Field label="Story" rows={24} value={text} onChange={setText} />
          <p className="small muted">The previous text is kept on the server when you save: Restore brings it back.</p>
          <div className="row nowrap" style={{ justifyContent: "flex-end" }}>
            <Btn kind="text" icon={X} onClick={() => setEditing(false)}>Cancel</Btn>
            <Btn icon={Save} disabled={busy || !text.trim()} onClick={save}>Save</Btn>
          </div>
        </div>
      ) : <>
        <div className="col" style={{ padding: "0 16px", maxWidth: 760, margin: "0 auto", width: "100%" }}>
          {(opts || running) && <p className={"small " + (s.status === "error" ? "err" : "muted")}>{statusText(s)} · {wordsIn(s.text)} words{s.edited ? " · edited" : ""}</p>}
          {running && <>
            <Progress value={progressOf(s)} />
            <div className="row nowrap"><span className="small grow">Writing: you can close the page.</span>
              <Btn kind="text" icon={Square} disabled={busy} onClick={() => A.cancelStory(s.id)}>Stop</Btn></div>
          </>}
          <div className="row nowrap"><span className="small grow muted">{s.rating ? "Your rating" : "Rate this story"}</span>
            <Stars value={s.rating} onRate={(r) => A.patchStory(s.id, { rating: r })} size={22} /></div>
          {opts && <>
          <ContinueRow s={s} />
          {!running && s.hasPrevious && (
            <div className="row nowrap"><span className="small grow muted">The text before the last edit is kept.</span>
              <Btn kind="text" icon={Undo2} disabled={busy} onClick={() => A.patchStory(s.id, { restore: true }, "Restored the previous version")}>Restore previous version</Btn></div>
          )}
          {!running && (
            <div className="row nowrap">
              {s.cover && <Thumb name={s.cover} className="story-cover" />}
              <span className={"small grow " + (s.coverStatus?.startsWith("failed") ? "err" : "muted")}>
                {s.coverStatus === "making" ? "Making the cover…" : s.coverStatus?.startsWith("failed") ? `Cover ${s.coverStatus}` : s.cover ? "Cover picture" : ready ? "No cover yet." : "Start the GPU session to make a cover."}</span>
              <Btn kind="text" icon={ImagePlus} disabled={busy || !ready || s.coverStatus === "making"} onClick={() => A.makeCover(s.id)}>{s.cover ? "New cover" : "Make cover"}</Btn>
            </div>
          )}
          {!running && paras.length > 0 && <StoryExtras s={s} />}
          {!running && paras.length > 0 && (
            <div className="row nowrap">
              <span className="small grow muted">{s.bookmark != null ? `Bookmark at paragraph ${s.bookmark + 1} of ${paras.length}` : "No bookmark yet"}</span>
              {s.bookmark != null && <Btn kind="text" icon={Bookmark} onClick={() => goTo(s.bookmark!)}>Resume</Btn>}
              <Btn kind="text" icon={BookmarkPlus} onClick={() => A.bookmarkStory(s.id, current())}>Bookmark here</Btn>
              {s.bookmark != null && <IconBtn icon={BookmarkMinus} label="Remove the bookmark" onClick={() => A.bookmarkStory(s.id, null)} />}
            </div>
          )}
          {paras.length > 0 && (
            <div className="row nowrap read-controls">
              <Btn kind={playing ? "filled" : "outlined"} icon={playing ? Pause : Play} onClick={play}>{playing ? "Pause" : "Play"}</Btn>
              <Chips>{SPEEDS.map((_, i) => <Chip key={i} on={prefs.speed === i} onClick={() => pref({ speed: i })}>{i + 1}×</Chip>)}</Chips>
              <span className="grow" />
              <IconBtn icon={Copy} label="Copy the story" onClick={() => copyText(s.text)} />
              <IconBtn icon={Type} label="Text size and colours" onClick={() => setShowAa(true)} />
            </div>
          )}
          </>}
        </div>
        <div className="read-progress"><span style={{ width: `${Math.round(progress * 100)}%` }} /></div>
        <div style={{ flex: 1, minHeight: 0, position: "relative", display: "flex", flexDirection: "column" }}>
        <div ref={scroller} onScroll={onScroll} onPointerDown={() => playing && setPlaying(false)}
          className={"read-page read-" + prefs.theme} style={{ flex: 1, minHeight: 0, overflowY: "auto", position: "relative" }}>
          <div className="story-text" style={{ fontSize: SIZES[prefs.size], lineHeight: SPACINGS[prefs.spacing][1] }}>
            {paras.length ? paras.map((p, i) => (
              <div key={i}>
                <p data-p={i} className={i === s.bookmark ? "bookmarked" : undefined} style={{ margin: "0 0 1em" }}>{p}</p>
                {s.illustrations.filter((x) => x.p === i).map((x) => (
                  <Thumb key={x.image} name={x.image} full className="story-illus" onClick={() => A.openViewer(s.illustrations.map((y) => y.image), s.illustrations.indexOf(x))} />))}
              </div>
            )) : (running ? "The story appears here as it is written…" : "")}
          </div>
        </div>
        {paras.length > 0 && !running && (
          <button type="button" className="play-fab" aria-label={playing ? "Pause" : "Play"} onClick={play}>
            {playing ? <Pause size={24} /> : <Play size={24} />}</button>
        )}
        </div>
        <span className="small muted" style={{ textAlign: "center", padding: 4 }}>{Math.round(progress * 100)}% read{playing ? " · tap the text to pause" : ""}</span>
      </>}
      {showAa && (
        <Dialog title="Reading" onClose={() => setShowAa(false)} actions={<Btn kind="text" onClick={() => setShowAa(false)}>Done</Btn>}>
          <span className="small">Text size</span>
          <Chips>{SIZES.map((px, i) => <Chip key={px} on={prefs.size === i} onClick={() => pref({ size: i })}><span style={{ fontSize: 11 + i * 2 }}>A</span></Chip>)}</Chips>
          <span className="small">Page</span>
          <Chips>{THEMES.map((t) => <Chip key={t} on={prefs.theme === t} onClick={() => pref({ theme: t })}>{t[0].toUpperCase() + t.slice(1)}</Chip>)}</Chips>
          <span className="small">Line spacing</span>
          <Chips>{SPACINGS.map(([l], i) => <Chip key={l} on={prefs.spacing === i} onClick={() => pref({ spacing: i })}>{l}</Chip>)}</Chips>
          <span className="small">Play speed</span>
          <Chips>{SPEEDS.map((_, i) => <Chip key={i} on={prefs.speed === i} onClick={() => pref({ speed: i })}>{i + 1}×</Chip>)}</Chips>
        </Dialog>
      )}
      {confirm && (
        <Dialog title="Delete this story?" onClose={() => setConfirm(false)} actions={<>
          <Btn kind="text" onClick={() => setConfirm(false)}>Cancel</Btn>
          <Btn kind="text" onClick={() => { setConfirm(false); A.patchStory(s.id, { kept: false }, "Removed from Files → Stories"); A.closeLibraryStory(); }}>Only remove from Stories</Btn>
          <Btn kind="danger" onClick={() => { setConfirm(false); A.deleteStory(s.id); }}>Delete</Btn>
        </>}><p className="body">"{s.title}" is removed from the server. Export it first if you want to keep a copy. Or only take it out of Files → Stories: it then goes back to the Story tab's list.</p></Dialog>
      )}
    </div>
  );
}

/** Next chapter (a new story that follows this one), Rewrite (a better version as a new story) and Illustrate
 *  (pictures between the paragraphs). */
/** The new story's title: "1 <title>"; the server numbers a rewrite of a rewrite (2, 3…). */
const rewriteTitle = (t: string) => `1 ${t.replace(/^\d+\s+/, "") || "Story"}`;

function StoryExtras({ s }: { s: Story }) {
  const busy = useApp((x) => x.actionBusy);
  const ready = useApp((x) => isReady(x.state));
  const otherRunning = useApp((x) => x.stories.some(storyRunning));
  const [next, setNext] = useState(false);
  const [len, setLen] = useState("medium");
  const [notes, setNotes] = useState("");
  const [illus, setIllus] = useState(false);
  const [count, setCount] = useState(6);
  const [rewrite, setRewrite] = useState(false);
  const [rwNotes, setRwNotes] = useState("");
  const st = s.illusStatus;
  const working = !!st && /^(choosing|making)/.test(st);
  return <>
    <div className="row nowrap">
      <span className="small grow muted">{s.partNo ? `Part ${s.partNo} of a series.` : "Write what happens next as a new story."}</span>
      <Btn kind="text" icon={ListPlus} disabled={busy || !ready || otherRunning} onClick={() => setNext(true)}>Next chapter</Btn>
    </div>
    <div className="row nowrap">
      <span className="small grow muted">{ready ? "Write it again, better, as a new story." : "Start the GPU session to rewrite."}</span>
      <Btn kind="text" icon={RefreshCw} disabled={busy || !ready || otherRunning} onClick={() => setRewrite(true)}>Rewrite</Btn>
    </div>
    <div className="row nowrap">
      <span className={"small grow " + (st?.startsWith("failed") ? "err" : "muted")}>
        {working ? st!.charAt(0).toUpperCase() + st!.slice(1) + "…" : st?.startsWith("failed") ? `Pictures ${st}` :
          s.illustrations.length ? `${s.illustrations.length} picture${s.illustrations.length === 1 ? "" : "s"} in the story` : ready ? "Pictures for the story's best moments." : "Start the GPU session to illustrate."}</span>
      <Btn kind="text" icon={Images} disabled={busy || !ready || working} onClick={() => setIllus(true)}>{s.illustrations.length ? "Redo pictures" : "Illustrate"}</Btn>
    </div>
    {next && (
      <Dialog title="Next chapter" onClose={() => setNext(false)} actions={<>
        <Btn kind="text" onClick={() => setNext(false)}>Cancel</Btn>
        <Btn kind="text" icon={ListPlus} onClick={() => { setNext(false); A.nextChapter(s.id, len, notes); }}>Write it</Btn>
      </>}>
        <p className="small muted">A new story with the same characters; the AI knows how this part ended.{s.kept ? " It is kept in Files → Stories too." : ""}</p>
        <span className="small">Length</span>
        <Chips>{STORY_LENGTHS.map(([id, label]) => <Chip key={id} on={len === id} onClick={() => setLen(id)}>{label}</Chip>)}</Chips>
        <Field label="What should happen (optional)" rows={3} value={notes} onChange={setNotes} placeholder="A week later they meet again in Rome…" />
      </Dialog>
    )}
    {rewrite && (
      <Dialog title="Rewrite the story" onClose={() => setRewrite(false)} actions={<>
        <Btn kind="text" onClick={() => setRewrite(false)}>Cancel</Btn>
        <Btn kind="text" icon={RefreshCw} onClick={() => { setRewrite(false); A.rewriteStory(s.id, rwNotes); }}>Rewrite</Btn>
      </>}>
        <p className="small muted">The AI reads this story and writes it again, part by part, as better prose: same characters and events, about the same length. It is saved as a new story, {/^\d+\s/.test(s.title) ? "with the next number before the title" : `“${rewriteTitle(s.title)}”`}; this one stays as it is.{s.kept ? " The new one is kept in Files → Stories too." : ""}</p>
        <Field label="What to improve (optional)" rows={3} value={rwNotes} onChange={setRwNotes} placeholder="More dialogue, slower build-up, richer descriptions…" />
      </Dialog>
    )}
    {illus && (
      <Dialog title="Illustrate the story" onClose={() => setIllus(false)} actions={<>
        <Btn kind="text" onClick={() => setIllus(false)}>Cancel</Btn>
        <Btn kind="text" icon={Images} onClick={() => { setIllus(false); A.illustrate(s.id, count); }}>Make them</Btn>
      </>}>
        <p className="small muted">Prompt AI picks moments of the story, then a Multi run makes one picture each (every check applies). They show between the paragraphs and are in the Gallery too.</p>
        <span className="small">Pictures</span>
        <Chips>{[4, 5, 6, 7, 8].map((n) => <Chip key={n} on={count === n} onClick={() => setCount(n)}>{n}</Chip>)}</Chips>
      </Dialog>
    )}
  </>;
}

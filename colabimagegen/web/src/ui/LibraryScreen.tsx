import { useEffect, useRef, useState } from "react";
import { ArrowLeft, Bookmark, BookmarkMinus, BookmarkPlus, FileCode, FileDown, LibraryBig, Pencil, Save, Square, Trash2, X } from "lucide-react";
import { useApp, A } from "../store";
import { Story, storyParagraphs, storyRunning } from "../api";
import { Btn, Card, Dialog, Field, IconBtn, Progress, SmallAction } from "./common";
import { ContinueRow, progressOf, statusText } from "./StoryScreen";
import { fmtDay } from "./MultiScreen";

const wordsIn = (t: string) => t.split(/\s+/).filter((w) => w).length;

/** The Library: stories kept for good. Read them, rename and edit them, export them and bookmark where you are. */
export function LibraryScreen() {
  const st = useApp();
  const [query, setQuery] = useState("");
  useEffect(() => {
    A.refreshStories();
    const t = setInterval(() => A.refreshStories(), 6000);
    return () => clearInterval(t);
  }, []);
  if (st.libraryStory) return <LibraryReader key={st.libraryStory.id} s={st.libraryStory} />;
  const q = query.trim().toLowerCase();
  const kept = st.stories.filter((s) => s.kept && (!q || s.title.toLowerCase().includes(q)));
  const any = st.stories.some((s) => s.kept);
  return (
    <div className="page">
      <Card title="Your kept stories" icon={LibraryBig}>
        {any ? <Field label="Find by title" value={query} onChange={setQuery} placeholder="Title…" />
          : <p className="small muted">No stories here yet. Open a story on the Story tab and tap Keep: kept stories stay on the server for good, and you can read, edit and bookmark them here.</p>}
        {kept.map((s) => (
          <div key={s.id} className="row nowrap" style={{ cursor: "pointer", padding: "6px 0" }} onClick={() => A.showLibraryStory(s.id)}>
            <div className="grow col">
              <span className="title-s ellipsis">{s.title || "Story"}</span>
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

function LibraryReader({ s }: { s: Story }) {
  const busy = useApp((x) => x.actionBusy);
  const [editing, setEditing] = useState(false);
  const [title, setTitle] = useState(s.title);
  const [text, setText] = useState(s.text);
  const [confirm, setConfirm] = useState(false);
  const scroller = useRef<HTMLDivElement>(null);
  const paras = storyParagraphs(s.text);
  const running = storyRunning(s);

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

  const startEdit = () => { setTitle(s.title); setText(s.text); setEditing(true); };
  const save = () => { A.patchStory(s.id, { title, text }, "Saved"); setEditing(false); };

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
        </>}
      </div>
      {editing ? (
        <div className="col" style={{ padding: "0 16px 16px", maxWidth: 760, margin: "0 auto", width: "100%", gap: 12 }}>
          <Field label="Title" value={title} onChange={setTitle} />
          <Field label="Story" rows={24} value={text} onChange={setText} />
          <p className="small muted">The previous text is kept on the server when you save.</p>
          <div className="row nowrap" style={{ justifyContent: "flex-end" }}>
            <Btn kind="text" icon={X} onClick={() => setEditing(false)}>Cancel</Btn>
            <Btn icon={Save} disabled={busy || !text.trim()} onClick={save}>Save</Btn>
          </div>
        </div>
      ) : <>
        <div className="col" style={{ padding: "0 16px", maxWidth: 760, margin: "0 auto", width: "100%" }}>
          <p className={"small " + (s.status === "error" ? "err" : "muted")}>{statusText(s)} · {wordsIn(s.text)} words{s.edited ? " · edited" : ""}</p>
          {running && <>
            <Progress value={progressOf(s)} />
            <div className="row nowrap"><span className="small grow">Writing: you can close the page.</span>
              <Btn kind="text" icon={Square} disabled={busy} onClick={() => A.cancelStory(s.id)}>Stop</Btn></div>
          </>}
          <ContinueRow s={s} />
          {!running && paras.length > 0 && (
            <div className="row nowrap">
              <span className="small grow muted">{s.bookmark != null ? `Bookmark at paragraph ${s.bookmark + 1} of ${paras.length}` : "No bookmark yet"}</span>
              {s.bookmark != null && <Btn kind="text" icon={Bookmark} onClick={() => goTo(s.bookmark!)}>Resume</Btn>}
              <Btn kind="text" icon={BookmarkPlus} onClick={() => A.bookmarkStory(s.id, current())}>Bookmark here</Btn>
              {s.bookmark != null && <IconBtn icon={BookmarkMinus} label="Remove the bookmark" onClick={() => A.bookmarkStory(s.id, null)} />}
            </div>
          )}
        </div>
        <div ref={scroller} style={{ flex: 1, minHeight: 0, overflowY: "auto", position: "relative" }}>
          <div className="story-text">
            {paras.length ? paras.map((p, i) => (
              <p key={i} data-p={i} className={i === s.bookmark ? "bookmarked" : undefined} style={{ margin: "0 0 1em" }}>{p}</p>
            )) : (running ? "The story appears here as it is written…" : "")}
          </div>
        </div>
      </>}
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

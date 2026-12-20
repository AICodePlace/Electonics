import { useEffect, useState } from "react";
import { ArrowLeft, BookmarkCheck, Copy, FileDown, Library, LibraryBig, NotebookPen, PenLine, Sparkles, Square, Trash2 } from "lucide-react";
import { useApp, A, currentChatModel } from "../store";
import { STORY_LENGTHS, STORY_MORE, Story, isReady, llmReady, storyRunning } from "../api";
import { Btn, Card, Chip, Chips, Dialog, Field, GpuNeeded, IconBtn, Progress, SmallAction, Stars, copyText } from "./common";
import { fmtDay } from "./MultiScreen";
import { CastPicker, PresetRow } from "./Extras";

/** Sex stories: the chat model writes them on the server, in parts. Each can be read here and saved as .txt. */
export function StoryScreen() {
  const st = useApp();
  const [deleting, setDeleting] = useState<Story | null>(null);
  useEffect(() => {
    A.refreshStories();
    const t = setInterval(() => A.refreshStories(), 4000);
    return () => clearInterval(t);
  }, []);
  if (st.openStory) return <StoryReader s={st.openStory} />;
  const running = st.stories.find(storyRunning);
  const chat = currentChatModel(st);
  const filled = !!(st.storyWomen.trim() || st.storyMen.trim() || st.storyPlot.trim());
  const len = STORY_LENGTHS.find((l) => l[0] === st.storyLength);
  // Kept stories live in Files → Stories; the list here is the new and unsorted ones.
  const unsorted = st.stories.filter((s) => !s.kept);
  const keptCount = st.stories.length - unsorted.length;
  return (
    <div className="page">
      <GpuNeeded what="stories" />
      <Card title="New story" icon={NotebookPen}>
        <p className="small muted">All characters are adults (21+) and everything is consensual.</p>
        <Field label="Woman / women" rows={3} value={st.storyWomen} onChange={(v) => A.updateStory("storyWomen", v)} placeholder="Elena, 32, tall brunette, green eyes, confident hotel manager…" />
        <div className="row nowrap field-tools"><span className="grow" /><CastPicker gender="woman" value={st.storyWomen} onChange={(v) => A.updateStory("storyWomen", v)} /></div>
        <Field label="Man / men" rows={3} value={st.storyMen} onChange={(v) => A.updateStory("storyMen", v)} placeholder="Marco, 35, broad shoulders, quiet, a chef at the hotel…" />
        <div className="row nowrap field-tools"><span className="grow" /><CastPicker gender="man" value={st.storyMen} onChange={(v) => A.updateStory("storyMen", v)} /></div>
        <Field label="Plot" rows={4} value={st.storyPlot} onChange={(v) => A.updateStory("storyPlot", v)} placeholder="A storm closes the hotel for the night; they share a bottle of wine in the empty bar…" />
        <p className="tiny muted">To say what happens in each part, number the lines: 1. … 2. … 3. … (2 to 12). The story is then written in exactly those parts, in that order.</p>
        <Field label="Extra instructions (optional)" rows={2} value={st.storyNotes} onChange={(v) => A.updateStory("storyNotes", v)} placeholder="Told by her, in first person. Slow build, lots of dialogue, a happy ending…" />
        <PresetRow value={st.storyNotes} onChange={(v) => A.updateStory("storyNotes", v)} />
        <span className="small">Length</span>
        <Chips>{STORY_LENGTHS.map(([id, label]) => <Chip key={id} on={st.storyLength === id} onClick={() => A.updateStory("storyLength", id)}>{label}</Chip>)}</Chips>
        {len && <p className="small muted">About {len[2].toLocaleString()} words. Longer stories take longer: a Long one can take 20–40 minutes on a T4.</p>}
        {chat && <p className="small muted">Writer: {chat.name}{llmReady(chat) ? " (ready)" : " (starts by itself; change it in Settings)"}. It uses the whole GPU while it writes: pictures asked meanwhile wait for it.</p>}
        <Btn full icon={Sparkles} disabled={!isReady(st.state) || !filled || !!running || st.actionBusy} onClick={() => A.startStory()}>
          {running ? "A story is being written" : "Create the story"}
        </Btn>
      </Card>
      {st.stories.length > 0 && (
        <Card title="Your stories" icon={Library}>
          {keptCount > 0 && <div className="row nowrap"><span className="small muted grow">{keptCount} kept {keptCount === 1 ? "story is" : "stories are"} in Files → Stories.</span>
            <Btn kind="text" icon={LibraryBig} onClick={() => A.setTab("LIBRARY")}>Open</Btn></div>}
          {unsorted.map((s) => (
            <div key={s.id} className="row nowrap">
              <div className="grow col" style={{ cursor: "pointer", padding: "6px 0" }} onClick={() => A.showStory(s.id)}>
                <span className="title-s ellipsis">{s.title || "Story"}</span>
                <Stars value={s.rating} size={14} />
                <span className={"small " + (s.status === "done" ? "ok" : s.status === "error" ? "err" : "muted")}>{fmtDay(s.created)} · {statusText(s)}</span>
                {storyRunning(s) && <Progress value={progressOf(s)} />}
              </div>
              <SmallAction icon={Trash2} label="Delete" disabled={storyRunning(s)} onClick={() => setDeleting(s)} />
            </div>
          ))}
        </Card>
      )}
      {deleting && (
        <Dialog title="Delete this story?" onClose={() => setDeleting(null)} actions={<>
          <Btn kind="text" onClick={() => setDeleting(null)}>Cancel</Btn>
          <Btn kind="text" onClick={() => { A.deleteStory(deleting.id); setDeleting(null); }}>Delete</Btn>
        </>}><p className="body">"{deleting.title}" is removed from the server. Save it first if you want to keep it.</p></Dialog>
      )}
    </div>
  );
}

const progressOf = (s: Story) => (s.status !== "writing" ? 0.02 : Math.max(0.02, (s.part - 1) / Math.max(1, s.parts)));

function statusText(s: Story) {
  switch (s.status) {
    case "waiting": return "waiting";
    case "starting": return s.progress || `starting ${s.model}`;
    case "writing": return s.part === 0 || s.progress.startsWith("writing the") ? s.progress || "writing" : `writing part ${s.part} of ${s.parts}`;
    case "done": return (STORY_LENGTHS.find((l) => l[0] === s.length)?.[1] ?? `${s.words} words asked`) + ` · ${s.model}`;
    case "cancelled": return "cancelled";
    default: return `failed: ${s.error ?? ""}`;
  }
}

function StoryReader({ s }: { s: Story }) {
  const busy = useApp((x) => x.actionBusy);
  const [confirm, setConfirm] = useState(false);
  const words = s.text.split(/\s+/).filter((w) => w).length;
  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%" }}>
      <div className="subpage-bar">
        <IconBtn icon={ArrowLeft} label="Back" onClick={() => A.closeStory()} />
        <h1 className="ellipsis">{s.title || "Story"}</h1>
        <SmallAction icon={FileDown} label="Save .txt" disabled={!s.text.trim()} onClick={() => A.exportStory(s)} />
        <SmallAction icon={Trash2} label="Delete" disabled={storyRunning(s)} onClick={() => setConfirm(true)} />
      </div>
      <div className="col" style={{ padding: "0 16px", maxWidth: 760, margin: "0 auto", width: "100%" }}>
        <p className={"small " + (s.status === "error" ? "err" : "muted")}>{statusText(s)} · {words} words</p>
        {storyRunning(s) && <>
          <Progress value={progressOf(s)} />
          <div className="row nowrap"><span className="small grow">Writing: you can close the page.</span>
            <Btn kind="text" icon={Square} disabled={busy} onClick={() => A.cancelStory(s.id)}>Stop</Btn></div>
        </>}
        <div className="row nowrap"><span className="small grow muted">{s.rating ? "Your rating" : "Rate it, so you know which stories are good"}</span>
          <Stars value={s.rating} onRate={(r) => A.patchStory(s.id, { rating: r })} size={22} /></div>
        <ContinueRow s={s} />
        {!storyRunning(s) && !!s.text.trim() && (
          <div className="row nowrap"><span className="small grow muted">{s.kept ? "Saved in Files → Stories: read, edit and bookmark it there." : "Keep it in Files → Stories to edit, bookmark and keep it for good."}</span>
            <Btn kind="text" icon={s.kept ? BookmarkCheck : LibraryBig} disabled={busy} onClick={() => A.patchStory(s.id, { kept: !s.kept }, s.kept ? "Removed from Files → Stories" : "Saved to Files → Stories")}>{s.kept ? "Saved" : "Keep"}</Btn></div>
        )}
      </div>
      {!!s.text.trim() && <div className="row nowrap"><span className="grow" /><Btn kind="text" icon={Copy} onClick={() => copyText(s.text)}>Copy story</Btn></div>}
      <div className="story-text">{s.text || (storyRunning(s) ? "The story appears here as it is written…" : "")}</div>
      {confirm && (
        <Dialog title="Delete this story?" onClose={() => setConfirm(false)} actions={<>
          <Btn kind="text" onClick={() => setConfirm(false)}>Cancel</Btn>
          <Btn kind="text" onClick={() => { setConfirm(false); A.deleteStory(s.id); }}>Delete</Btn>
        </>}><p className="body">It is removed from the server. Save it first if you want to keep it.</p></Dialog>
      )}
    </div>
  );
}

/** "Did it stop too early?" + Continue: the AI goes on from where the text stops (Story tab and Library). */
export function ContinueRow({ s }: { s: Story }) {
  const busy = useApp((x) => x.actionBusy);
  const ready = useApp((x) => isReady(x.state));
  const otherRunning = useApp((x) => x.stories.some((o) => o.id !== s.id && storyRunning(o)));
  const [more, setMore] = useState(false);
  const [moreLength, setMoreLength] = useState("medium");
  const [moreNotes, setMoreNotes] = useState("");
  if (storyRunning(s) || !s.text.trim()) return null;
  return <>
    <div className="row nowrap"><span className="small grow muted">{ready ? "Did it stop too early? The AI can go on from where it ends." : "Start the GPU session to continue this story."}</span>
      <Btn kind="text" icon={PenLine} disabled={busy || !ready || otherRunning} onClick={() => setMore(true)}>Continue</Btn></div>
    {more && (
        <Dialog title="Continue the story" onClose={() => setMore(false)} actions={<>
          <Btn kind="text" onClick={() => setMore(false)}>Cancel</Btn>
          <Btn kind="text" icon={PenLine} onClick={() => { setMore(false); A.continueStory(s.id, moreLength, moreNotes); }}>Continue</Btn>
        </>}>
          <p className="small muted">The AI goes on from exactly where the text stops and brings the story to an ending.</p>
          <span className="small">How much more</span>
          <Chips>{STORY_MORE.map(([id, label, w]) => <Chip key={id} on={moreLength === id} onClick={() => setMoreLength(id)}>{label} (~{w})</Chip>)}</Chips>
          <Field label="What should happen next (optional)" rows={3} value={moreNotes} onChange={setMoreNotes} placeholder="They move to the balcony; end with them watching the sunrise…" />
        </Dialog>
      )}
  </>;
}

export { progressOf, statusText };

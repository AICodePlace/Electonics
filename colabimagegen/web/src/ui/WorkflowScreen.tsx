import { noStories } from "../api";
import { useEffect, useState } from "react";
import { ArrowDown, ArrowUp, BookOpen, Clock, Copy, FolderOpen, Images, ListChecks, Pause, Pencil, Play, RotateCcw, Plus, Save, Square, Trash2, Workflow } from "lucide-react";
import { WfDraft, WfImage, WfRun, WfSaved, familyOf, imageModelsIn, lorasFor, searchLoras, videoModelsIn } from "../api";
import { A, call, errorText, say, useApp } from "../store";
import { currentChatModel, currentPromptModel } from "../store";
import { Btn, Card, Chip, Chips, Dialog, Field, IconBtn, LoraName, LoraSearch, Picker, Slider, Switch, ModelPicker } from "./common";

const EMPTY: WfDraft = { stories: "", images: [], stories_on: true, images_on: true, auto_gpu: true, story_cover: false, story_pictures: false };
const SHAPES: [string, string][] = [["portrait", "Portrait"], ["landscape", "Landscape"], ["square", "Square"]];
const paragraphs = (t: string) => t.split(/\n\s*\n/).map((p) => p.trim()).filter(Boolean);
const running = (r?: WfRun | null) => r?.status === "running" || r?.status === "queued" || r?.status === "scheduled";
const fill = (d: WfDraft): WfDraft => ({ ...EMPTY, ...d, images: (d.images ?? []).map((x) => ({ ...x, kind: x.kind === "video" ? "video" : "image", seconds: x.seconds || 3 })) });
/** "2026-12-19T21:30" for a datetime-local input, in this device's time. */
const localInput = (t: number) => { const x = new Date(t); x.setMinutes(x.getMinutes() - x.getTimezoneOffset()); return x.toISOString().slice(0, 16); };

// The lists are kept in this browser at once and sent to the server a moment later, or right away when you
// leave the tab or close the page; a change not sent yet wins over the server's copy.
const LOCAL = "imagegen.wf_draft";
const VIEW_KEY = "imagegen.wf_view";
let pending: WfDraft | null = null;
let timer: number | undefined;
const local = (): WfDraft | null => { try { const t = localStorage.getItem(LOCAL); return t ? fill(JSON.parse(t) as WfDraft) : null; } catch { return null; } };
function flush() {
  window.clearTimeout(timer);
  const d = pending;
  if (!d) return;
  call((c) => c.saveWorkflowDraft(d)).then(() => { if (pending === d) pending = null; }).catch(() => {});
}
function keep(d: WfDraft) {
  pending = d;
  try { localStorage.setItem(LOCAL, JSON.stringify(d)); } catch { /* full */ }
  window.clearTimeout(timer);
  timer = window.setTimeout(flush, 400);
}
window.addEventListener("pagehide", flush);
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "hidden") flush(); });

/** Workflow: story ideas (one per paragraph), then picture sets, run one after the other on the server.
 *  The lists are kept on the server, so the phone shows the same. */
/** Running first, then waiting (the next to start first), set for later, paused, and the finished ones (newest first). */
const RANK: Record<string, number> = { running: 0, queued: 1, scheduled: 2, paused: 3 };
function byStatus<T extends { status: string }>(runs: T[]): T[] {
  const rank = (r: T) => RANK[r.status] ?? 4;
  return runs.map((r, i) => ({ r, i })).sort((a, b) => rank(a.r) - rank(b.r) || (rank(a.r) === 1 ? b.i - a.i : a.i - b.i)).map((x) => x.r);
}

export function WorkflowScreen() {
  const client = useApp((s) => s.client);
  const mode = useApp((s) => s.mode);
  const [d, setD] = useState<WfDraft | null>(null);
  const [runs, setRuns] = useState<WfRun[]>([]);
  const [editing, setEditing] = useState<{ index: number; item: WfImage; copy?: boolean } | null>(null);
  const [busy, setBusy] = useState(false);
  const [lists, setLists] = useState(false);
  const [later, setLater] = useState(false);
  const [at, setAt] = useState(() => localInput(Date.now() + 3600_000));
  const stories = !noStories(mode);  // no stories in gore mode
  const [view, setViewState] = useState<"build" | "tasks">(() => (localStorage.getItem(VIEW_KEY) === "tasks" ? "tasks" : "build"));
  const setView = (v: "build" | "tasks") => { setViewState(v); localStorage.setItem(VIEW_KEY, v); };

  const loadRuns = () => call((c) => c.workflows()).then(setRuns).catch(() => {});
  useEffect(() => {
    if (!client) return;
    if (pending) { setD(fill(pending)); flush(); } else {
      call((c) => c.workflowDraft()).then((x) => { setD(fill(x)); try { localStorage.setItem(LOCAL, JSON.stringify(x)); } catch { /* full */ } })
        .catch((e) => { setD(local() ?? EMPTY); say("Showing the copy in this browser: " + errorText(e)); });
    }
    loadRuns();
    A.loadAlbums();
    return flush;  // leaving the tab sends what is not saved yet
  }, [client]);
  const watching = runs.filter(running).map((r) => r.id + r.status).join();
  useEffect(() => {
    if (!watching) return;
    const t = window.setInterval(loadRuns, 4000);
    return () => window.clearInterval(t);
  }, [watching]);

  const update = (n: WfDraft) => { setD(n); keep(n); };
  const [runSet, setRunSet] = useState<{ run: WfRun; index: number } | null>(null);  // before the early return: hooks keep their order
  if (!d) return <div className="page"><p className="muted">Loading…</p></div>;

  const ideas = stories && d.stories_on ? paragraphs(d.stories) : [];
  const sets = d.images_on ? d.images : [];
  const pics = sets.filter((x) => x.kind !== "video").reduce((n, x) => n + x.count, 0);
  const clips = sets.filter((x) => x.kind === "video").reduce((n, x) => n + x.count, 0);
  const plural = (n: number, one: string, many: string) => (n ? `${n} ${n === 1 ? one : many}` : "");
  const summary = [plural(ideas.length, "story", "stories"), plural(pics, "picture", "pictures"), plural(clips, "clip", "clips")].filter(Boolean).join(", ");
  const atTime = later ? new Date(at).getTime() : NaN;
  const move = (i: number, by: number) => {
    const k = i + by;
    if (k < 0 || k >= d.images.length) return;
    const images = [...d.images];
    [images[i], images[k]] = [images[k], images[i]];
    update({ ...d, images });
  };
  const run = async () => {
    setBusy(true);
    try {
      const st = useApp.getState();
      const r = await call((c) => c.startWorkflow({
        stories: ideas, images: sets, auto_gpu: d.auto_gpu || later, mode: st.mode, length: st.storyLength,
        story_cover: d.story_cover, story_pictures: d.story_pictures, ...(later ? { at: atTime / 1000 } : {}),
        story_model: currentChatModel()?.name ?? null, prompt_model: currentPromptModel()?.name ?? null,
      }));
      setRuns([r, ...runs]);
      setView("tasks");
      say(later ? `Set for ${new Date(atTime).toLocaleString()}: the server starts it, you can close the app.` : r.status === "queued" ? "Added to the queue: it starts by itself when the run before it ends." : "The workflow is running on the server: you can close the app.");
    } catch (e) { say(errorText(e)); } finally { setBusy(false); }
  };

  const cancel = (r: WfRun) => call((c) => c.cancelWorkflow(r.id)).then(() => loadRuns()).catch((e) => say(errorText(e)));
  const act = (f: (c: NonNullable<typeof client>) => Promise<unknown>, done?: string) =>
    call(f).then(() => { if (done) say(done); loadRuns(); }).catch((e) => say(errorText(e)));
  const active = runs.filter(running);
  const tabs = (
    <div className="segmented" role="tablist">
      <button role="tab" className={view === "build" ? "on" : ""} onClick={() => setView("build")}><Workflow size={18} />Workflow</button>
      <button role="tab" className={view === "tasks" ? "on" : ""} onClick={() => { setView("tasks"); loadRuns(); }}>
        <ListChecks size={18} />Tasks{active.length ? ` (${active.length})` : ""}</button>
    </div>
  );
  if (view === "tasks") return (
    <div className="page">
      {tabs}
      {!runs.length && <p className="body muted">Nothing has run yet. Make a list on the Workflow tab and press Run.</p>}
      {byStatus(runs).map((r) => <RunCard key={r.id} r={r} onCancel={() => cancel(r)}
        onPause={() => act((c) => c.pauseWorkflow(r.id), r.status === "running" ? "It pauses when the set it is on is done." : "Paused.")}
        onStart={() => act((c) => c.resumeWorkflow(r.id), "Started.")}
        onRerun={() => act((c) => c.rerunWorkflow(r.id), "Added again as a new run.")}
        onCopy={() => act((c) => c.copyWorkflow(r.id), "Copied as a new run: it waits until you press Start. Tap a set to change or delete it.")} onSet={(index) => setRunSet({ run: r, index })} />)}
      {runSet && (() => {
        const x = runSet.run.images[runSet.index];
        const editable = x.status === "waiting" && ["running", "queued", "scheduled", "paused"].includes(runSet.run.status);
        return <SetDialog item={{ album: x.album, model: x.model, loras: x.loras, count: x.count, shape: x.shape, prompt: x.prompt, kind: x.kind, seconds: x.seconds || 3, ...(x.exact ? { exact: true, negative: x.negative ?? "" } : {}) }}
          readOnly={!editable} onClose={() => setRunSet(null)}
          onSave={(n) => call((c) => c.editWorkflowSet(runSet.run.id, runSet.index, n)).then(() => { setRunSet(null); say("Set changed."); loadRuns(); }).catch((e) => say(errorText(e)))}
          onDelete={editable ? () => call((c) => c.deleteWorkflowSet(runSet.run.id, runSet.index)).then(() => { setRunSet(null); say("Set deleted."); loadRuns(); }).catch((e) => say(errorText(e))) : undefined} />;
      })()}
    </div>
  );

  return (
    <div className="page">
      {tabs}
      {!!active.length && <p className="small muted">{active.length === 1 ? `A workflow is ${active[0].status === "scheduled" ? "set for later" : active[0].status === "queued" ? "waiting its turn" : "running"}` : `${active.length} workflows are running or waiting`}: see Tasks. A new run waits its turn and starts by itself.</p>}
      <div className="row" style={{ justifyContent: "flex-end" }}>
        <Btn kind="text" icon={FolderOpen} onClick={() => setLists(true)}>Saved workflows</Btn>
      </div>
      {stories && (
        <Card title="Stories" icon={BookOpen} action={<input type="checkbox" className="switch" aria-label="Stories on" checked={d.stories_on} onChange={(e) => update({ ...d, stories_on: e.target.checked })} />}>
          {d.stories_on && <>
            <p className="small muted">One story idea per paragraph. Prompt AI plans each one, then the chat model writes it into your Stories.</p>
            <Field label="" rows={7} value={d.stories} onChange={(v) => update({ ...d, stories: v })}
              placeholder={"Two strangers share a cabin in a snowstorm…\n\nA wedding planner and the best man…"} />
            <p className="small muted">{paragraphs(d.stories).length} stor{paragraphs(d.stories).length === 1 ? "y" : "ies"}</p>
            <Switch on={d.story_cover} onChange={(v) => update({ ...d, story_cover: v })} label="Make a cover for each story" />
            <Switch on={d.story_pictures} onChange={(v) => update({ ...d, story_pictures: v })} label="Make pictures for each story"
              hint="Pictures for the story's scenes, as in the Stories tab." />
          </>}
        </Card>
      )}

      <Card title="Picture and video sets" icon={Images} action={<input type="checkbox" className="switch" aria-label="Picture sets on" checked={d.images_on} onChange={(e) => update({ ...d, images_on: e.target.checked })} />}>
        {d.images_on && <>
          {d.images.length === 0 && <p className="small muted">Each set makes a number of pictures or clips with the model and LoRAs you pick and puts them in an album.</p>}
          {d.images.map((x, i) => (
            <div key={i} className="wf-item">
              <div className="grow" style={{ minWidth: 0 }}>
                <div className="body ellipsis"><b>{x.album || "No album"}</b> · {x.kind === "video" ? `${x.count} clip${x.count === 1 ? "" : "s"} of ${x.seconds} s` : `${x.count} picture${x.count === 1 ? "" : "s"}`}</div>
                <div className="small muted ellipsis">{x.model}{x.loras.length ? " · " + x.loras.map((l) => `${l.name} ${l.weight}${l.keywords?.length ? ` (${l.keywords.join(", ")})` : ""}`).join(", ") : ""}</div>
                <div className="small ellipsis">{x.exact ? "Exact prompt: " : ""}{x.prompt}</div>
              </div>
              <div className="wf-tools">
                <IconBtn icon={ArrowUp} label="Move up" disabled={i === 0} onClick={() => move(i, -1)} />
                <IconBtn icon={ArrowDown} label="Move down" disabled={i === d.images.length - 1} onClick={() => move(i, 1)} />
                <IconBtn icon={Copy} label="Copy into a new set" onClick={() => setEditing({ index: i, item: { ...x, loras: [...x.loras] }, copy: true })} />
                <IconBtn icon={Pencil} label="Edit" onClick={() => setEditing({ index: i, item: x })} />
                <IconBtn icon={Trash2} label="Remove" onClick={() => update({ ...d, images: d.images.filter((_, k) => k !== i) })} />
              </div>
            </div>
          ))}
          <Btn kind="outlined" icon={Plus} full onClick={() => setEditing({ index: -1, item: d.images[d.images.length - 1] ? { ...d.images[d.images.length - 1], prompt: "", exact: undefined, negative: undefined } :
            { album: "", model: "", loras: [], count: 10, shape: "portrait", prompt: "", kind: "image", seconds: 3 } })}>Add set</Btn>
        </>}
      </Card>

      <Card>
        <Switch on={d.auto_gpu} onChange={(v) => update({ ...d, auto_gpu: v })} label="Start the GPU if needed, stop it at the end"
          hint="So you only pay while the workflow runs." />
        <Switch on={later} onChange={setLater} label="Start at a set time" hint="The server starts it then, with the GPU, even with the app closed." />
        {later && <Field label="Start at" type="datetime-local" value={at} onChange={setAt}
          error={!(atTime > Date.now() - 60_000 && atTime < Date.now() + 7 * 86400_000)} hint="Within the next 7 days." />}
        <Btn big full icon={later ? Clock : Play} disabled={busy || (!ideas.length && !sets.length) ||
          (later && !(atTime > Date.now() - 60_000 && atTime < Date.now() + 7 * 86400_000))} onClick={run}>
          {`${later ? "Set" : active.length && !later ? "Add to the queue" : "Run"}${summary ? " · " + summary : ""}`}
        </Btn>
      </Card>

      {lists && <SavedDialog draft={d} onClose={() => setLists(false)} onLoad={(x) => { update(fill(x)); setLists(false); say("Loaded: change it as you like, then Run."); }} />}
      {editing && <SetDialog item={editing.item} copy={editing.copy} onClose={() => setEditing(null)} onSave={(it) => {
        const images = editing.index < 0 ? [...d.images, it] : editing.copy ? [...d.images.slice(0, editing.index + 1), it, ...d.images.slice(editing.index + 1)]
          : d.images.map((x, k) => (k === editing.index ? it : x));
        update({ ...d, images }); setEditing(null);
      }} />}
    </div>
  );
}

const STATUS: Record<string, string> = { paused: "Paused", scheduled: "Set for later", queued: "Waiting its turn", waiting: "Waiting", planning: "Planning", writing: "Writing", making: "Making", done: "Done", error: "Failed", cancelled: "Cancelled" };

/** All the sets together, e.g. "4/17 pictures · 0/2 clips · 5 sets". */
function total(r: WfRun): string {
  const sum = (v: boolean) => r.images.filter(x => (x.kind === "video") === v).reduce((a, x) => [a[0] + x.done, a[1] + x.count], [0, 0]);
  const [pd, pc] = sum(false), [vd, vc] = sum(true);
  return [pc ? `${pd}/${pc} pictures` : "", vc ? `${vd}/${vc} clips` : "", `${r.images.length} sets`].filter(Boolean).join(" · ");
}

function RunCard({ r, onCancel, onPause, onStart, onRerun, onCopy, onSet }: { r: WfRun; onCancel: () => void; onPause: () => void; onStart: () => void; onRerun: () => void; onCopy: () => void; onSet: (index: number) => void }) {
  const title = r.status === "scheduled" ? `Starts ${r.at ? new Date(r.at * 1000).toLocaleString() : "later"}` : r.status === "running" ? "Running" : r.status === "queued" ? "Waiting its turn (starts when the run before it ends)" : r.status === "paused" ? "Paused" : `${r.status === "done" ? "Done" : r.status === "cancelled" ? "Cancelled" : "Failed"} · ${new Date(r.created * 1000).toLocaleString()}`;
  const live = running(r) || r.status === "paused";
  return (
    <Card title={title} icon={Workflow} action={live ? <Btn kind="text" icon={Square} onClick={onCancel}>Cancel</Btn> : undefined}>
      <div className="row" style={{ flexWrap: "wrap", gap: 4 }}>
        {running(r) && <Btn kind="text" icon={Pause} onClick={onPause}>Pause</Btn>}
        {(r.status === "paused" || r.status === "scheduled") && <Btn kind="text" icon={Play} onClick={onStart}>{r.status === "scheduled" ? "Start now" : "Start"}</Btn>}
        <Btn kind="text" icon={RotateCcw} onClick={onRerun}>Rerun</Btn>
        <Btn kind="text" icon={Copy} onClick={onCopy}>Copy to new</Btn>
      </div>
      {r.images.length > 1 && <p className="small"><b>{total(r)}</b></p>}
      {r.step && <p className="small muted">{r.step}</p>}
      {r.error && <p className="small error-text">{r.error}</p>}
      {r.stories.map((x, i) => (
        <div key={"s" + i} className="wf-step">
          <span className={"dot " + x.status} /><span className="grow ellipsis">{x.title ?? x.text}</span>
          <span className="small muted">{STATUS[x.status] ?? x.status}</span>
          {x.extras && <span className="small muted block">{x.extras}</span>}
          {x.error && <span className="small error-text block">{x.error}</span>}
        </div>
      ))}
      {r.images.map((x, i) => (
        <div key={"i" + i} className="wf-step" style={{ cursor: "pointer" }} role="button" tabIndex={0} title="See or change this set"
          onClick={() => onSet(i)} onKeyDown={(e) => { if (e.key === "Enter") onSet(i); }}>
          <span className={"dot " + x.status} /><span className="grow ellipsis">{x.album || "No album"}</span>
          <span className="small muted">{x.done}/{x.count} · {STATUS[x.status] ?? x.status}</span>
          {x.error && <span className="small error-text block">{x.error}</span>}
        </div>
      ))}
    </Card>
  );
}

/** Add or edit a picture set: album (one you have or a new one), model, LoRAs, how many, shape and what they show. */
function SetDialog({ item, copy, readOnly, onClose, onSave, onDelete }: { item: WfImage; copy?: boolean; readOnly?: boolean; onClose: () => void; onSave: (x: WfImage) => void; onDelete?: () => void }) {
  const s = useApp((x) => x.state);
  const mode = useApp((x) => x.mode);
  const albums = useApp((x) => x.albums);
  const [x, setX] = useState<WfImage>(() => {
    const ms = s ? (item.kind === "video" ? videoModelsIn(s, mode) : imageModelsIn(s, mode)) : [];
    return { ...item, model: ms.includes(item.model) || readOnly ? item.model : ms[0] || "" };
  });
  const video = x.kind === "video";
  const models = s ? (video ? videoModelsIn(s, mode) : imageModelsIn(s, mode)) : [];
  const kindTo = (k: "image" | "video") => {
    if (!s || k === x.kind) return;
    const ms = k === "video" ? videoModelsIn(s, mode) : imageModelsIn(s, mode);
    const m = ms[0] || "";
    setX({ ...x, kind: k, model: m, loras: x.loras.filter((l) => lorasFor(s, m, mode).some((q) => q.name === l.name)) });
  };
  const known = albums.some((a) => a.name === x.album);
  const [fresh, setFresh] = useState(!known && !!x.album);
  const loras = s ? lorasFor(s, x.model, mode) : [];
  const [q, setQ] = useState("");
  const shown = searchLoras(loras, q, (k) => x.loras.some((l) => l.name === k));
  const ok = (!fresh || x.album.trim()) && x.model && x.prompt.trim() && x.count >= 1;
  const NEW = "\u0000new";
const NO_ALBUM = "\u0000no album";
  return (
    <Dialog title={readOnly ? "Set (it has started, so it can't be changed)" : copy ? "Copy of set: change it, then Save" : item.prompt ? "Edit set" : "Add set"} wide onClose={onClose} actions={readOnly ? <Btn kind="text" onClick={onClose}>Close</Btn> : <>
      {onDelete && <Btn kind="text" icon={Trash2} onClick={() => { if (confirm("Delete this set from the workflow?")) onDelete(); }}>Delete set</Btn>}
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn disabled={!ok} onClick={() => onSave({ ...x, album: x.album.trim(), prompt: x.prompt.trim(), loras: x.loras.filter((l) => loras.some((k) => k.name === l.name)) })}>{copy ? "Add as new set" : "Save"}</Btn>
    </>}>
      <div className="col" style={{ gap: 12 }}>
        <Chips><Chip on={!video} onClick={() => kindTo("image")}>Pictures</Chip><Chip on={video} onClick={() => kindTo("video")}>Video clips</Chip></Chips>
        {video && models.length === 0 && <p className="small error-text">No video model on the server yet.</p>}
        <Picker label="Album" value={fresh ? NEW : x.album || NO_ALBUM} options={[NO_ALBUM, NEW, ...albums.map((a) => a.name)]}
          text={(n) => (n === NEW ? "New album…" : n === NO_ALBUM ? "No album (Sort files them later)" : `${n} (${albums.find((a) => a.name === n)?.count ?? 0})`)}
          onPick={(n) => { if (n === NEW) { setFresh(true); setX({ ...x, album: "" }); } else { setFresh(false); setX({ ...x, album: n === NO_ALBUM ? "" : n }); } }} />
        {fresh && <Field label="New album name" value={x.album} onChange={(v) => setX({ ...x, album: v })} placeholder="Beach days" autoFocus />}
        {s && <ModelPicker label="Model" value={x.model} options={models} family={(m) => familyOf(s, m) ?? s.models[m]}
          onPick={(m) => setX({ ...x, model: m, loras: x.loras.filter((l) => lorasFor(s, m, mode).some((k) => k.name === l.name)) })} />}
        {x.model && loras.length === 0 && <p className="small muted">No LoRAs on the server for this model{video ? " (video LoRAs are made for one video model)" : ""}.</p>}
        {loras.length > 0 && <div className="col">
          <span className="field-label">LoRAs{x.loras.length ? ` · ${x.loras.length} on` : ""} (up to 4)</span>
          <LoraSearch value={q} onChange={setQ} shown={shown.length} total={loras.length} />
          <div className="wf-loras">
            {shown.map((l) => {
              const on = x.loras.find((k) => k.name === l.name);
              return (
                <div key={l.name} className="col">
                  <label className="row nowrap" style={{ cursor: "pointer" }}>
                    <input type="checkbox" className="checkbox" checked={!!on} disabled={!on && x.loras.length >= 4} onChange={(e) =>
                      setX({ ...x, loras: e.target.checked ? [...x.loras, { name: l.name, weight: l.defaultWeight, keywords: [] }] : x.loras.filter((k) => k.name !== l.name) })} />
                    <LoraName name={l.name} words={l.triggerWords} on={!!on} />
                    {on && <span className="label">{on.weight.toFixed(2)}</span>}
                  </label>
                  {on && <div className="indent"><Slider value={on.weight} min={0.2} max={1.2} step={0.05}
                    onChange={(v) => setX({ ...x, loras: x.loras.map((k) => (k.name === l.name ? { ...k, weight: Math.round(v * 20) / 20 } : k)) })} /></div>}
                  {on && l.triggerWords.length > 0 && <div className="indent col" style={{ gap: 4 }}>
                    <span className="small muted">Keywords to use (none ticked: picked for you)</span>
                    <Chips wrap>{l.triggerWords.map((w) => { const has = (on.keywords ?? []).includes(w); return <Chip key={w} on={has} onClick={() => setX({ ...x, loras: x.loras.map((k) => k.name !== l.name ? k
                      : { ...k, keywords: has ? (k.keywords ?? []).filter((q) => q !== w) : [...(k.keywords ?? []), w] }) })}>{w}</Chip>; })}</Chips>
                  </div>}
                </div>
              );
            })}
          </div>
        </div>}
        <div className="col"><span className="field-label">{video ? "Clips" : "Pictures"}: {x.count}</span>
          <Slider value={x.count} min={1} max={50} step={1} onChange={(v) => setX({ ...x, count: Math.round(v) })} /></div>
        {video && <div className="col"><span className="field-label">Length: {x.seconds} s</span>
          <Slider value={x.seconds} min={2} max={5} step={1} onChange={(v) => setX({ ...x, seconds: Math.round(v) })} /></div>}
        <div className="col"><span className="field-label">Shape</span>
          <Chips>{SHAPES.map(([k, l]) => <Chip key={k} on={x.shape === k} onClick={() => setX({ ...x, shape: k })}>{l}</Chip>)}</Chips></div>
        {x.exact ? <>
          <Field label="Prompt (made as it is)" rows={5} value={x.prompt} onChange={(v) => setX({ ...x, prompt: v })} />
          <Field label="Avoid (negative prompt)" rows={2} value={x.negative ?? ""} onChange={(v) => setX({ ...x, negative: v })} />
          <p className="small muted">A finished prompt from Prompt AI → Complex: each {video ? "clip" : "picture"} is made from it as it is, with a new seed.</p>
        </> : <>
          <Field label={video ? "What the clips show" : "What the pictures show"} rows={4} value={x.prompt} onChange={(v) => setX({ ...x, prompt: v })}
            placeholder="summer dresses on a beach at sunset, candid, natural light" />
          <p className="small muted">Prompt AI writes a different prompt for each {video ? "clip" : "picture"} from this, with your model and LoRAs.</p>
        </>}
      </div>
    </Dialog>
  );
}

/** Named Workflow lists kept on the server: save what is on the screen, load one back, delete. */
function SavedDialog({ draft, onClose, onLoad }: { draft: WfDraft; onClose: () => void; onLoad: (d: WfDraft) => void }) {
  const [list, setList] = useState<WfSaved[] | null>(null);
  const [name, setName] = useState("");
  const reload = () => call((c) => c.savedWorkflows()).then(setList).catch((e) => { setList([]); say(errorText(e)); });
  useEffect(() => { reload(); }, []);
  const save = () => call((c) => c.saveWorkflow(name.trim(), draft)).then(() => { say("Saved."); setName(""); reload(); }).catch((e) => say(errorText(e)));
  const count = (x: WfDraft) => {
    const n = paragraphs(x.stories).length;
    return [n ? `${n} stor${n === 1 ? "y" : "ies"}` : "", x.images.length ? `${x.images.length} set${x.images.length === 1 ? "" : "s"}` : ""].filter(Boolean).join(", ") || "empty";
  };
  return (
    <Dialog title="Saved workflows" wide onClose={onClose} actions={<Btn kind="text" onClick={onClose}>Close</Btn>}>
      <div className="col" style={{ gap: 12 }}>
        <div className="row nowrap" style={{ alignItems: "flex-end" }}>
          <div className="grow"><Field label="Save what is on the screen as" value={name} onChange={setName} onEnter={() => name.trim() && save()} placeholder="Weekend batch" /></div>
          <Btn icon={Save} disabled={!name.trim()} onClick={save}>Save</Btn>
        </div>
        <p className="small muted">A name you already used replaces that one.</p>
        {list === null && <p className="small muted">Loading…</p>}
        {list?.length === 0 && <p className="small muted">Nothing saved yet.</p>}
        {list?.map((x) => (
          <div key={x.id} className="wf-item">
            <div className="grow" style={{ minWidth: 0 }}>
              <div className="body ellipsis"><b>{x.name}</b></div>
              <div className="small muted ellipsis">{count(x.draft)} · {new Date(x.updated * 1000).toLocaleDateString()}</div>
            </div>
            <Btn kind="outlined" onClick={() => onLoad(x.draft)}>Load</Btn>
            <IconBtn icon={Trash2} label="Delete" onClick={() => { if (confirm(`Delete "${x.name}"?`)) call((c) => c.deleteSavedWorkflow(x.id)).then(reload).catch((e) => say(errorText(e))); }} />
          </div>
        ))}
      </div>
    </Dialog>
  );
}

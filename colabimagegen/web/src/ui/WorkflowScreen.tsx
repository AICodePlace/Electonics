import { useEffect, useState } from "react";
import { BookOpen, Images, Pencil, Play, Plus, Square, Trash2, Workflow } from "lucide-react";
import { WfDraft, WfImage, WfRun, familyLabel, familyOf, imageModelsIn, lorasFor } from "../api";
import { A, call, errorText, say, useApp } from "../store";
import { currentChatModel, currentPromptModel } from "../store";
import { Btn, Card, Chip, Chips, Dialog, Field, IconBtn, LoraName, Picker, Slider, Switch } from "./common";

const EMPTY: WfDraft = { stories: "", images: [], stories_on: true, images_on: true, auto_gpu: true };
const SHAPES: [string, string][] = [["portrait", "Portrait"], ["landscape", "Landscape"], ["square", "Square"]];
const paragraphs = (t: string) => t.split(/\n\s*\n/).map((p) => p.trim()).filter(Boolean);
const running = (r?: WfRun | null) => r?.status === "running";

// The lists are kept in this browser at once and sent to the server a moment later, or right away when you
// leave the tab or close the page; a change not sent yet wins over the server's copy.
const LOCAL = "imagegen.wf_draft";
let pending: WfDraft | null = null;
let timer: number | undefined;
const local = (): WfDraft | null => { try { const t = localStorage.getItem(LOCAL); return t ? (JSON.parse(t) as WfDraft) : null; } catch { return null; } };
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
export function WorkflowScreen() {
  const client = useApp((s) => s.client);
  const mode = useApp((s) => s.mode);
  const [d, setD] = useState<WfDraft | null>(null);
  const [runs, setRuns] = useState<WfRun[]>([]);
  const [editing, setEditing] = useState<{ index: number; item: WfImage } | null>(null);
  const [busy, setBusy] = useState(false);
  const stories = mode !== "horror";  // no stories in horror mode

  const loadRuns = () => call((c) => c.workflows()).then(setRuns).catch(() => {});
  useEffect(() => {
    if (!client) return;
    if (pending) { setD(pending); flush(); } else {
      call((c) => c.workflowDraft()).then((x) => { setD(x); try { localStorage.setItem(LOCAL, JSON.stringify(x)); } catch { /* full */ } })
        .catch((e) => { setD(local() ?? EMPTY); say("Showing the copy in this browser: " + errorText(e)); });
    }
    loadRuns();
    A.loadAlbums();
    return flush;  // leaving the tab sends what is not saved yet
  }, [client]);
  const last = runs[0] ?? null;
  useEffect(() => {
    if (!running(last)) return;
    const t = window.setInterval(loadRuns, 4000);
    return () => window.clearInterval(t);
  }, [last?.id, last?.status]);

  const update = (n: WfDraft) => { setD(n); keep(n); };
  if (!d) return <div className="page"><p className="muted">Loading…</p></div>;

  const ideas = stories && d.stories_on ? paragraphs(d.stories) : [];
  const sets = d.images_on ? d.images : [];
  const total = sets.reduce((n, x) => n + x.count, 0);
  const run = async () => {
    setBusy(true);
    try {
      const st = useApp.getState();
      const r = await call((c) => c.startWorkflow({
        stories: ideas, images: sets, auto_gpu: d.auto_gpu, mode: st.mode, length: st.storyLength,
        story_model: currentChatModel()?.name ?? null, prompt_model: currentPromptModel()?.name ?? null,
      }));
      setRuns([r, ...runs]);
      say("The workflow is running on the server: you can close the app.");
    } catch (e) { say(errorText(e)); } finally { setBusy(false); }
  };

  return (
    <div className="page">
      {stories && (
        <Card title="Stories" icon={BookOpen} action={<input type="checkbox" className="switch" aria-label="Stories on" checked={d.stories_on} onChange={(e) => update({ ...d, stories_on: e.target.checked })} />}>
          {d.stories_on && <>
            <p className="small muted">One story idea per paragraph. Prompt AI plans each one, then the chat model writes it into your Stories.</p>
            <Field label="" rows={7} value={d.stories} onChange={(v) => update({ ...d, stories: v })}
              placeholder={"Two strangers share a cabin in a snowstorm…\n\nA wedding planner and the best man…"} />
            <p className="small muted">{paragraphs(d.stories).length} stor{paragraphs(d.stories).length === 1 ? "y" : "ies"}</p>
          </>}
        </Card>
      )}

      <Card title="Picture sets" icon={Images} action={<input type="checkbox" className="switch" aria-label="Picture sets on" checked={d.images_on} onChange={(e) => update({ ...d, images_on: e.target.checked })} />}>
        {d.images_on && <>
          {d.images.length === 0 && <p className="small muted">Each set makes a number of pictures with the model and LoRAs you pick and puts them in an album.</p>}
          {d.images.map((x, i) => (
            <div key={i} className="wf-item">
              <div className="grow" style={{ minWidth: 0 }}>
                <div className="body ellipsis"><b>{x.album}</b> · {x.count} picture{x.count === 1 ? "" : "s"}</div>
                <div className="small muted ellipsis">{x.model}{x.loras.length ? " · " + x.loras.map((l) => `${l.name} ${l.weight}`).join(", ") : ""}</div>
                <div className="small ellipsis">{x.prompt}</div>
              </div>
              <IconBtn icon={Pencil} label="Edit" onClick={() => setEditing({ index: i, item: x })} />
              <IconBtn icon={Trash2} label="Remove" onClick={() => update({ ...d, images: d.images.filter((_, k) => k !== i) })} />
            </div>
          ))}
          <Btn kind="outlined" icon={Plus} full onClick={() => setEditing({ index: -1, item: d.images[d.images.length - 1] ? { ...d.images[d.images.length - 1], prompt: "" } :
            { album: "", model: "", loras: [], count: 10, shape: "portrait", prompt: "" } })}>Add picture set</Btn>
        </>}
      </Card>

      <Card>
        <Switch on={d.auto_gpu} onChange={(v) => update({ ...d, auto_gpu: v })} label="Start the GPU if needed, stop it at the end"
          hint="So you only pay while the workflow runs." />
        <Btn big full icon={Play} disabled={busy || running(last) || (!ideas.length && !sets.length)} onClick={run}>
          {running(last) ? "Running…" : `Run · ${ideas.length ? `${ideas.length} stor${ideas.length === 1 ? "y" : "ies"}` : ""}${ideas.length && total ? ", " : ""}${total ? `${total} picture${total === 1 ? "" : "s"}` : ""}` || "Run"}
        </Btn>
      </Card>

      {last && <RunCard r={last} onCancel={() => call((c) => c.cancelWorkflow(last.id)).then(() => loadRuns()).catch((e) => say(errorText(e)))} />}
      {editing && <SetDialog item={editing.item} onClose={() => setEditing(null)} onSave={(it) => {
        const images = editing.index < 0 ? [...d.images, it] : d.images.map((x, k) => (k === editing.index ? it : x));
        update({ ...d, images }); setEditing(null);
      }} />}
    </div>
  );
}

const STATUS: Record<string, string> = { waiting: "Waiting", planning: "Planning", writing: "Writing", making: "Making", done: "Done", error: "Failed", cancelled: "Cancelled" };

function RunCard({ r, onCancel }: { r: WfRun; onCancel: () => void }) {
  const title = r.status === "running" ? "Running" : r.status === "done" ? "Last run: done" : r.status === "cancelled" ? "Last run: cancelled" : "Last run: failed";
  return (
    <Card title={title} icon={Workflow} action={r.status === "running" ? <Btn kind="text" icon={Square} onClick={onCancel}>Cancel</Btn> : undefined}>
      {r.step && <p className="small muted">{r.step}</p>}
      {r.error && <p className="small error-text">{r.error}</p>}
      {r.stories.map((x, i) => (
        <div key={"s" + i} className="wf-step">
          <span className={"dot " + x.status} /><span className="grow ellipsis">{x.title ?? x.text}</span>
          <span className="small muted">{STATUS[x.status] ?? x.status}</span>
          {x.error && <span className="small error-text block">{x.error}</span>}
        </div>
      ))}
      {r.images.map((x, i) => (
        <div key={"i" + i} className="wf-step">
          <span className={"dot " + x.status} /><span className="grow ellipsis">{x.album}</span>
          <span className="small muted">{x.done}/{x.count} · {STATUS[x.status] ?? x.status}</span>
          {x.error && <span className="small error-text block">{x.error}</span>}
        </div>
      ))}
    </Card>
  );
}

/** Add or edit a picture set: album (one you have or a new one), model, LoRAs, how many, shape and what they show. */
function SetDialog({ item, onClose, onSave }: { item: WfImage; onClose: () => void; onSave: (x: WfImage) => void }) {
  const s = useApp((x) => x.state);
  const mode = useApp((x) => x.mode);
  const albums = useApp((x) => x.albums);
  const models = s ? imageModelsIn(s, mode) : [];
  const [x, setX] = useState<WfImage>({ ...item, model: item.model || models[0] || "" });
  const known = albums.some((a) => a.name === x.album);
  const [fresh, setFresh] = useState(!known && !!item.album);
  const loras = s ? lorasFor(s, x.model, mode) : [];
  const ok = x.album.trim() && x.model && x.prompt.trim() && x.count >= 1;
  const NEW = "\u0000new";
  return (
    <Dialog title={item.prompt ? "Edit picture set" : "Add picture set"} wide onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn disabled={!ok} onClick={() => onSave({ ...x, album: x.album.trim(), prompt: x.prompt.trim(), loras: x.loras.filter((l) => loras.some((k) => k.name === l.name)) })}>Save</Btn>
    </>}>
      <div className="col" style={{ gap: 12 }}>
        <Picker label="Album" value={fresh ? NEW : x.album} options={[NEW, ...albums.map((a) => a.name)]}
          text={(n) => (n === NEW ? "New album…" : `${n} (${albums.find((a) => a.name === n)?.count ?? 0})`)}
          onPick={(n) => { if (n === NEW) { setFresh(true); setX({ ...x, album: "" }); } else { setFresh(false); setX({ ...x, album: n }); } }} />
        {fresh && <Field label="New album name" value={x.album} onChange={(v) => setX({ ...x, album: v })} placeholder="Beach days" autoFocus />}
        {s && <Picker label="Model" value={x.model} options={models} text={(m) => `${m}  (${familyLabel(familyOf(s, m) ?? s.models[m])})`}
          onPick={(m) => setX({ ...x, model: m, loras: x.loras.filter((l) => lorasFor(s, m, mode).some((k) => k.name === l.name)) })} />}
        {loras.length > 0 && <div className="col">
          <span className="field-label">LoRAs{x.loras.length ? ` · ${x.loras.length} on` : ""} (up to 4)</span>
          <div className="wf-loras">
            {loras.map((l) => {
              const on = x.loras.find((k) => k.name === l.name);
              return (
                <div key={l.name} className="col">
                  <label className="row nowrap" style={{ cursor: "pointer" }}>
                    <input type="checkbox" className="checkbox" checked={!!on} disabled={!on && x.loras.length >= 4} onChange={(e) =>
                      setX({ ...x, loras: e.target.checked ? [...x.loras, { name: l.name, weight: l.defaultWeight }] : x.loras.filter((k) => k.name !== l.name) })} />
                    <LoraName name={l.name} words={l.triggerWords} on={!!on} />
                    {on && <span className="label">{on.weight.toFixed(2)}</span>}
                  </label>
                  {on && <div className="indent"><Slider value={on.weight} min={0.2} max={1.2} step={0.05}
                    onChange={(v) => setX({ ...x, loras: x.loras.map((k) => (k.name === l.name ? { ...k, weight: Math.round(v * 20) / 20 } : k)) })} /></div>}
                </div>
              );
            })}
          </div>
        </div>}
        <div className="col"><span className="field-label">Pictures: {x.count}</span>
          <Slider value={x.count} min={1} max={50} step={1} onChange={(v) => setX({ ...x, count: Math.round(v) })} /></div>
        <div className="col"><span className="field-label">Shape</span>
          <Chips>{SHAPES.map(([k, l]) => <Chip key={k} on={x.shape === k} onClick={() => setX({ ...x, shape: k })}>{l}</Chip>)}</Chips></div>
        <Field label="What the pictures show" rows={4} value={x.prompt} onChange={(v) => setX({ ...x, prompt: v })}
          placeholder="summer dresses on a beach at sunset, candid, natural light" />
        <p className="small muted">Prompt AI writes a different prompt for each picture from this, with your model and LoRAs.</p>
      </div>
    </Dialog>
  );
}

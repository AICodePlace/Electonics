import { useEffect, useRef, useState } from "react";
import { Ban, Dumbbell, ImagePlus, Pencil, Play, Plus, Trash2, X } from "lucide-react";
import { useApp, say, errorText } from "../store";
import { ApiClient, GPU_DEFAULTS, ServerState, TRAIN_RUNNING, Train, TrainFields, isReady } from "../api";
import { Btn, Card, Chip, Chips, Dialog, Field, IconBtn, Progress, Spinner, ModelPicker } from "./common";

/** Seconds per training step at 1024 px, by GPU (rough, measured on similar setups). */
const SEC_PER_STEP: Record<string, number> = { T4: 3.0, L4: 1.3, A100: 0.7, "A100-80": 0.7 };
const STRENGTHS: [string, string][] = [["quick", "Quick"], ["normal", "Normal"], ["strong", "Strong"]];
const CATEGORIES: [string, string][] = [["sex", "Sex"], ["bdsm", "BDSM"], ["hentai", "Hentai"], ["presex", "PreSex"], ["ansex", "AnSex"], ["hesex", "HeSex"], ["any", "Any"]];

const sdxlModels = (s: ServerState | null) => (s ? Object.keys(s.models).filter((m) => s.models[m] === "sdxl") : []);

/** Where to train: a Colab GPU of its own (stopped when done) or the main one. */
const TRAIN_GPUS: [string, string][] = [["L4", "Own L4"], ["T4", "Own T4"], ["A100", "Own A100"], ["main", "Main GPU"]];
const GPU_KEY = "imagegen.train_gpu";

function minutes(s: ServerState | null, t: Train, gpu: string) {
  const g = gpu === "main" ? s?.gpu ?? "L4" : gpu;
  const per = (SEC_PER_STEP[g] ?? 1.3) * (t.resolution === 768 ? 0.6 : 1);
  // + loading the model and the pictures; a GPU of its own also starts and installs first
  return Math.round((t.steps * per) / 60) + 5 + (gpu === "main" ? 0 : 8);
}
const fmtMin = (min: number) => min < 60 ? `about ${min} min` : `about ${Math.floor(min / 60)} h ${min % 60} min`;

function estimate(s: ServerState | null, t: Train, gpu: string) {
  const min = minutes(s, t, gpu);
  if (gpu === "main") return `${fmtMin(min)} on ${s?.gpu ?? "the GPU"}`;
  const cu = parseFloat((GPU_DEFAULTS.find((g) => g.id === gpu)?.cuPerHour ?? "1.7").split("–").pop()!);
  return `${fmtMin(min)} on its own ${gpu}, about ${Math.max(1, Math.round((cu * min) / 60))} CU`;
}

const fmtEta = (s: number) => s < 60 ? "under a minute" : s < 3600 ? `${Math.round(s / 60)} min` : `${Math.floor(s / 3600)} h ${Math.round((s % 3600) / 60)} min`;

/** GPU tab → Train: your own LoRAs from your pictures. They join the catalog when done. */
export function TrainScreen() {
  const s = useApp((x) => x.state);
  const client = useApp((x) => x.client);
  const [trains, setTrains] = useState<Train[] | null>(null);
  const [editing, setEditing] = useState<Train | "new" | null>(null);
  const refresh = async () => { if (client) try { setTrains(await client.trains()); } catch (e) { say(errorText(e)); } };
  useEffect(() => {
    refresh();
    const t = setInterval(refresh, 5000);
    return () => clearInterval(t);
  }, [client]);  // eslint-disable-line react-hooks/exhaustive-deps
  const put = (t: Train) => setTrains((l) => [t, ...(l ?? []).filter((x) => x.id !== t.id)].sort((a, b) => b.created - a.created));

  return <>
    <Card title="Train your own LoRA" icon={Dumbbell}>
      <p className="small muted">Teach an SDXL, Pony or Illustrious model a look, an outfit, a pose or an original character from your own pictures. 20–50 sharp, varied pictures work best (at least 5). It trains on a Colab GPU of its own (an L4 is enough, about 1–2 hours), stopped by itself when done, so you keep making pictures and stories meanwhile; or on the main GPU. The LoRA lands in your catalog with its trigger word.</p>
      <p className="small muted">Only pictures you have the right to use, every person an adult, and no real, identifiable person without their consent.</p>
      <Btn full icon={Plus} disabled={!client} onClick={() => setEditing("new")}>New LoRA</Btn>
    </Card>
    {trains == null ? <Spinner /> : trains.map((t) => <TrainCard key={t.id} t={t} s={s} client={client!} put={put} onEdit={() => setEditing(t)}
      onGone={() => setTrains((l) => (l ?? []).filter((x) => x.id !== t.id))} />)}
    {editing && <TrainDialog s={s} start={editing === "new" ? null : editing} onClose={() => setEditing(null)}
      onSaved={(t) => { put(t); setEditing(null); }} client={client!} />}
  </>;
}

function TrainDialog({ s, start, onClose, onSaved, client }: { s: ServerState | null; start: Train | null; onClose: () => void; onSaved: (t: Train) => void; client: ApiClient }) {
  const models = sdxlModels(s);
  const [f, setF] = useState<TrainFields>(start ? { name: start.name, trigger: start.trigger, caption: start.caption, model: start.model,
    strength: start.strength, rank: start.rank, resolution: start.resolution, category: start.category }
    : { name: "", trigger: "", caption: "", model: s?.defaultModel && models.includes(s.defaultModel) ? s.defaultModel : models[0] ?? "", strength: "normal", rank: 16, resolution: 1024, category: "sex" });
  const [more, setMore] = useState(false);
  const [busy, setBusy] = useState(false);
  const up = (p: TrainFields) => setF({ ...f, ...p });
  const save = async () => {
    setBusy(true);
    try { onSaved(start ? await client.editTrain(start.id, f) : await client.newTrain(f)); } catch (e) { say(errorText(e)); } finally { setBusy(false); }
  };
  return (
    <Dialog title={start ? "Edit the LoRA" : "New LoRA"} onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn disabled={busy || !f.name?.trim() || !f.trigger?.trim() || !f.model} onClick={save}>{start ? "Save" : "Create"}</Btn>
    </>}>
      <Field label="Name (as it shows in the catalog)" value={f.name ?? ""} onChange={(v) => up({ name: v })} placeholder="red-latex" />
      <Field label="Trigger word (a made-up word that switches it on)" value={f.trigger ?? ""} onChange={(v) => up({ trigger: v.replace(/\s/g, "") })} placeholder="r3dl4tex" />
      <Field label="What the pictures show (the caption every picture gets)" rows={2} value={f.caption ?? ""} onChange={(v) => up({ caption: v })} placeholder="a woman of 30 in a red latex catsuit" />
      {models.length ? <ModelPicker label="Train on" value={f.model ?? ""} options={models} family={(m) => s?.modelFamilies[m]} onPick={(m) => up({ model: m })} />
        : <p className="small err">There is no SDXL, Pony or Illustrious model in the catalog.</p>}
      <p className="small muted">The LoRA works best with models of the same kind (SDXL, Pony or Illustrious).</p>
      <span className="small">How hard to train</span>
      <Chips>{STRENGTHS.map(([id, l]) => <Chip key={id} on={f.strength === id} onClick={() => up({ strength: id })}>{l}</Chip>)}</Chips>
      <span className="small">Shows in mode</span>
      <Chips>{CATEGORIES.map(([id, l]) => <Chip key={id} on={f.category === id} onClick={() => up({ category: id })}>{l}</Chip>)}</Chips>
      <div><Btn kind="text" onClick={() => setMore(!more)}>{more ? "Fewer options" : "More options"}</Btn></div>
      {more && <>
        <span className="small">Rank (detail it can learn; bigger file)</span>
        <Chips>{[8, 16, 32].map((r) => <Chip key={r} on={f.rank === r} onClick={() => up({ rank: r })}>{r}</Chip>)}</Chips>
        <span className="small">Resolution</span>
        <Chips>{[768, 1024].map((r) => <Chip key={r} on={f.resolution === r} onClick={() => up({ resolution: r })}>{r} px{r === 768 ? " (faster)" : ""}</Chip>)}</Chips>
      </>}
    </Dialog>
  );
}

function TrainCard({ t, s, client, put, onEdit, onGone }: { t: Train; s: ServerState | null; client: ApiClient; put: (t: Train) => void; onEdit: () => void; onGone: () => void }) {
  const [uploading, setUploading] = useState<string | null>(null);
  const [caption, setCaption] = useState<string | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const file = useRef<HTMLInputElement>(null);
  const running = TRAIN_RUNNING.includes(t.status);
  const editable = !running;
  const ready = isReady(s);
  const otherBusy = useApp((x) => x.actionBusy);
  const [gpu, setGpuState] = useState(() => localStorage.getItem(GPU_KEY) ?? "L4");
  const setGpu = (g: string) => { setGpuState(g); localStorage.setItem(GPU_KEY, g); };
  const main = gpu === "main";

  const addFiles = async (files: FileList | null) => {
    if (!files?.length) return;
    let n = 0, last: Train | null = null;
    for (const f of Array.from(files)) {
      setUploading(`Uploading ${++n} of ${files.length}…`);
      try { last = await client.addTrainImage(t.id, f); put(last); } catch (e) { say(`${f.name}: ${errorText(e)}`); }
    }
    setUploading(null);
    if (file.current) file.current.value = "";
  };
  const run = async (f: () => Promise<Train | void>) => { try { const r = await f(); if (r) put(r); } catch (e) { say(errorText(e)); } };

  const statusText = ({
    draft: `Draft · ${t.imageCount} picture${t.imageCount === 1 ? "" : "s"}`,
    starting: "Starting its own GPU…", uploading: "Sending the pictures to the GPU…",
    preparing: t.progress ? t.progress.charAt(0).toUpperCase() + t.progress.slice(1) + "…" : "Getting ready…", loading: "Loading the model…",
    caching: "Reading the pictures…", training: `Training: step ${t.step} of ${t.total ?? t.steps}` + (t.etaS != null ? ` · ${fmtEta(t.etaS)} left` : ""),
    saving: "Saving the LoRA…", done: t.partial ? `Stopped early, saved: ${t.lora}` : `Done: ${t.lora} is in your catalog`,
    cancelled: "Stopped before it learned anything", error: `Failed: ${t.error ?? ""}`,
  } as Record<string, string>)[t.status] ?? t.status;

  return (
    <Card title={`${t.name} · ${t.trigger}`}>
      <p className={"small " + (t.status === "error" ? "err" : t.status === "done" ? "ok" : "muted")}>{statusText}</p>
      {running && <>
        <Progress value={t.status === "training" && t.total ? t.step / t.total : undefined} />
        {t.progress && t.status !== "preparing" && <p className="small muted">{t.progress}</p>}
        {t.gpu !== "main" && <p className="tiny muted">On a {t.gpu} of its own: it is stopped by itself when the training ends. Your main GPU stays free for pictures and stories.</p>}
        {t.loss != null && <p className="tiny muted">Loss {t.loss.toFixed(3)} (lower is better; it wobbles)</p>}
        <Btn kind="outlined" icon={Ban} onClick={() => run(() => client.cancelTrain(t.id))}>Stop (keeps what it learned)</Btn>
      </>}
      {t.status === "done" && <p className="small muted">Put <b>{t.trigger}</b> in your prompt and turn on the LoRA <b>{t.lora}</b> (about 0.8) in Create or Multi.</p>}
      <p className="small muted">Trains on {t.model} · {t.strength} ({t.steps} steps) · rank {t.rank} · {t.resolution} px</p>
      {t.caption && <p className="small">Caption: {t.trigger}, {t.caption}</p>}
      <div className="row" style={{ gap: 6 }}>
        {t.images.map((f) => <TrainThumb key={f} client={client} id={t.id} file={f} captioned={!!t.captions[f]}
          onClick={editable ? () => setCaption(f) : undefined}
          onRemove={editable ? () => run(() => client.removeTrainImage(t.id, f)) : undefined} />)}
      </div>
      {editable && t.status !== "done" && <>
        <input ref={file} type="file" accept="image/*" multiple hidden onChange={(e) => addFiles(e.target.files)} />
        {uploading ? <p className="small">{uploading}</p> :
          <Btn kind="outlined" icon={ImagePlus} full onClick={() => file.current?.click()}>Add pictures</Btn>}
        <p className="tiny muted">Tap a picture to give it its own caption (what is different in it).</p>
        <span className="small">Train on</span>
        <Chips>{TRAIN_GPUS.map(([id, l]) => <Chip key={id} on={gpu === id} onClick={() => setGpu(id)}>{l}</Chip>)}</Chips>
        <p className="tiny muted">{main ? "The main GPU: its image model is unloaded while it trains, so pictures, videos, stories and chat wait."
          : `A separate Colab ${gpu} just for the training (its own compute units), stopped by itself when done. You keep making pictures and stories on the main GPU.`}</p>
        {!main && s?.state && ["ready", "starting"].includes(s.state) && <p className="small err">Your main GPU is running: Colab may allow only one GPU at a time and refuse the training's own {gpu}. Stop the main GPU on Server first, or choose Main GPU.</p>}
        <Btn big full icon={Play} disabled={(main && (!ready || otherBusy)) || t.imageCount < 5 || !!uploading}
          onClick={() => run(() => client.startTrain(t.id, gpu))}>
          {main && !ready ? "Start the GPU to train" : t.imageCount < 5 ? `Add at least ${5 - t.imageCount} more` : `Train · ${estimate(s, t, gpu)}`}
        </Btn>
      </>}
      {editable && <div className="row nowrap">
        {t.status !== "done" && <Btn kind="text" icon={Pencil} onClick={onEdit}>Edit</Btn>}
        <span className="grow" />
        <Btn kind="text" icon={Trash2} onClick={() => setConfirmDelete(true)}>{t.status === "done" ? "Delete the pictures" : "Delete"}</Btn>
      </div>}
      {caption && <CaptionDialog t={t} file={caption} client={client} onClose={() => setCaption(null)} onSaved={(n) => { put(n); setCaption(null); }} />}
      {confirmDelete && (
        <Dialog title={`Delete ${t.name}?`} onClose={() => setConfirmDelete(false)} actions={<>
          <Btn kind="text" onClick={() => setConfirmDelete(false)}>Cancel</Btn>
          <Btn kind="danger" onClick={async () => { setConfirmDelete(false); try { await client.deleteTrain(t.id); onGone(); } catch (e) { say(errorText(e)); } }}>Delete</Btn>
        </>}><p className="body">The pictures uploaded for it are deleted from your server.{t.lora ? ` The LoRA ${t.lora} stays in your catalog.` : ""}</p></Dialog>
      )}
    </Card>
  );
}

function TrainThumb({ client, id, file, captioned, onClick, onRemove }: { client: ApiClient; id: string; file: string; captioned: boolean; onClick?: () => void; onRemove?: () => void }) {
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => {
    let live = true, u: string | null = null;
    client.trainImageBlob(id, file).then((b) => { u = URL.createObjectURL(b); if (live) setUrl(u); }).catch(() => {});
    return () => { live = false; if (u) URL.revokeObjectURL(u); };
  }, [client, id, file]);
  return (
    <div className="thumb-72" style={{ position: "relative" }}>
      {url ? <img src={url} className="thumb" onClick={onClick} alt="" draggable={false} /> : <div className="thumb placeholder" onClick={onClick} />}
      {captioned && <span className="tiny" style={{ position: "absolute", left: 4, bottom: 2, background: "rgba(0,0,0,.6)", borderRadius: 4, padding: "0 4px" }}>✎</span>}
      {onRemove && <span style={{ position: "absolute", right: -6, top: -6 }}><IconBtn icon={X} label="Remove" onClick={onRemove} /></span>}
    </div>
  );
}

function CaptionDialog({ t, file, client, onClose, onSaved }: { t: Train; file: string; client: ApiClient; onClose: () => void; onSaved: (t: Train) => void }) {
  const [text, setText] = useState(t.captions[file] ?? "");
  return (
    <Dialog title="Caption for this picture" onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn onClick={async () => { try { onSaved(await client.editTrain(t.id, { captions: { [file]: text } })); } catch (e) { say(errorText(e)); } }}>Save</Btn>
    </>}>
      <TrainThumb client={client} id={t.id} file={file} captioned={false} />
      <Field label="Caption (empty: the shared one)" rows={3} value={text} onChange={setText} placeholder={`${t.trigger}, ${t.caption}`} />
      <p className="small muted">Describe what is in this picture, especially what is different (pose, background, lighting). The trigger word is added if missing.</p>
    </Dialog>
  );
}

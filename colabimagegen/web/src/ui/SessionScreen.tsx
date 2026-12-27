import { useEffect, useState } from "react";
import {
  Ban, Bell, Cpu, Dumbbell, Server, Download, ExternalLink, FileText, Layers, Link2, Play, Power, RefreshCw, ScrollText, SlidersHorizontal, Sparkles, Timer, Trash2, Copy, Globe,
} from "lucide-react";
import { useApp, A } from "../store";
import { ColabSession, GpuOption, MODES, ServerState, familyLabel, familyOf, inMode, isBusy, isReady, isVideoArch, modeLabel, modelCategory, searchLoras } from "../api";
import { Btn, Card, Chip, Chips, Dialog, IconBtn, LoraSearch, Progress, Spinner, minutesText, ModelPicker, Switch } from "./common";
import { stateColor } from "./App";
import { TrainScreen } from "./TrainScreen";

type Sub = "server" | "manage" | "train";
const SUBS: [Sub, string, typeof Server][] = [["server", "Server", Server], ["manage", "Manage", Layers], ["train", "Train", Dumbbell]];

export function SessionScreen() {
  const s = useApp((x) => x.state);
  const connError = useApp((x) => x.connError);
  const busy = useApp((x) => x.actionBusy);
  const client = useApp((x) => x.client);
  const [confirmStop, setConfirmStop] = useState(false);
  const [log, setLog] = useState<string | null>(null);
  const [confirmDelete, setConfirmDelete] = useState<ColabSession | null>(null);
  const [confirmJoin, setConfirmJoin] = useState<ColabSession | null>(null);
  useEffect(() => { if (!useApp.getState().colabSessions) A.refreshColabSessions(); }, [client]);
  // Three parts: the GPU and its sessions; the catalog and what is on the VM; training LoRAs.
  const [sub, setSubRaw] = useState<Sub>(() => (localStorage.getItem("imagegen.gpu_sub") as Sub) || "server");
  const setSub = (v: Sub) => { localStorage.setItem("imagegen.gpu_sub", v); setSubRaw(v); };

  return (
    <div className="page">
      <div className="segmented">{SUBS.map(([id, label, Icon]) => (
        <button key={id} className={sub === id ? "on" : ""} onClick={() => setSub(id)}><Icon size={18} />{label}</button>
      ))}</div>
      {connError && <Card><p className="title-m err">Can't reach your server</p><p className="body">{connError}</p></Card>}
      {sub !== "server" && s && <p className="small muted">{({ ready: "GPU ready", starting: "The GPU is starting…", stopping: "Stopping…", error: "The GPU has a problem: see Server", off: "No GPU running: start one on Server" } as Record<string, string>)[s.state] ?? ""}{isReady(s) && s.gpu ? ` · ${s.gpu}` : ""}</p>}
      {sub === "train" && <TrainScreen />}
      {sub === "manage" && <>
      {s && (
        <Card title="Models & LoRAs" icon={Layers}>
          {isReady(s) ? (
            <ModelPicker label="Loaded model" value={s.model ?? ""} options={Object.keys(s.models)} disabled={busy}
              family={(m) => familyOf(s, m) ?? s.models[m]} onPick={(m) => { if (m !== s.model) A.loadModel(m); }} />
          ) : <p className="body">Starts with: {s.defaultModel ?? "?"}</p>}
          {isReady(s) && s.model && <Btn kind="outlined" full disabled={busy} onClick={() => A.unloadModel()}>Unload picture model (free the GPU)</Btn>}
          <p className="small muted">{Object.keys(s.models).length} models · {s.loras.length} LoRAs, kept on your server</p>
          <Btn kind="outlined" icon={SlidersHorizontal} full onClick={() => A.openCatalog()}>Manage models & LoRAs</Btn>
          <Btn kind="outlined" icon={ScrollText} full onClick={() => A.openRules()}>Rules & keywords</Btn>
        </Card>
      )}
      {isReady(s) && s && <DownloadCard s={s} />}
      {s && !isReady(s) && <p className="small muted">Start the GPU to put models and LoRAs on it ahead of time.</p>}
      </>}
      {sub === "server" && <>
      <StatusCard s={s} />
      {s?.stuck && <StuckCard s={s} />}
      {s?.state === "ready" && <ReadyActions s={s} onStop={() => setConfirmStop(true)} />}
      {s?.state === "starting" && <Btn kind="outlined" icon={Ban} full disabled={busy} onClick={() => setConfirmStop(true)}>Cancel and delete the session</Btn>}
      {s && !["ready", "starting", "stopping"].includes(s.state) && <StartCard s={s} />}
      <ColabSessionsCard onDelete={setConfirmDelete} onJoin={setConfirmJoin} />
      {s && (
        <Card title="Start with and GPU options" icon={Layers}>
          <p className="body">What a new GPU loads first:</p>
          <Chips>
            <Chip on={s.startWith === "pictures"} disabled={busy} onClick={() => A.setStartWith("pictures")}>Picture model</Chip>
            <Chip on={s.startWith === "agent"} disabled={busy} onClick={() => A.setStartWith("agent")}>Agent model only</Chip>
          </Chips>
          {s.startWith === "agent" && <p className="small muted">No picture model at start: the agent's chat model downloads and loads. The first picture loads its model then.</p>}
          <Switch on={s.highMem} onChange={(v) => A.setGpuSettings({ high_mem: v })} label="High RAM"
            hint="A machine with more memory (Colab Pro or Pro+). Not for L4, which has one size." />
          <Switch on={s.fallback} onChange={(v) => A.setGpuSettings({ fallback: v })} label="Try a smaller GPU if it isn't free"
            hint="G4 → A100 80GB → A100 → L4 → T4: when Colab has none of the one you picked, the next one is tried. Events says which one started." />
        </Card>
      )}
      {s && (
        <Card title="Auto-stop" icon={Timer}>
          <p className="body">Stop the GPU by itself when no image has been made for:</p>
          <Chips>{[0, 15, 30, 60, 120, 240].map((m) => (
            <Chip key={m} on={s.autoStopMinutes === m} disabled={busy} onClick={() => A.setAutoStop(m)}>{m === 0 ? "Never" : minutesText(m)}</Chip>
          ))}</Chips>
        </Card>
      )}
      {s && s.state !== "off" && <div><Btn kind="text" icon={FileText} onClick={async () => { setLog("Loading…"); setLog(await A.fetchLog()); }}>Show server log</Btn></div>}
      </>}

      {confirmStop && (
        <Dialog title="Stop and delete the session?" onClose={() => setConfirmStop(false)} actions={<>
          <Btn kind="text" onClick={() => setConfirmStop(false)}>Keep running</Btn>
          <Btn kind="danger" onClick={() => { setConfirmStop(false); A.stopSession(); }}>Stop & delete</Btn>
        </>}>
          <p className="body">The GPU is released and stops using compute units. Your images are already copied to your server. Models load again next time (a few minutes).</p>
        </Dialog>
      )}
      {confirmDelete && (
        <Dialog title={`Delete ${confirmDelete.name ?? confirmDelete.endpoint}?`} onClose={() => setConfirmDelete(null)} actions={<>
          <Btn kind="text" onClick={() => setConfirmDelete(null)}>Cancel</Btn>
          <Btn kind="danger" onClick={() => { const c = confirmDelete; setConfirmDelete(null); A.deleteColabSession(c.endpoint, c.name ?? c.endpoint); }}>Delete</Btn>
        </>}>
          <p className="body">{(confirmDelete.ours ? "This is the session ImageGen uses. Images not yet copied to your server are lost. "
            : "This session was not started by ImageGen (maybe a notebook in your browser). ") + `The ${confirmDelete.hardware ?? ""} VM is released and stops using compute units.`}</p>
        </Dialog>
      )}
      {confirmJoin && (
        <Dialog title={(confirmJoin.ours ? "Reconnect to " : confirmJoin.adoptable ? "Adopt " : "Join ") + (confirmJoin.name ?? confirmJoin.endpoint) + "?"} onClose={() => setConfirmJoin(null)} actions={<>
          <Btn kind="text" onClick={() => setConfirmJoin(null)}>Cancel</Btn>
          <Btn onClick={() => { const c = confirmJoin; setConfirmJoin(null); A.joinColabSession(c.endpoint, c.name ?? c.endpoint); }}>{confirmJoin.ours ? "Reconnect" : confirmJoin.adoptable ? "Adopt" : "Join"}</Btn>
        </>}>
          <p className="body">ImageGen uses this running {confirmJoin.hardware ?? ""} VM instead of starting a new one. If the image server is not running on it, it is started (a few minutes).{confirmJoin.adoptable ? " From then on it is ImageGen's session: Stop in the app deletes it." : ""}</p>
        </Dialog>
      )}
      {log != null && (
        <Dialog title="Server log" wide onClose={() => setLog(null)} actions={<Btn kind="text" onClick={() => setLog(null)}>Close</Btn>}>
          <pre className="mono" style={{ maxHeight: "60vh", overflow: "auto", margin: 0 }}>{log || "(empty)"}</pre>
        </Dialog>
      )}
    </div>
  );
}

function StatusCard({ s }: { s: ServerState | null }) {
  const title = ({ ready: "GPU ready", starting: "Starting the GPU…", stopping: "Stopping…", error: "Something went wrong", off: "No GPU running" } as Record<string, string>)[s?.state ?? ""] ?? "Connecting…";
  const g = s?.gpuOptions.find((o) => o.id === s.gpu);
  return (
    <Card>
      <div className="row nowrap"><span className="dot" style={{ width: 14, height: 14, background: stateColor(s) }} /><span className="title-l">{title}</span></div>
      {s && <>
        {s.message && <p className="body">{s.message}</p>}
        {isBusy(s) && <Progress />}
        {s.state === "starting" && <p className="small muted">The first start takes about 5 minutes: Colab installs packages and downloads the model.</p>}
        {isReady(s) && <>
          {s.gpuInfo && <p className="small muted">{s.gpuInfo}</p>}
          {g && <p className="small muted">{g.label} VM: about {g.cuPerHour} compute units per hour while it runs.</p>}
          {s.stopsInMinutes != null && <p className="small tert">Stops by itself in {minutesText(s.stopsInMinutes)} if unused.</p>}
        </>}
      </>}
    </Card>
  );
}

function StartCard({ s }: { s: ServerState }) {
  const gpu = useApp((x) => x.gpu);
  const busy = useApp((x) => x.actionBusy);
  const options = s.gpuOptions.filter((g) => s.gpus.includes(g.id)).length ? s.gpuOptions.filter((g) => s.gpus.includes(g.id)) : s.gpuOptions;
  const chosen = options.find((g) => g.id === gpu) ?? options.find((g) => g.id === "L4") ?? options[0];
  return (
    <Card title="Start a GPU" icon={Cpu}>
      <div className="col">{options.map((g) => <GpuRow key={g.id} g={g} on={g.id === chosen.id} onClick={() => A.setGpu(g.id)} />)}</div>
      <p className="small muted">CU = Colab compute units. You pay while the VM runs, also when idle: stop it when done.</p>
      <Btn big full icon={Play} disabled={busy} onClick={() => { A.setGpu(chosen.id); A.startSession(); }}>Start {chosen.label} · {chosen.cuPerHour} CU/hr</Btn>
    </Card>
  );
}

function GpuRow({ g, on, onClick }: { g: GpuOption; on: boolean; onClick: () => void }) {
  return (
    <label className={"radio-row" + (on ? " on" : "")}>
      <input type="radio" checked={on} onChange={onClick} />
      <span className="grow">
        <span className="row nowrap"><span className="title-m grow">{g.label}{g.id === "L4" ? "  (default)" : ""}</span><span className="label accent">{g.cuPerHour} CU/hr</span></span>
        <span className="small muted block">{(g.vramGb > 0 ? `${g.vramGb} GB GPU · ` : "") + g.note}</span>
      </span>
    </label>
  );
}

function ReadyActions({ s, onStop }: { s: ServerState; onStop: () => void }) {
  const busy = useApp((x) => x.actionBusy);
  return <>
    <Btn big full icon={Sparkles} onClick={() => A.setTab("CREATE")}>Create images</Btn>
    {s.uiUrl && (
      <Card title="Web UI" icon={Globe}>
        <p className="small muted">The full web interface, in the browser.</p>
        <div className="row nowrap">
          <div className="grow"><p className="body">User: {s.uiUser}</p><p className="body">Password: {s.uiPassword}</p></div>
          <IconBtn icon={Copy} label="Copy password" onClick={() => navigator.clipboard?.writeText(s.uiPassword ?? "")} />
        </div>
        <Btn kind="outlined" icon={ExternalLink} full onClick={() => window.open(s.uiUrl!, "_blank", "noopener,noreferrer")}>Open web UI</Btn>
      </Card>
    )}
    <Btn kind="danger" icon={Power} full disabled={busy} onClick={onStop}>Stop & delete session</Btn>
  </>;
}

function StuckCard({ s }: { s: ServerState }) {
  const busy = useApp((x) => x.actionBusy);
  const secs = Math.floor(Math.max(0, ...s.colabCalls.map((c) => c.seconds)));
  return (
    <Card>
      <p className="title-m warn">The GPU is not answering</p>
      <p className="body">A Colab call has had no answer for {secs} s. ImageGen stops it and tries again at 60 s by itself; you can stop it now. If it keeps happening, delete the session below and start a new one.</p>
      <div className="row">
        <Btn icon={Ban} disabled={busy} onClick={() => A.cancelStuck()}>Cancel stuck call</Btn>
        <Btn kind="outlined" icon={Bell} onClick={() => A.setTab("EVENTS")}>Events</Btn>
      </div>
    </Card>
  );
}

function ColabSessionsCard({ onDelete, onJoin }: { onDelete: (c: ColabSession) => void; onJoin: (c: ColabSession) => void }) {
  const list = useApp((x) => x.colabSessions);
  const loading = useApp((x) => x.sessionsLoading);
  const error = useApp((x) => x.sessionsError);
  const busy = useApp((x) => x.actionBusy);
  const canJoin = ["off", "error"].includes(useApp((x) => x.state?.state ?? ""));
  return (
    <Card>
      <div className="row nowrap">
        <span className="title-m grow">Colab sessions</span>
        {loading ? <Spinner size={20} /> : <IconBtn icon={RefreshCw} label="Refresh sessions" onClick={() => A.refreshColabSessions()} />}
      </div>
      {list?.balance != null && <p className="small muted">Balance {list.balance.toFixed(1)} units{list.ratePerHour != null ? ` · using ${list.ratePerHour.toFixed(2)}/h now` : ""}</p>}
      {error && <p className="small err">{error}</p>}
      {list == null ? <p className="body">{loading ? "Asking Colab…" : "Click refresh to list them."}</p>
        : !list.sessions.length ? <p className="body">No sessions running on your account: nothing is using compute units.</p>
        : list.sessions.map((cs, i) => (
          <div key={cs.endpoint} className="col">
            {i > 0 && <div className="divider" />}
            <div className="row nowrap"><span className="dot" style={{ background: cs.ours || cs.training ? "var(--ready)" : "var(--off)" }} /><span className="body">{cs.hardware ?? "?"} · {cs.name ?? cs.endpoint}</span></div>
            <p className="small muted">{(cs.ours ? "Used by ImageGen" : cs.training ? "Training a LoRA: stopped by itself when the training ends" : cs.joinable ? "Started by this server, not in use"
              : cs.adoptable ? "Started outside ImageGen (e.g. on the Colab website): Adopt to use it in ImageGen"
              : "Started outside ImageGen: can only be deleted") + (cs.shape ? ` · ${cs.shape}` : "")}</p>
            <div className="row">
              {(cs.joinable || cs.adoptable) && canJoin && <Btn kind="outlined" icon={Link2} disabled={busy} onClick={() => onJoin(cs)}>{cs.ours ? "Reconnect" : cs.adoptable ? "Adopt" : "Join"}</Btn>}
              <Btn kind="danger-outlined" icon={Trash2} disabled={loading} onClick={() => onDelete(cs)}>Delete</Btn>
            </div>
          </div>
        ))}
    </Card>
  );
}

const sizeText = (mb: number) => (mb >= 1024 ? `${(mb / 1024).toFixed(1)} GB` : `${mb} MB`);

/** Put a group's models and LoRAs on the GPU VM's disk while it is running. */
function DownloadCard({ s }: { s: ServerState }) {
  const mode = useApp((x) => x.mode);
  const busy = useApp((x) => x.actionBusy);
  const [group, setGroup] = useState(mode);
  const key = (k: string, n: string) => `${k}/${n}`;
  const pending = (k: string) => !s.onDisk.has(k) && s.downloads[k]?.state !== "done";
  const models = Object.keys(s.models).filter((m) => inMode(modelCategory(s, m), group))
    .sort((a, b) => Number(isVideoArch(s.models[a])) - Number(isVideoArch(s.models[b])) || a.localeCompare(b));
  const loras = s.loras.filter((l) => inMode(l.category, group)).map((l) => l.name);
  const [selected, setSelected] = useState<Set<string>>(new Set());
  useEffect(() => { setSelected(new Set(loras.map((n) => key("loras", n)).filter(pending))); }, [group]); // eslint-disable-line react-hooks/exhaustive-deps
  const [showLoras, setShowLoras] = useState(false);
  const [q, setQ] = useState("");
  const shownLoras = searchLoras(s.loras.filter((l) => inMode(l.category, group)), q).map((l) => l.name);
  const active = Object.entries(s.downloads).filter(([, d]) => d.state === "queued" || d.state === "downloading");
  const running = Object.entries(s.downloads).find(([, d]) => d.state === "downloading");
  const chosen = [...selected].filter(pending);
  const knownMb = chosen.reduce((a, k) => a + (s.sizes[k] ?? 0), 0);
  const unknown = chosen.filter((k) => s.sizes[k] == null).length;
  const onVm = loras.filter((n) => !pending(key("loras", n))).length;
  const toggle = (k: string) => { const n = new Set(selected); if (n.has(k)) n.delete(k); else n.add(k); setSelected(n); };
  const section = (title: string, keys: string[]) => (
    <div className="row nowrap"><span className="title-s grow">{title}</span>
      <Btn kind="text" onClick={() => setSelected(new Set([...selected, ...keys]))}>All</Btn>
      <Btn kind="text" onClick={() => setSelected(new Set([...selected].filter((k) => !keys.includes(k))))}>None</Btn>
    </div>
  );
  const item = (k: string, label: string) => {
    const d = s.downloads[k];
    const done = s.onDisk.has(k) || d?.state === "done";
    const dl = d?.state === "downloading" || d?.state === "queued";
    const status = done ? "on the VM ✓" : d?.state === "downloading" ? "downloading " + (d.totalMb ? `${sizeText(d.doneMb)} of ${sizeText(d.totalMb)}` : "…")
      : d?.state === "queued" ? "queued" : d?.state === "error" ? `failed: ${d.error ?? ""}`.slice(0, 90) : s.sizes[k] ? sizeText(s.sizes[k]) : "";
    return (
      <label key={k} className="row nowrap" style={{ cursor: done || dl ? "default" : "pointer" }}>
        <input type="checkbox" className="checkbox" checked={done || dl || selected.has(k)} disabled={done || dl} onChange={() => toggle(k)} />
        <span className="grow"><span className="body block">{label}</span>{status && <span className={"small block " + (done ? "ok" : d?.state === "error" ? "err" : "muted")}>{status}</span>}</span>
      </label>
    );
  };
  return (
    <Card title="Download to the VM" icon={Download}>
      <p className="small muted">Put a group's models and LoRAs on the VM's disk now, so they start without a download later. They are not loaded on the GPU. Chat and Prompt AI models download when you first use them.</p>
      {s.diskFreeGb != null && <p className="small">VM disk: {s.diskFreeGb.toFixed(0)} GB free of {(s.diskTotalGb ?? 0).toFixed(0)} GB</p>}
      <Chips>{MODES.map((m) => <Chip key={m} on={m === group} onClick={() => setGroup(m)}>{m === "god" ? "God (all)" : modeLabel(m)}</Chip>)}</Chips>
      {active.length > 0 && <>
        <p className="body">Downloading: {active.length} left{running ? ` · now ${running[0].split("/").slice(1).join("/")}` : ""}</p>
        {running && <Progress value={running[1].totalMb ? running[1].doneMb / running[1].totalMb : undefined} />}
        <div><Btn kind="text" icon={Ban} disabled={busy} onClick={() => A.cancelDownloads()}>Cancel the queued ones</Btn></div>
      </>}
      {section(`Models (${models.length})`, models.map((n) => key("models", n)).filter(pending))}
      {models.map((n) => item(key("models", n), `${n}  (${familyLabel(familyOf(s, n) ?? s.models[n])})`))}
      {section(`LoRAs (${loras.length})`, loras.map((n) => key("loras", n)).filter(pending))}
      <p className="small muted">{onVm} on the VM · {loras.length - onVm} to download</p>
      <div><Btn kind="text" onClick={() => setShowLoras(!showLoras)}>{showLoras ? "Hide the LoRAs" : "Show the LoRAs"}</Btn></div>
      {showLoras && loras.length > 0 && <LoraSearch value={q} onChange={setQ} shown={shownLoras.length} total={loras.length} />}
      {showLoras && shownLoras.map((n) => item(key("loras", n), n))}
      <p className="body">Selected: {chosen.filter((k) => k.startsWith("models/")).length} models, {chosen.filter((k) => k.startsWith("loras/")).length} LoRAs
        {knownMb > 0 ? ` · about ${sizeText(knownMb)}` : ""}{unknown > 0 ? ` (+${unknown} of unknown size)` : ""}</p>
      <Btn full icon={Download} disabled={!chosen.length || busy}
        onClick={() => A.startDownloads(chosen.map((k) => { const i = k.indexOf("/"); return [k.slice(0, i), k.slice(i + 1)] as [string, string]; }))}>Download selected</Btn>
    </Card>
  );
}

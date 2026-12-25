import { useEffect, useState } from "react";
import { ArrowLeft, ChevronDown, ChevronUp, CircleStop, Download, Play, RefreshCw } from "lucide-react";
import { A, call, say } from "../store";
import { ModelRow, ModelsOverview } from "../api";
import { Field, HelpButton, IconBtn } from "./common";

const stateText = (m: ModelRow) => {
  const cap = (t: string) => t.charAt(0).toUpperCase() + t.slice(1);
  if (m.state === "ready") return "Running";
  if (m.state === "loading" || m.state === "starting") return cap(m.progress || "starting");
  if (m.state === "downloading" || m.state === "queued") return cap(m.progress || "downloading");
  if (m.state === "error") return "Failed" + (m.error ? ": " + m.error : "");
  return m.downloaded ? "Downloaded" : "Not downloaded";
};
const dotColor = (m: ModelRow) => (m.state === "ready" ? "var(--ok, #34c77b)" : m.state === "error" ? "#ef4444" : m.state === "off" ? "var(--off)" : "var(--busy)");
const busy = (m: ModelRow) => ["queued", "downloading", "starting", "loading"].includes(m.state);

/** Settings, Models: every model by use (agent, chat, video, images), with Download, Start and Stop. */
export function ModelsScreen() {
  const [o, setO] = useState<ModelsOverview | null>(null);
  const [q, setQ] = useState("");
  const [closed, setClosed] = useState<Record<string, boolean>>({});
  const load = () => call((c) => c.modelsOverview()).then(setO).catch(() => {});
  useEffect(() => { load(); const t = setInterval(load, 3000); return () => clearInterval(t); }, []);
  const act = (m: ModelRow, action: string) =>
    call((c) => c.modelsAction(m.kind, m.name, action)).then((r) => {
      setO(r);
      say(action === "download" ? `Downloading ${m.name}…` : action === "start" ? `Starting ${m.name}…` : `Stopping ${m.name}…`);
    }).catch((e) => say(String(e?.message ?? e)));
  const ready = o?.gpu === "ready";
  const words = q.trim().toLowerCase();
  return (
    <>
      <div className="subpage-bar"><IconBtn icon={ArrowLeft} label="Back" onClick={() => A.setPage("settings")} /><h1>Models</h1><HelpButton topic="MODELS" /><IconBtn icon={RefreshCw} label="Refresh" onClick={load} /></div>
      <div className="content"><div className="page">
        <p className="small muted">{ready ? "Download puts a model on the GPU's disk, Start loads it, Stop frees the GPU. Models also start and stop by themselves when a job needs them."
          : "The GPU is off: start it on the GPU tab to download, start or stop models."}</p>
        <Field value={q} onChange={setQ} placeholder="Find a model" />
        {!o && <p className="body">Loading…</p>}
        {o?.groups.map((g) => {
          const shown = g.models.filter((m) => !words || m.name.toLowerCase().includes(words) || m.title.toLowerCase().includes(words));
          const open = !closed[g.id] || !!words;
          const running = g.models.filter((m) => m.state === "ready").length;
          return (
            <section key={g.id} className="models-group">
              <button type="button" className="models-head" onClick={() => setClosed({ ...closed, [g.id]: open })} aria-expanded={open}>
                <span className="title-m grow">{g.title}</span>
                <span className="small muted">{running ? `${running} running · ` : ""}{g.models.length}</span>
                {open ? <ChevronUp size={20} /> : <ChevronDown size={20} />}
              </button>
              {open && !shown.length && <p className="small muted">{g.models.length ? "Nothing matches." : "None in your catalog."}</p>}
              {open && shown.map((m) => {
                const info = [m.title && m.title !== m.name ? m.title : "", m.sizeGb != null ? `${m.sizeGb} GB` : "", m.category].filter(Boolean).join(" · ");
                return (
                  <div key={m.name} className="card model-row">
                    <div className="grow" style={{ minWidth: 0 }}>
                      <div className="body ellipsis" style={{ fontWeight: 600 }}>{m.name}</div>
                      {info && <div className="tiny muted ellipsis">{info}</div>}
                      <div className="small" style={m.state === "error" ? { color: "#ef4444" } : undefined}>
                        <span className="dot" style={{ background: dotColor(m) }} />{stateText(m)}
                      </div>
                    </div>
                    {!m.downloaded && !busy(m) && m.state !== "ready" &&
                      <IconBtn icon={Download} label={`Download ${m.name}`} disabled={!ready} onClick={() => act(m, "download")} />}
                    {m.state === "ready" || (m.kind === "llm" && busy(m))
                      ? <IconBtn icon={CircleStop} label={`Stop ${m.name}`} disabled={!ready} onClick={() => act(m, "stop")} />
                      : <IconBtn icon={Play} label={`Start ${m.name}`} disabled={!ready || busy(m)} onClick={() => act(m, "start")} />}
                  </div>
                );
              })}
            </section>
          );
        })}
        <div style={{ height: 24 }} />
      </div></div>
    </>
  );
}

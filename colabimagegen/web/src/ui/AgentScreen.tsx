import { useEffect, useRef, useState } from "react";
import { Check, FolderOpen, MessageSquarePlus, Plus, Send, Square, Trash2, Wrench, X } from "lucide-react";
import { AgentChat, CxPick, MODES, familyOf, imageModelsIn, lorasFor, modeLabel, searchLoras, videoModelsIn } from "../api";
import { call, errorText, say, useApp } from "../store";
import { Btn, Chip, Chips, Dialog, IconBtn, LoraName, LoraSearch, MsgTools, Picker, Progress, Slider, ModelPicker } from "./common";

const CHAT_KEY = "imagegen.agent_chat";
const GPU_KEY = "imagegen.agent_gpu";
const MODEL_KEY = "imagegen.agent_model";
const PICK_KEY = "imagegen.agent_pick";
const EXAMPLES = [
  "Make 10 pictures with juggernaut-xl of a woman in a red summer dress in Paris, into a new album Paris",
  "How is my workflow going?",
  "Which LoRAs can I use with lustify-v9?",
  "Put my 5 best rated pictures into an album Favourites",
];
const TOOL: Record<string, string> = {
  list_models: "Models", list_loras: "LoRAs", list_albums: "Albums", run_workflow: "Started work", add_to_draft: "Added to Workflow",
  workflow_status: "Workflow status", cancel_workflow: "Cancelled workflow", list_saved_workflows: "Saved workflows",
  run_saved_workflow: "Ran saved workflow", search_gallery: "Searched gallery", add_to_album: "Album", rate: "Stars",
  list_stories: "Stories", gpu_status: "GPU", stop_gpu: "Stop GPU",
};

/** Agent: chat with your own chat model, which works the app for you (it runs on the server, under the agent rules). */
export function AgentScreen() {
  const client = useApp((s) => s.client);
  const mode = useApp((s) => s.mode);
  const llms = useApp((s) => s.state?.llms ?? []);
  const [chat, setChat] = useState<AgentChat | null>(null);
  const [chats, setChats] = useState<AgentChat[] | null>(null);
  const [input, setInput] = useState("");
  const [autoGpu, setAutoGpu] = useState(() => localStorage.getItem(GPU_KEY) !== "0");
  const [model, setModel] = useState(() => localStorage.getItem(MODEL_KEY) || "");
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const list = useRef<HTMLDivElement>(null);
  const box = useRef<HTMLTextAreaElement>(null);
  const [picking, setPicking] = useState(false);
  const thinking = chat?.status === "thinking";
  const names = llms.map((m) => m.name);
  const brain = names.includes(model) ? model : (llms.find((m) => m.role === "prompt")?.name ?? names[0] ?? "");

  const load = (id: string) => call((c) => c.agentChat(id)).then(setChat).catch(() => { localStorage.removeItem(CHAT_KEY); setChat(null); });
  useEffect(() => { if (!client) return; const id = localStorage.getItem(CHAT_KEY); if (id) load(id); }, [client]);
  useEffect(() => {
    if (!thinking || !chat) return;
    const t = window.setInterval(() => load(chat.id), 1500);
    return () => window.clearInterval(t);
  }, [chat?.id, thinking]);
  const last = chat?.messages[chat.messages.length - 1];
  useEffect(() => { list.current?.scrollTo({ top: list.current.scrollHeight, behavior: "smooth" }); }, [chat?.messages.length, last?.steps.length, last?.content]);

  const send = async (text = input) => {
    if (!text.trim() || thinking || busy) return;
    setBusy(true);
    try {
      const c = await call((x) => x.agentSay({ id: chat?.id, message: text.trim(), model: brain || null, mode, auto_gpu: autoGpu, length: useApp.getState().storyLength, tz: Intl.DateTimeFormat().resolvedOptions().timeZone }));
      setChat(c); setInput(""); localStorage.setItem(CHAT_KEY, c.id);
    } catch (e) { say(errorText(e)); } finally { setBusy(false); }
  };
  /** Puts the picked model and LoRAs into the message where the cursor is, then lets the owner keep typing. */
  const insert = (text: string) => {
    const el = box.current;
    const at = el ? el.selectionStart ?? input.length : input.length;
    const end = el ? el.selectionEnd ?? at : at;
    const before = input.slice(0, at), after = input.slice(end);
    const piece = (before && !/\s$/.test(before) ? " " : "") + text + (after && !/^\s/.test(after) ? " " : "");
    setInput(before + piece + after);
    setPicking(false);
    const pos = before.length + piece.length;
    window.setTimeout(() => { el?.focus(); el?.setSelectionRange(pos, pos); }, 0);
  };
  // Manage → "Use with the Agent": the model and LoRAs gathered there go into the message box, to add what to make.
  const pending = useApp((s) => s.agentInsert);
  useEffect(() => {
    if (!pending) return;
    useApp.setState({ agentInsert: null });
    setInput((v) => (v.trim() ? v.replace(/\s*$/, " ") : "") + pending);
    window.setTimeout(() => { const el = box.current; if (el) { el.focus(); el.setSelectionRange(el.value.length, el.value.length); } }, 0);
  }, [pending]);
  const reuse = (t: string) => { setInput((v) => (v.trim() ? v.replace(/\s*$/, "\n") : "") + t); window.setTimeout(() => box.current?.focus(), 0); };
  const fresh = () => { setChat(null); localStorage.removeItem(CHAT_KEY); };
  const showList = () => { setOpen(true); setChats(null); call((c) => c.agentChats()).then(setChats).catch((e) => { setChats([]); say(errorText(e)); }); };

  return (
    <div className="chat-page">
      <div className="col" style={{ padding: "6px 12px" }}>
        <div className="row nowrap">
          <div className="grow"><Picker label="Agent model" value={brain} options={names} disabled={thinking}
            text={(n) => { const m = llms.find((x) => x.name === n); return m ? `${n}${m.exclusive ? " (whole GPU)" : " (runs beside pictures)"}` : n; }}
            onPick={(n) => { setModel(n); localStorage.setItem(MODEL_KEY, n); }} /></div>
          <IconBtn icon={FolderOpen} label="Agent chats" onClick={showList} />
          <IconBtn icon={MessageSquarePlus} label="New chat" disabled={thinking || !chat} onClick={fresh} />
        </div>
        <label className="row nowrap small muted" style={{ cursor: "pointer", gap: 8 }}>
          <input type="checkbox" className="checkbox" checked={autoGpu} onChange={(e) => { setAutoGpu(e.target.checked); localStorage.setItem(GPU_KEY, e.target.checked ? "1" : "0"); }} />
          Start the GPU if it is off (the agent thinks on the GPU)
        </label>
      </div>
      <div className="chat-list" ref={list}>
        {!chat?.messages.length && <div className="col" style={{ gap: 10 }}>
          <p className="body muted">Tell the agent what to do: it picks models and LoRAs, makes pictures and clips into albums, writes stories, runs or schedules workflows, and searches, rates and files your gallery. It keeps the agent rules.</p>
          <div className="col" style={{ gap: 6 }}>{EXAMPLES.map((t) => <button key={t} type="button" className="chip agent-example" onClick={() => setInput(t)}>{t}</button>)}</div>
        </div>}
        {chat?.messages.map((m, i) => m.role === "user" ? (
          <div key={i} className="bubble mine"><div className="body">{m.content}</div><MsgTools text={m.content} onReuse={reuse} /></div>
        ) : (
          <div key={i} className="bubble theirs agent-answer">
            {m.steps.map((s, k) => (
              <details key={k} className="agent-step">
                <summary>{s.ok ? <Check size={14} className="ok" /> : <X size={14} className="bad" />}<Wrench size={13} />
                  <b>{TOOL[s.action] ?? s.action}</b>{s.message && <span className="muted"> · {s.message}</span>}</summary>
                <pre>{s.result}</pre>
              </details>
            ))}
            {m.content ? <><div className="body">{m.content}</div><MsgTools text={m.content} onReuse={reuse} /></> : i === chat.messages.length - 1 && thinking ? null : <div className="small muted">No answer.</div>}
          </div>
        ))}
        {chat?.error && <p className="small error-text">{chat.error}</p>}
      </div>
      {thinking && <><Progress /><div className="row nowrap" style={{ padding: "0 12px" }}>
        <span className="tiny muted grow ellipsis">The agent is {chat?.progress || "thinking"}…</span>
        <Btn kind="text" icon={Square} onClick={() => chat && call((c) => c.agentCancel(chat.id)).catch((e) => say(errorText(e)))}>Stop</Btn>
      </div></>}
      <div className="row nowrap" style={{ padding: "6px 4px 10px 4px" }}>
        <IconBtn icon={Plus} label="Add model and LoRAs to the message" onClick={() => setPicking(true)} />
        <div className="grow field">
          <textarea ref={box} rows={2} value={input} placeholder="Tell the agent what to do. Enter sends, Shift+Enter: new line"
            onChange={(e) => setInput(e.target.value)} onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); send(); } }} />
        </div>
        <IconBtn icon={Send} label="Send" disabled={!input.trim() || thinking || busy || !names.length} onClick={() => send()} />
      </div>
      {picking && <PickDialog onClose={() => setPicking(false)} onInsert={insert} />}
      {open && <Dialog title="Agent chats" wide onClose={() => setOpen(false)} actions={<Btn kind="text" onClick={() => setOpen(false)}>Close</Btn>}>
        <div className="col" style={{ gap: 8 }}>
          {chats === null && <p className="small muted">Loading…</p>}
          {chats?.length === 0 && <p className="small muted">No chats yet.</p>}
          {chats?.map((x) => (
            <div key={x.id} className="wf-item">
              <div className="grow" style={{ minWidth: 0, cursor: "pointer" }} onClick={() => { setOpen(false); localStorage.setItem(CHAT_KEY, x.id); load(x.id); }}>
                <div className="body ellipsis"><b>{x.title}</b></div>
                <div className="small muted">{new Date(x.updated * 1000).toLocaleString()}{x.status === "thinking" ? " · answering" : ""}</div>
              </div>
              <IconBtn icon={Trash2} label="Delete" disabled={x.status === "thinking"} onClick={() => {
                if (!confirm(`Delete "${x.title}"?`)) return;
                call((c) => c.agentDelete(x.id)).then(() => { setChats((l) => l?.filter((y) => y.id !== x.id) ?? null); if (chat?.id === x.id) fresh(); }).catch((e) => say(errorText(e)));
              }} />
            </div>
          ))}
        </div>
      </Dialog>}
    </div>
  );
}

/** The + picker: a model and up to 4 LoRAs, put into the message with their exact names so the agent need not guess.
 *  Prompt AI → Complex uses it too (onPick): there the kind is fixed (kind) and the lists show the app's mode only. */
export function PickDialog({ onClose, onInsert, onPick, kind, start }: { onClose: () => void; onInsert?: (text: string) => void;
  onPick?: (p: CxPick) => void; kind?: "image" | "video"; start?: CxPick | null }) {
  const s = useApp((x) => x.state);
  const appMode = useApp((x) => x.mode);
  // Which mode's models and LoRAs the lists show (only a filter here: the app's mode is not changed).
  const [mode, setMode] = useState(appMode);
  const [video, setVideo] = useState(() => kind ? kind === "video" : localStorage.getItem(PICK_KEY) === "video");
  const models = s ? (video ? videoModelsIn(s, mode) : imageModelsIn(s, mode)) : [];
  const [model, setModel] = useState(() => { const m = (start && start.video === video ? start.model : "") || localStorage.getItem(PICK_KEY + ".model") || ""; return models.includes(m) ? m : models[0] || ""; });
  const [picked, setPicked] = useState<{ name: string; weight: number; words: string[] }[]>(() => start && start.video === video && start.model === model ? start.loras : []);
  const loras = s && model ? lorasFor(s, model, mode) : [];
  const [q, setQ] = useState("");
  const shown = searchLoras(loras, q, (k) => picked.some((l) => l.name === k));
  const pickModel = (m: string) => { setModel(m); setPicked((l) => l.filter((x) => s && lorasFor(s, m, mode).some((k) => k.name === x.name))); };
  const kindTo = (v: boolean) => {
    if (!s) return;
    setVideo(v); localStorage.setItem(PICK_KEY, v ? "video" : "image");
    const ms = v ? videoModelsIn(s, mode) : imageModelsIn(s, mode);
    setModel(ms[0] || ""); setPicked([]);
  };
  const modeTo = (m: string) => {
    if (!s) return;
    setMode(m);
    const ms = video ? videoModelsIn(s, m) : imageModelsIn(s, m);
    const keep = ms.includes(model) ? model : ms[0] || "";
    setModel(keep); setPicked((l) => l.filter((x) => keep && lorasFor(s, keep, m).some((k) => k.name === x.name)));
  };
  const text = () => `(${video ? "video model" : "model"}: ${model}${picked.length ? `; LoRAs: ${picked.map((l) => `${l.name} ${l.weight}${l.words.length ? ` [keywords: ${l.words.join(", ")}]` : ""}`).join(", ")}` : ""})`;
  return (
    <Dialog title="Add model and LoRAs" wide onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn disabled={!model} onClick={() => { localStorage.setItem(PICK_KEY + ".model", model); if (onPick) onPick({ video, model, loras: picked }); else onInsert?.(text()); }}>{onPick ? "Use" : "Insert"}</Btn>
    </>}>
      <div className="col">
        {!kind && <Chips><Chip on={!video} onClick={() => kindTo(false)}>Pictures</Chip><Chip on={video} onClick={() => kindTo(true)}>Video clips</Chip></Chips>}
        {!onPick && <span className="label">Show models and LoRAs of</span>}
        {!onPick && <Chips>{MODES.map((m) => <Chip key={m} on={m === mode} onClick={() => modeTo(m)}>{modeLabel(m)}</Chip>)}</Chips>}
        {!s && <p className="small muted">Not connected to the server.</p>}
        {s && models.length === 0 && <p className="small muted">No {video ? "video" : "picture"} models on the server for this mode.</p>}
        {s && models.length > 0 && <ModelPicker label="Model" value={model} options={models} family={(m) => familyOf(s, m) ?? s.models[m]} onPick={pickModel} />}
        {model && loras.length === 0 && <p className="small muted">No LoRAs on the server for this model.</p>}
        {loras.length > 0 && <div className="col">
          <span className="field-label">LoRAs{picked.length ? ` · ${picked.length} on` : ""} (up to 4)</span>
          <LoraSearch value={q} onChange={setQ} shown={shown.length} total={loras.length} />
          <div className="wf-loras">
            {shown.map((l) => {
              const on = picked.find((k) => k.name === l.name);
              return (
                <div key={l.name} className="col" style={{ gap: 2 }}>
                  <label className="row nowrap" style={{ cursor: "pointer" }}>
                    <input type="checkbox" className="checkbox" checked={!!on} disabled={!on && picked.length >= 4} onChange={(e) =>
                      setPicked((p) => e.target.checked ? [...p, { name: l.name, weight: l.defaultWeight, words: [] }] : p.filter((k) => k.name !== l.name))} />
                    <LoraName name={l.name} words={l.triggerWords} on={!!on} />
                    {on && <span className="label">{on.weight.toFixed(2)}</span>}
                  </label>
                  {on && <div className="indent"><Slider value={on.weight} min={0.2} max={1.2} step={0.05}
                    onChange={(v) => setPicked((p) => p.map((k) => (k.name === l.name ? { ...k, weight: Math.round(v * 20) / 20 } : k)))} /></div>}
                  {on && l.triggerWords.length > 0 && <div className="indent col" style={{ gap: 4 }}>
                    <span className="small muted">Keywords to use (none ticked: picked for you, as now)</span>
                    <Chips wrap>{l.triggerWords.map((w) => <Chip key={w} on={on.words.includes(w)} onClick={() => setPicked((p) => p.map((k) => k.name !== l.name ? k
                      : { ...k, words: k.words.includes(w) ? k.words.filter((x) => x !== w) : [...k.words, w] }))}>{w}</Chip>)}</Chips>
                  </div>}
                </div>
              );
            })}
          </div>
        </div>}
        {model && !onPick && <p className="small muted">Goes into your message: <code>{text()}</code></p>}
      </div>
    </Dialog>
  );
}

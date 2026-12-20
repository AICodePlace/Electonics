import { useEffect, useRef, useState } from "react";
import { Check, FolderOpen, MessageSquarePlus, Send, Square, Trash2, Wrench, X } from "lucide-react";
import { AgentChat } from "../api";
import { call, errorText, say, useApp } from "../store";
import { Btn, Dialog, IconBtn, Picker, Progress } from "./common";

const CHAT_KEY = "imagegen.agent_chat";
const GPU_KEY = "imagegen.agent_gpu";
const MODEL_KEY = "imagegen.agent_model";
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
      const c = await call((x) => x.agentSay({ id: chat?.id, message: text.trim(), model: brain || null, mode, auto_gpu: autoGpu, length: useApp.getState().storyLength }));
      setChat(c); setInput(""); localStorage.setItem(CHAT_KEY, c.id);
    } catch (e) { say(errorText(e)); } finally { setBusy(false); }
  };
  const fresh = () => { setChat(null); localStorage.removeItem(CHAT_KEY); };
  const showList = () => { setOpen(true); setChats(null); call((c) => c.agentChats()).then(setChats).catch((e) => { setChats([]); say(errorText(e)); }); };

  return (
    <div className="chat-page">
      <div className="col" style={{ padding: "6px 12px" }}>
        <div className="row nowrap">
          <div className="grow"><Picker label="Agent model" value={brain} options={names} disabled={thinking}
            text={(n) => { const m = llms.find((x) => x.name === n); return m ? `${n}${m.role === "prompt" ? " (runs beside pictures)" : " (whole GPU)"}` : n; }}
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
          <div key={i} className="bubble mine"><div className="body">{m.content}</div></div>
        ) : (
          <div key={i} className="bubble theirs agent-answer">
            {m.steps.map((s, k) => (
              <details key={k} className="agent-step">
                <summary>{s.ok ? <Check size={14} className="ok" /> : <X size={14} className="bad" />}<Wrench size={13} />
                  <b>{TOOL[s.action] ?? s.action}</b>{s.message && <span className="muted"> · {s.message}</span>}</summary>
                <pre>{s.result}</pre>
              </details>
            ))}
            {m.content ? <div className="body">{m.content}</div> : i === chat.messages.length - 1 && thinking ? null : <div className="small muted">No answer.</div>}
          </div>
        ))}
        {chat?.error && <p className="small error-text">{chat.error}</p>}
      </div>
      {thinking && <><Progress /><div className="row nowrap" style={{ padding: "0 12px" }}>
        <span className="tiny muted grow ellipsis">The agent is {chat?.progress || "thinking"}…</span>
        <Btn kind="text" icon={Square} onClick={() => chat && call((c) => c.agentCancel(chat.id)).catch((e) => say(errorText(e)))}>Stop</Btn>
      </div></>}
      <div className="row nowrap" style={{ padding: "6px 4px 10px 12px" }}>
        <div className="grow field">
          <textarea rows={2} value={input} placeholder="Tell the agent what to do. Enter sends, Shift+Enter: new line"
            onChange={(e) => setInput(e.target.value)} onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); send(); } }} />
        </div>
        <IconBtn icon={Send} label="Send" disabled={!input.trim() || thinking || busy || !names.length} onClick={() => send()} />
      </div>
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

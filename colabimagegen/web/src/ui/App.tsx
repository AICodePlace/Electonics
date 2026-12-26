import { useEffect, useState } from "react";
import { SlidersHorizontal, Bell, Bot, BookOpen, Cpu, Drama, MessageCircle, Check, ChevronDown, FolderOpen, Lightbulb, MessagesSquare, Search, Settings, Sparkles, Workflow, Zap } from "lucide-react";
import { useApp, A, Tab } from "../store";
import { MODES, ServerState, modeLabel, noStories } from "../api";
import { HelpButton, IconBtn } from "./common";
import { SettingsScreen, SetupScreen } from "./SetupScreen";
import { SessionScreen } from "./SessionScreen";
import { CreateScreen } from "./CreateScreen";
import { VideoScreen } from "./VideoScreen";
import { PromptAiScreen } from "./PromptAiScreen";
import { MultiScreen } from "./MultiScreen";
import { StoryScreen } from "./StoryScreen";
import { ChatScreen } from "./ChatScreen";
import { FilesScreen } from "./FilesScreen";
import { EventsScreen } from "./EventsScreen";
import { CatalogScreen } from "./CatalogScreen";
import { SearchScreen } from "./SearchScreen";
import { RulesScreen } from "./RulesScreen";
import { Viewer } from "./Viewer";
import { WorkflowScreen } from "./WorkflowScreen";
import { AgentScreen } from "./AgentScreen";
import { ModelsScreen } from "./ModelsScreen";
import { ManageScreen } from "./ManageScreen";

const NAV: [Tab, string, typeof Zap][] = [
  ["SESSION", "GPU", Zap], ["CREATE", "Create", Sparkles], ["PROMPT_AI", "AI", Bot],
  ["CHAT", "Chat", MessagesSquare], ["WORKFLOW", "Workflow", Workflow], ["GALLERY", "Files", FolderOpen],
  ["MANAGE", "Manage", SlidersHorizontal],
];

export function App() {
  const { client, page, tab, mode, state, connError, unseenProblems, messages, viewer } = useApp();

  useEffect(() => {
    const stop = { stopped: false };
    A.pollLoop(stop);
    return () => { stop.stopped = true; };
  }, []);
  useEffect(() => { document.documentElement.className = "mode-" + mode; }, [mode]);
  useEffect(() => { if ((tab === "CREATE" || tab === "VIDEO" || tab === "MULTI") && useApp.getState().createKind !== tab) A.setCreateKind(tab); }, [tab]);
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      if (e.key !== "Escape" || useApp.getState().viewer) return;
      const s = useApp.getState();
      if (s.page && s.page !== "settings") A.setPage(null);
      else if (s.page === "settings" && s.client) A.setPage(null);
    };
    window.addEventListener("keydown", k);
    return () => window.removeEventListener("keydown", k);
  }, []);

  const toasts = <div className="toasts">{messages.map((m) => <div key={m.id} className="toast">{m.text}</div>)}</div>;

  if (!client) return <div className="app"><div className="content"><SetupScreen /></div>{toasts}</div>;
  if (page === "settings") return <div className="app"><SettingsScreen />{toasts}</div>;
  if (page === "search") return <div className="app"><SearchScreen />{toasts}</div>;
  if (page === "rules") return <div className="app"><RulesScreen />{toasts}</div>;
  if (page === "catalog") return <div className="app"><CatalogScreen />{toasts}</div>;
  if (page === "models") return <div className="app"><ModelsScreen />{toasts}</div>;

  const items = NAV;
  /** Where the Create icon goes: the last of Photo / Video / Multi (Multi only in God mode). */
  const createTab = (): Tab => { const k = useApp.getState().createKind; return k === "VIDEO" || (k === "MULTI" && mode === "god") ? k : "CREATE"; };
  return (
    <div className="app shell">
      <header className="topbar">
        <h1>ImageGen</h1>
        <ModePicker />
        <StatusPill s={state} offline={connError != null} />
        <span className="grow" />
        <HelpButton topic={tab} />
        <IconBtn icon={Search} label="Find models & LoRAs" onClick={() => { localStorage.setItem("manage_view", "find"); useApp.setState({ manageView: "find" }); A.setTab("MANAGE"); }} />
        <IconBtn icon={Cpu} label="GPU activity: starts, stops, model loads" onClick={() => { useApp.setState({ eventsFilter: "gpu" }); A.setTab("EVENTS"); }} />
        <span style={{ position: "relative" }}>
          <IconBtn icon={Bell} label="Events" onClick={() => { useApp.setState({ eventsFilter: "all" }); A.setTab("EVENTS"); }} />
          {unseenProblems > 0 && <span className="badge">{unseenProblems > 99 ? "99+" : unseenProblems}</span>}
        </span>
        <IconBtn icon={Settings} label="Settings" onClick={() => A.setPage("settings")} />
      </header>
      <main className="content">
        {tab === "SESSION" && <SessionScreen />}
        {tab === "CREATE" && <CreateScreen />}
        {tab === "VIDEO" && <VideoScreen />}
        {(tab === "PROMPT_AI" || tab === "AGENT") && <AiScreen />}
        {tab === "MULTI" && <MultiScreen />}
        {(tab === "STORY" || tab === "CHAT") && <ChatHub />}
        {tab === "WORKFLOW" && <WorkflowScreen />}
        {(tab === "GALLERY" || tab === "LIBRARY" || tab === "CAST" || tab === "LORAS") && <FilesScreen />}
        {tab === "EVENTS" && <EventsScreen />}
        {tab === "MANAGE" && <ManageScreen />}
      </main>
      <nav className={"bottom-nav" + (items.length >= 8 ? " many" : "")}>
        {items.map(([t, label, Icon]) => (
          <button key={t} className={tab === t || (t === "GALLERY" && (tab === "LIBRARY" || tab === "CAST" || tab === "LORAS")) || (t === "PROMPT_AI" && tab === "AGENT") || (t === "CHAT" && tab === "STORY") || (t === "CREATE" && (tab === "VIDEO" || tab === "MULTI")) ? "on" : ""}
            onClick={() => (t === "GALLERY" ? A.openFiles() : t === "PROMPT_AI" ? (tab !== "PROMPT_AI" && tab !== "AGENT" && A.setTab(aiTab())) : t === "CHAT" ? (tab !== "CHAT" && tab !== "STORY" && A.setTab(chatTab())) : t === "CREATE" ? (tab !== "CREATE" && tab !== "VIDEO" && tab !== "MULTI" && A.setTab(createTab())) : A.setTab(t))} title={label}>
            <span className="pill"><Icon size={22} /></span><span className="lbl">{label}</span>
          </button>
        ))}
      </nav>
      {viewer && <Viewer names={viewer.names} start={viewer.index} />}
      {toasts}
    </div>
  );
}

export const stateColor = (s: ServerState | null) =>
  s?.state === "ready" ? "var(--ready)" : s?.state === "starting" || s?.state === "stopping" ? "var(--busy)" : s?.state === "error" ? "#ef4444" : "var(--off)";

const stateLabel = (s: ServerState | null) =>
  ({ ready: "Ready", starting: "Starting", stopping: "Stopping", error: "Error", off: "Off" } as Record<string, string>)[s?.state ?? ""] ?? "…";

function StatusPill({ s, offline }: { s: ServerState | null; offline: boolean }) {
  const stuck = !offline && s?.stuck;
  const color = offline ? "#ef4444" : stuck ? "var(--busy)" : stateColor(s);
  // Only the dot, as on the phone; the words show on hover and are read by screen readers.
  const words = offline ? "No server" : stuck ? "Stuck" : stateLabel(s) + (s?.gpu && s.state !== "off" ? ` · ${s.gpu}` : "");
  return <span className="dot" role="img" aria-label={words} title={words}
    style={{ background: color, width: 12, height: 12, display: "inline-block", flex: "none" }} />;
}

const MODE_HINT: Record<string, string> = { sex: "Adult content", bdsm: "Kink and bondage", hentai: "Adult anime art", presex: "Your own sex plan", ansex: "Your own sex plan", hesex: "Your own sex plan", god: "Everything, plus Multi" };

/** The content mode, as a small menu in the header (it tints the app and picks the LoRAs and checks). */
function ModePicker() {
  const mode = useApp((s) => s.mode);
  const [open, setOpen] = useState(false);
  useEffect(() => {
    if (!open) return;
    const close = () => setOpen(false);
    window.addEventListener("click", close);
    return () => window.removeEventListener("click", close);
  }, [open]);
  return (
    <div className="mode-pick" onClick={(e) => e.stopPropagation()}>
      <button type="button" aria-haspopup="menu" aria-expanded={open} onClick={() => setOpen(!open)}>
        <span className="swatch" />{modeLabel(mode)}<ChevronDown size={14} />
      </button>
      {open && (
        <div className="menu" role="menu">
          {MODES.map((m) => (
            <button key={m} role="menuitemradio" aria-checked={m === mode} className={m === mode ? "on" : ""} onClick={() => { A.selectMode(m); setOpen(false); }}>
              <span className="grow"><span className="block">{modeLabel(m)}</span><span className="hint">{MODE_HINT[m] ?? ""}</span></span>
              {m === mode && <Check size={16} />}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}

const AI_KEY = "imagegen.ai_tab";
/** Where the AI icon goes: the last of Prompt AI / Agent. */
const aiTab = (): Tab => (localStorage.getItem(AI_KEY) === "AGENT" ? "AGENT" : "PROMPT_AI");

/** AI: Prompt AI and the Agent, one switch apart. */
function AiScreen() {
  const tab = useApp((x) => x.tab);
  const pick = (t: Tab) => { localStorage.setItem(AI_KEY, t); A.setTab(t); };
  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%" }}>
      <div className="segmented files-switch" role="tablist">
        <button role="tab" className={tab === "PROMPT_AI" ? "on" : ""} onClick={() => pick("PROMPT_AI")}><Lightbulb size={18} />Prompt AI</button>
        <button role="tab" className={tab === "AGENT" ? "on" : ""} onClick={() => pick("AGENT")}><Bot size={18} />Agent</button>
      </div>
      <div style={tab === "AGENT" ? { flex: 1, minHeight: 0, display: "flex", flexDirection: "column" } : { flex: 1, minHeight: 0, overflowY: "auto" }}>
        {tab === "AGENT" ? <AgentScreen /> : <PromptAiScreen />}
      </div>
    </div>
  );
}

const CHAT_KEY = "chat_view";
/** Where the Chat icon goes: the last of Chat / Role play / Story. */
const chatTab = (): Tab => (localStorage.getItem(CHAT_KEY) === "STORY" ? "STORY" : "CHAT");

/** Chat: plain chat, role play and stories, one switch apart (one icon in the bottom bar). */
function ChatHub() {
  const { tab, chatMode, replying, mode } = useApp();
  const now = tab === "STORY" ? "story" : chatMode;
  const pick = (v: "plain" | "roleplay" | "story") => {
    localStorage.setItem(CHAT_KEY, v === "story" ? "STORY" : "CHAT");
    if (v === "story") return A.setTab("STORY");
    if (!replying && v !== chatMode) A.setChatMode(v);
    A.setTab("CHAT");
  };
  const views: ["plain" | "roleplay" | "story", string, typeof Zap][] = [["plain", "Chat", MessageCircle], ["roleplay", "Role play", Drama]];
  if (!noStories(mode)) views.push(["story", "Story", BookOpen]);
  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%" }}>
      <div className="segmented files-switch" role="tablist">
        {views.map(([v, l, Icon]) => (
          <button key={v} role="tab" aria-selected={now === v} className={now === v ? "on" : ""} disabled={replying && now !== v && v !== "story"}
            onClick={() => pick(v)}><Icon size={18} />{l}</button>
        ))}
      </div>
      <div style={tab === "STORY" ? { flex: 1, minHeight: 0, overflowY: "auto" } : { flex: 1, minHeight: 0, display: "flex", flexDirection: "column" }}>
        {tab === "STORY" ? <StoryScreen /> : <ChatScreen />}
      </div>
    </div>
  );
}

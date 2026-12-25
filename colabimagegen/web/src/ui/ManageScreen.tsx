// Manage: everything the server knows, in one tab. Picture models and LoRAs (edit, remove, add), chat models
// (rename, remove, put back) and Find (search civitai.red, Civitai and Hugging Face and add to the catalog).
import { useEffect, useState } from "react";
import { Cpu, Pencil, RotateCcw, Trash2 } from "lucide-react";
import { A, call, errorText, say, useApp } from "../store";
import { LlmManaged } from "../api";
import { Btn, Card, Chip, Chips, Dialog, Field, HelpButton, IconBtn, Spinner } from "./common";
import { CatalogScreen } from "./CatalogScreen";
import { SearchScreen } from "./SearchScreen";

type View = "models" | "loras" | "chat" | "find";
const VIEWS: [View, string][] = [["models", "Picture models"], ["loras", "LoRAs"], ["chat", "Chat models"], ["find", "Find"]];
const ROLE: Record<string, string> = { chat: "Chat, role play & stories", prompt: "Agent & Prompt AI" };

export function ManageScreen() {
  const view = useApp((x) => x.manageView);
  const pick = (v: View) => { useApp.setState({ manageView: v }); localStorage.setItem("manage_view", v); };
  return (
    <>
      <div className="page manage-switch">
        <div className="row nowrap">
          <Chips>{VIEWS.map(([v, l]) => <Chip key={v} on={view === v} onClick={() => pick(v)}>{l}</Chip>)}</Chips>
          <span className="grow" />
          <HelpButton topic="MANAGE" />
        </div>
      </div>
      {view === "models" && <CatalogScreen embedded show="models" />}
      {view === "loras" && <CatalogScreen embedded show="loras" />}
      {view === "chat" && <ChatModels />}
      {view === "find" && <SearchScreen embedded />}
    </>
  );
}

function ChatModels() {
  const [list, setList] = useState<LlmManaged[] | null>(null);
  const [editing, setEditing] = useState<LlmManaged | null>(null);
  const [removing, setRemoving] = useState<LlmManaged | null>(null);
  const [title, setTitle] = useState("");
  const load = () => call((c) => c.llmManage()).then(setList).catch((e) => say(errorText(e)));
  useEffect(() => { load(); }, []);
  const edit = async (m: LlmManaged, b: { title?: string; removed?: boolean }) => {
    try { setList(await call((c) => c.llmEdit(m.name, b))); A.refreshState(); } catch (e) { say(errorText(e)); }
  };
  if (!list) return <div className="page"><Spinner size={32} /></div>;
  const shown = list.filter((m) => !m.removed), removed = list.filter((m) => m.removed);
  return (
    <div className="page">
      <p className="small muted">The chat models the server offers. Rename one, or remove it from every list (Settings, the agent, stories, Models on the GPU); Removed keeps it so you can put it back.</p>
      <Btn kind="outlined" icon={Cpu} full onClick={() => A.setPage("models")}>Models on the GPU: download, start, stop</Btn>
      {Object.keys(ROLE).map((role) => {
        const rows = shown.filter((m) => m.role === role);
        return rows.length ? <Card key={role} title={ROLE[role]}>
          {rows.map((m) => <div key={m.name} className="row nowrap model-line">
            <div className="grow"><p className="body">{m.name}{m.sizeGb ? <span className="small muted"> · {m.sizeGb} GB</span> : null}</p>
              {m.title && <p className="small muted">{m.title}</p>}</div>
            <IconBtn icon={Pencil} label="Edit" onClick={() => { setEditing(m); setTitle(m.title); }} />
            <IconBtn icon={Trash2} label="Remove" onClick={() => setRemoving(m)} />
          </div>)}
        </Card> : null;
      })}
      {removed.length > 0 && <Card title={`Removed (${removed.length})`}>
        {removed.map((m) => <div key={m.name} className="row nowrap model-line">
          <div className="grow"><p className="body muted">{m.name}</p><p className="small muted">{ROLE[m.role] ?? m.role}</p></div>
          <Btn kind="text" icon={RotateCcw} onClick={() => edit(m, { removed: false })}>Put back</Btn>
        </div>)}
      </Card>}
      <div style={{ height: 24 }} />
      {editing && <Dialog title={`Edit ${editing.name}`} onClose={() => setEditing(null)} actions={<>
        <Btn kind="text" onClick={() => setEditing(null)}>Cancel</Btn>
        <Btn onClick={() => { const m = editing; setEditing(null); edit(m, { title }); }}>Save</Btn>
      </>}>
        <Field label="Description shown with it" rows={3} value={title} onChange={setTitle} hint="Empty brings back the original text." />
        <p className="small muted">Source: {editing.source || "—"}</p>
      </Dialog>}
      {removing && <Dialog title={`Remove ${removing.name}?`} onClose={() => setRemoving(null)} actions={<>
        <Btn kind="text" onClick={() => setRemoving(null)}>Cancel</Btn>
        <Btn kind="danger" onClick={() => { const m = removing; setRemoving(null); edit(m, { removed: true }); }}>Remove</Btn>
      </>}><p className="body">It leaves every list and is stopped if it is on the GPU. It stays under Removed, so you can put it back.</p></Dialog>}
    </div>
  );
}

import { useEffect, useRef, useState } from "react";
import { BookOpen, ChevronDown, ChevronUp, Cloud, CloudUpload, FileDown, FileUp, FolderOpen, MessageSquarePlus, Pencil, Plus, RefreshCw, Send, Trash2, Undo2 } from "lucide-react";
import { useApp, A, currentChatModel, currentCharacter } from "../store";
import { ChatMsg, SavedChatInfo, llmBusy, llmReady } from "../api";
import { Character, newId } from "../characters";
import { fmtDay } from "./MultiScreen";
import { Btn, Dialog, Field, GpuNeeded, IconBtn, LlmModelCard, Picker, Progress, SmallAction, llmStateText } from "./common";

/** Roleplay chat with a character, run by the big chat model (which has the GPU to itself). */
export function ChatScreen() {
  const st = useApp();
  const m = currentChatModel(st);
  const c = currentCharacter(st);
  const [showModel, setShowModel] = useState(!m || !llmReady(m));
  const [editing, setEditing] = useState<Character | null>(null);
  const [confirmClear, setConfirmClear] = useState(false);
  const [input, setInput] = useState("");
  const [toStory, setToStory] = useState(false);
  const [storyTitle, setStoryTitle] = useState("");
  const [storyNotes, setStoryNotes] = useState("");
  const [sessions, setSessions] = useState(false);
  const [saving, setSaving] = useState(false);
  const [saveTitle, setSaveTitle] = useState("");
  const savedTitle = st.savedChats.find((x) => x.id === st.chatSavedId)?.title;
  const list = useRef<HTMLDivElement>(null);
  const plain = st.chatMode === "plain";
  const them = plain ? m?.name ?? "Model" : c?.name ?? "";
  const shown: ChatMsg[] = [];
  if (!plain && c?.greeting.trim()) shown.push({ role: "assistant", content: c.greeting });
  shown.push(...st.chatMessages);
  if (st.replying) shown.push({ role: "assistant", content: st.replyText || "…" });
  useEffect(() => { list.current?.scrollTo({ top: list.current.scrollHeight, behavior: "smooth" }); }, [shown.length, st.replyText.length]);
  useEffect(() => { if (m && llmReady(m)) setShowModel(false); }, [m?.name, m?.state]); // eslint-disable-line react-hooks/exhaustive-deps
  const ready = !!m && llmReady(m);
  const send = () => { if (!ready || st.replying) return; A.sendChat(input); setInput(""); };

  return (
    <div className="chat-page">
      <div className="col" style={{ padding: "6px 12px" }}>
        <div className="segmented" role="tablist">
          {([["roleplay", "Role play"], ["plain", "Chat"]] as const).map(([id, l]) => (
            <button key={id} role="tab" aria-selected={st.chatMode === id} className={st.chatMode === id ? "on" : ""}
              disabled={st.replying} onClick={() => A.setChatMode(id)}>{l}</button>
          ))}
        </div>
        <div className="row nowrap">
          <span className="small grow ellipsis muted">{st.chatSavedId ? <><Cloud size={14} style={{ verticalAlign: "-2px" }} /> {savedTitle ?? "Saved chat"} · saves itself</> : "Not saved"}</span>
          <SmallAction icon={FolderOpen} label="Saved chats" disabled={st.replying} onClick={() => { A.refreshSavedChats(); setSessions(true); }} />
          <SmallAction icon={MessageSquarePlus} label="New chat" disabled={st.replying || !st.chatMessages.length} onClick={() => setConfirmClear(true)} />
        </div>
        <GpuNeeded what="the chat" />
        <div className="row nowrap">
          <span className={"label grow ellipsis " + (ready ? "ok" : "muted")}>{(m?.name ?? "No chat model") + " · " + (m ? llmStateText(m) : "")}</span>
          <IconBtn icon={showModel ? ChevronUp : ChevronDown} label="Chat model" onClick={() => setShowModel(!showModel)} />
        </div>
        {(showModel || (m && llmBusy(m))) && (
          <div style={{ maxHeight: 320, overflowY: "auto" }}>
            <LlmModelCard title="Chat model" models={(st.state?.llms ?? []).filter((x) => x.role === "chat")} current={m}
              note="Uses the whole GPU: images and videos wait until you stop it. The first start in a GPU session downloads it (a few minutes)."
              onPick={A.selectChatModel} />
          </div>
        )}
        {plain ? <p className="tiny muted">Plain chat: only your messages and the replies go to the model, no character, names or instructions.</p> :
        <div className="row nowrap">
          <div className="grow"><Picker label="Character" value={c} options={st.characters} disabled={st.replying} text={(x) => x?.name ?? ""} onPick={(x) => x && A.selectCharacter(x.id)} /></div>
          <SmallAction icon={Pencil} label="Edit" disabled={!c || st.replying} onClick={() => setEditing(c)} />
          <SmallAction icon={Plus} label="New" disabled={st.replying} onClick={() => setEditing({ id: newId(), name: "", persona: "", scenario: "", greeting: "", userName: "You" })} />
        </div>}
      </div>
      <div className="chat-list" ref={list}>
        {!shown.length && <p className="body muted">{plain ? "Ask anything." : "Say something to start the scene."}</p>}
        {shown.map((msg, i) => (
          <div key={i} className={"bubble " + (msg.role === "user" ? "mine" : "theirs")}>
            <div className="tiny muted">{msg.role === "user" ? (plain ? "You" : c?.userName || "You") : them}</div>
            <div className="body" style={{ fontStyle: msg.content.startsWith("*") && msg.content.endsWith("*") ? "italic" : "normal" }}>{msg.content}</div>
          </div>
        ))}
      </div>
      {st.replying && <><Progress /><p className="tiny muted" style={{ padding: "0 12px" }}>{`${them} is ${st.replyStatus || "writing"}…`.replace("……", "…")}</p></>}
      {!ready && <p className="small muted" style={{ padding: "0 12px" }}>Start the chat model (click its name above) to talk.</p>}
      <div className="row nowrap" style={{ justifyContent: "space-evenly", padding: "0 4px" }}>
        <SmallAction icon={RefreshCw} label="Again" disabled={st.replying || st.chatMessages[st.chatMessages.length - 1]?.role !== "assistant"} onClick={() => A.regenerate()} />
        <SmallAction icon={Undo2} label="Undo" disabled={st.replying || !st.chatMessages.length} onClick={() => A.undoChat()} />
        <SmallAction icon={Trash2} label="Start over" disabled={st.replying || !st.chatMessages.length} onClick={() => setConfirmClear(true)} />
        {!st.chatSavedId && <SmallAction icon={CloudUpload} label="Save" disabled={!st.chatMessages.length || st.actionBusy} onClick={() => { setSaveTitle(""); setSaving(true); }} />}
        <SmallAction icon={FileDown} label="Save .txt" disabled={!st.chatMessages.length} onClick={() => A.exportChat()} />
        {!plain && <SmallAction icon={BookOpen} label="Make story" disabled={st.replying || st.actionBusy || !st.chatMessages.length}
          onClick={() => { setStoryTitle(""); setToStory(true); }} />}
      </div>
      <div className="row nowrap" style={{ padding: "0 4px 10px 12px" }}>
        <div className="grow field">
          <textarea rows={2} value={input} placeholder={plain ? "Message. Enter sends, Shift+Enter: new line" : `Message ${c?.name ?? ""} (empty: let them go on). Enter sends, Shift+Enter: new line`}
            onChange={(e) => setInput(e.target.value)} onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); send(); } }} />
        </div>
        <IconBtn icon={Send} label="Send" disabled={!ready || st.replying} onClick={send} />
      </div>
      {editing && <CharacterDialog start={editing} onClose={() => setEditing(null)} />}
      {toStory && (
        <Dialog title="Make it a story" onClose={() => setToStory(false)} actions={<>
          <Btn kind="text" onClick={() => setToStory(false)}>Cancel</Btn>
          <Btn icon={BookOpen} disabled={!storyTitle.trim()} onClick={() => { setToStory(false); A.chatToStory(storyTitle, storyNotes); }}>Write it</Btn>
        </>}>
          <p className="small muted">The chat model turns the whole roleplay with {c?.name} into a story in prose, part by part, in order. It opens on the Story tab; this chat stays as it is.</p>
          <Field label="Title" value={storyTitle} onChange={setStoryTitle} placeholder={`A night with ${c?.name ?? ""}`} />
          <Field label="Extra instructions (optional)" rows={2} value={storyNotes} onChange={setStoryNotes} placeholder="First person, from my side; slow build-up…" />
        </Dialog>
      )}
      {confirmClear && (
        <Dialog title={st.chatSavedId ? "Start a new chat?" : "Start over?"} onClose={() => setConfirmClear(false)} actions={<>
          <Btn kind="text" onClick={() => setConfirmClear(false)}>Cancel</Btn>
          <Btn onClick={() => { A.clearChat(); setConfirmClear(false); }}>{st.chatSavedId ? "New chat" : "Start over"}</Btn>
        </>}><p className="body">{st.chatSavedId ? `"${savedTitle ?? "This chat"}" stays in Saved chats: open it there to go on with it.`
          : plain ? "This deletes the conversation. Tap Save first to keep it." : `This deletes the conversation with ${c?.name} (tap Save first to keep it). The character stays.`}</p></Dialog>
      )}
      {saving && (
        <Dialog title="Save this chat" onClose={() => setSaving(false)} actions={<>
          <Btn kind="text" onClick={() => setSaving(false)}>Cancel</Btn>
          <Btn icon={CloudUpload} onClick={() => { setSaving(false); A.saveChatSession(saveTitle); }}>Save</Btn>
        </>}>
          <p className="small muted">It is kept on the server: open it later from Saved chats, here or on the phone, and go on where you left off. Once saved, it saves itself after every message.</p>
          <Field label="Title (optional)" value={saveTitle} onChange={setSaveTitle} placeholder={plain ? "Taken from your first message" : `${c?.name ?? ""}: …`} />
        </Dialog>
      )}
      {sessions && <SavedChatsDialog onClose={() => setSessions(false)} />}
    </div>
  );
}

function CharacterDialog({ start, onClose }: { start: Character; onClose: () => void }) {
  const [c, setC] = useState(start);
  const isNew = !useApp((x) => x.characters).some((x) => x.id === start.id);
  return (
    <Dialog title={isNew ? "New character" : `Edit ${start.name}`} onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn disabled={!c.name.trim() || !c.persona.trim()} onClick={() => { A.saveCharacter({ ...c, name: c.name.trim() }); onClose(); }}>Save</Btn>
    </>}>
      <Field label="Name" value={c.name} onChange={(v) => setC({ ...c, name: v })} />
      <Field label="Who they are (looks, personality, age 21+)" rows={3} value={c.persona} onChange={(v) => setC({ ...c, persona: v })} />
      <Field label="Scenario (where, what is happening)" rows={2} value={c.scenario} onChange={(v) => setC({ ...c, scenario: v })} />
      <Field label="First message (optional)" rows={2} value={c.greeting} onChange={(v) => setC({ ...c, greeting: v })} />
      <Field label="Your name in the story" value={c.userName} onChange={(v) => setC({ ...c, userName: v })} />
      {!isNew && <div><Btn kind="danger-outlined" onClick={() => { A.deleteCharacter(start.id); onClose(); }}>Delete this character</Btn></div>}
    </Dialog>
  );
}

/** Saved chats on the server: open one to go on with it; rename or delete them. */
function SavedChatsDialog({ onClose }: { onClose: () => void }) {
  const list = useApp((x) => x.savedChats);
  const current = useApp((x) => x.chatSavedId);
  const [renaming, setRenaming] = useState<SavedChatInfo | null>(null);
  const [title, setTitle] = useState("");
  const [deleting, setDeleting] = useState<SavedChatInfo | null>(null);
  const file = useRef<HTMLInputElement>(null);
  return (
    <Dialog title="Saved chats" onClose={onClose} actions={<>
      <Btn kind="text" icon={FileUp} onClick={() => file.current?.click()}>Import .txt</Btn>
      <Btn kind="text" onClick={onClose}>Close</Btn>
    </>}>
      <input ref={file} type="file" accept=".txt,text/plain" hidden onChange={(e) => {
        const f = e.target.files?.[0]; e.target.value = "";
        if (f) { A.importChatFile(f); onClose(); }
      }} />
      {!list.length && <p className="small muted">No saved chats yet. Tap Save under a conversation to keep it here, or import a chat you saved as .txt.</p>}
      {list.map((x) => (
        <div key={x.id} className="row nowrap">
          <div className="grow col" style={{ cursor: "pointer", padding: "6px 0" }} onClick={() => { A.openSavedChat(x.id); onClose(); }}>
            <span className={"title-s ellipsis" + (x.id === current ? " ok" : "")}>{x.title}</span>
            <span className="small muted">{x.mode === "plain" ? "Chat" : x.character ?? "Role play"} · {x.count} messages · {fmtDay(x.updated)}{x.id === current ? " · open" : ""}</span>
          </div>
          <IconBtn icon={Pencil} label="Rename" onClick={() => { setTitle(x.title); setRenaming(x); }} />
          <IconBtn icon={Trash2} label="Delete" onClick={() => setDeleting(x)} />
        </div>
      ))}
      {renaming && (
        <Dialog title="Rename" onClose={() => setRenaming(null)} actions={<>
          <Btn kind="text" onClick={() => setRenaming(null)}>Cancel</Btn>
          <Btn disabled={!title.trim()} onClick={() => { A.renameSavedChat(renaming.id, title); setRenaming(null); }}>Rename</Btn>
        </>}><Field label="Title" value={title} onChange={setTitle} /></Dialog>
      )}
      {deleting && (
        <Dialog title="Delete this saved chat?" onClose={() => setDeleting(null)} actions={<>
          <Btn kind="text" onClick={() => setDeleting(null)}>Cancel</Btn>
          <Btn kind="text" onClick={() => { A.deleteSavedChat(deleting.id); setDeleting(null); }}>Delete</Btn>
        </>}><p className="body">"{deleting.title}" is removed from the server.</p></Dialog>
      )}
    </Dialog>
  );
}

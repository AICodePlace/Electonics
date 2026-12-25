import { useState } from "react";
import { ArrowLeft, Cpu, Eye, EyeOff, LogOut } from "lucide-react";
import { useApp, A, currentChatModel, currentPromptModel } from "../store";
import { Btn, Card, Field, HelpButton, IconBtn, LlmModelCard, Spinner, Switch } from "./common";

/** Settings (the gear): the AI models, then the connection. */
export function SettingsScreen() {
  const client = useApp((s) => s.client);
  if (!client) return <SetupScreen />;
  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%" }}>
      <div className="subpage-bar">
        <IconBtn icon={ArrowLeft} label="Back" onClick={() => A.setPage(null)} />
        <h1 className="ellipsis grow">Settings</h1>
        <HelpButton topic="SETTINGS" />
      </div>
      <div className="page">
        <ModelsSettings />
        <Card title="Connection"><SetupScreen embedded /></Card>
      </div>
    </div>
  );
}

/** Which chat model and prompt model to use. Loading and unloading is automatic: you can still start or stop one here. */
export function ModelsSettings() {
  const st = useApp();
  const llms = st.state?.llms ?? [];
  return (
    <>
      <Card title="AI models" icon={Cpu}>
        <p className="small muted">Models start and stop by themselves. A big chat model needs the whole GPU, so pictures and videos wait
          until a story or chat reply is finished, and a chat or story waits until the pictures being made are done; then the right
          model is loaded and the other one unloaded. The first start in a GPU session also downloads the model (a few minutes).</p>
      </Card>
      <Btn kind="outlined" icon={Cpu} full onClick={() => A.setPage("models")}>Models on the GPU: download, start, stop</Btn>
      <LlmModelCard title="Chat and story model" models={llms.filter((x) => x.role === "chat")} current={currentChatModel(st)}
        note="Writes the chat replies and the stories. Uses the whole GPU while it is loaded." onPick={A.selectChatModel} />
      <LlmModelCard title="Prompt AI model" models={llms.filter((m) => m.role === "prompt")} current={currentPromptModel(st)}
        note="Writes the prompts (Prompt AI, Multi, Illustrate, Cover). Small enough to run beside images and videos; the bigger one writes better prompts."
        onPick={(n) => A.updateAi({ aiModel: n })} />
    </>
  );
}

export function SetupScreen({ embedded }: { embedded?: boolean } = {}) {
  const client = useApp((s) => s.client);
  const busy = useApp((s) => s.actionBusy);
  const [url, setUrl] = useState(A.savedUrl() || window.location.origin);
  const [key, setKey] = useState(A.savedKey());
  const [show, setShow] = useState(false);
  const [remember, setRemember] = useState(true);
  return (
    <form className="setup" onSubmit={(e) => { e.preventDefault(); A.connect(url, key, remember); }}>
      {!embedded && <h1 className="title-l">ImageGen</h1>}
      <p className="body muted">
        Connect to your ImageGen server. The key is the one install.sh printed at the end (it is also in /etc/colabimggen.env).
        When this page is served by the server itself, the address is already right.
      </p>
      <Field label="Server address" value={url} onChange={setUrl} placeholder="img.example.com" />
      <div className="pass-wrap">
        <Field label="Key" value={key} onChange={setKey} type={show ? "text" : "password"} placeholder="xxxxx-xxxxx-xxxxx-xxxxx-xxxxx" />
        <IconBtn icon={show ? EyeOff : Eye} label="Show key" onClick={() => setShow(!show)} />
      </div>
      <Switch on={remember} onChange={setRemember} label="Remember the key on this browser"
        hint="Off: it is forgotten when this tab closes. Don't keep it on a shared computer." />
      <Btn type="submit" big full disabled={busy || !key.trim()}>{busy ? <Spinner /> : "Connect"}</Btn>
      {client && <>
        {!embedded && <Btn kind="text" full onClick={() => A.setPage(null)}>Cancel</Btn>}
        <Btn kind="danger-outlined" icon={LogOut} full onClick={() => A.forget()}>Forget the key on this browser</Btn>
        <p className="tiny muted" style={{ textAlign: "center" }}>ImageGen {__APP_VERSION__}</p>
      </>}
    </form>
  );
}

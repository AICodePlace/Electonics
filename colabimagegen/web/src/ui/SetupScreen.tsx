import { useState } from "react";
import { Eye, EyeOff, LogOut } from "lucide-react";
import { useApp, A } from "../store";
import { Btn, Field, IconBtn, Spinner, Switch } from "./common";

export function SetupScreen() {
  const client = useApp((s) => s.client);
  const busy = useApp((s) => s.actionBusy);
  const [url, setUrl] = useState(A.savedUrl() || window.location.origin);
  const [key, setKey] = useState(A.savedKey());
  const [show, setShow] = useState(false);
  const [remember, setRemember] = useState(true);
  return (
    <form className="setup" onSubmit={(e) => { e.preventDefault(); A.connect(url, key, remember); }}>
      <h1 className="title-l">ImageGen</h1>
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
        <Btn kind="text" full onClick={() => A.setPage(null)}>Cancel</Btn>
        <Btn kind="danger-outlined" icon={LogOut} full onClick={() => A.forget()}>Forget the key on this browser</Btn>
      </>}
    </form>
  );
}

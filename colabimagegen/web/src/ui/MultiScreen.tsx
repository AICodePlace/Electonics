import { useEffect } from "react";
import { Ban, Images, Layers, Sparkles } from "lucide-react";
import { useApp, A, currentPromptModel } from "../store";
import { Batch, BatchItem, isReady, splitIdeas } from "../api";
import { TemplatesButton } from "./Extras";
import { Btn, Card, Chip, Chips, Field, GpuNeeded, Progress, Switch, Thumb } from "./common";

export const fmtDay = (t: number) => new Date(t * 1000).toLocaleString(undefined, { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });

/** God mode's multi generator: one idea per paragraph; each goes through Prompt AI and is then made on the server. */
export function MultiScreen() {
  const st = useApp();
  const ideas = splitIdeas(st.multiText);
  useEffect(() => {
    A.refreshBatches();
    const t = setInterval(() => A.refreshBatches(), 5000);
    return () => clearInterval(t);
  }, []);
  const running = st.batches.find((b) => b.status === "running");
  const pm = currentPromptModel(st);
  return (
    <div className="page">
      <GpuNeeded what="the multi generator" />
      <Card title="Multi generator" icon={Layers}>
        <p className="small muted">Write one idea per paragraph, with a blank line between ideas. Each idea goes to Prompt AI, which writes the prompt and picks the model and LoRAs, then the picture is made. It all runs on your server: close the page and come back later, the pictures are in the gallery.</p>
        <div className="row nowrap field-tools"><span className="grow" />
          <TemplatesButton kind="image" onUse={(p) => A.updateMultiText((st.multiText.trim() ? st.multiText.trim() + "\n\n" : "") + p)} /></div>
        <Field label="Ideas" rows={12} value={st.multiText} onChange={A.updateMultiText}
          placeholder={"a redhead in red latex on a leather sofa\n\na zombie bride in a foggy graveyard\n\n…"} />
        <p className="body">{ideas.length} idea{ideas.length === 1 ? "" : "s"} · up to 150</p>
        <span className="small">Pictures per idea</span>
        <Chips>{[1, 2, 3, 4].map((n) => <Chip key={n} on={st.multiCount === n} onClick={() => A.updateMultiCount(n)}>{n}</Chip>)}</Chips>
        <Switch on={st.multiLabel} onChange={A.updateMultiLabel} label="Print the model and LoRAs" hint="in a band under each picture" />
        {pm && <p className="small muted">Prompt model: {pm.name} (change it on the Prompt tab)</p>}
        <Btn full icon={Sparkles} disabled={!isReady(st.state) || !ideas.length || !!running || st.actionBusy} onClick={() => A.startBatch()}>
          {running ? "A multi generation is running" : `Generate ${ideas.length * st.multiCount} pictures`}
        </Btn>
      </Card>
      {st.batches.map((b) => <BatchCard key={b.id} b={b} />)}
    </div>
  );
}

function BatchCard({ b }: { b: Batch }) {
  const busy = useApp((x) => x.actionBusy);
  const done = b.items.filter((i) => i.status === "done").length;
  const finished = b.items.filter((i) => ["done", "error", "cancelled"].includes(i.status)).length;
  return (
    <Card title={`${fmtDay(b.created)} · ${done} of ${b.items.length} made`}>
      {b.status === "running" ? <>
        <Progress value={finished / Math.max(1, b.items.length)} />
        <div className="row nowrap"><span className="small grow">Running: you can close the page.</span>
          <Btn kind="text" icon={Ban} disabled={busy} onClick={() => A.cancelBatch(b.id)}>Cancel the rest</Btn></div>
      </> : <p className="small">{b.status === "cancelled" ? "Cancelled" : "Finished"}</p>}
      {b.items.map((it, i) => <ItemRow key={i} n={i + 1} it={it} />)}
      <Btn kind="outlined" icon={Images} full onClick={() => { A.setTab("GALLERY"); A.refreshGallery(); }}>Open the gallery</Btn>
    </Card>
  );
}

function ItemRow({ n, it }: { n: number; it: BatchItem }) {
  const text = ({ waiting: "waiting", writing: "Prompt AI is writing the prompt…", generating: `making the picture with ${it.model ?? ""}…`,
    done: `done · ${it.model ?? ""}`, cancelled: "cancelled" } as Record<string, string>)[it.status] ?? `failed: ${it.error ?? ""}`;
  return (
    <div className="col">
      <p className="body clamp2">{n}. {it.idea}</p>
      <p className={"small " + (it.status === "done" ? "ok" : it.status === "error" ? "err" : "muted")}>{text}</p>
      {it.images.length > 0 && <div className="row">{it.images.map((name, i) => <div key={name} className="thumb-72"><Thumb name={name} onClick={() => A.openViewer(it.images, i)} /></div>)}</div>}
    </div>
  );
}

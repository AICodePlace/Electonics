import { useEffect } from "react";
import { Ban, Film, Image as ImageIcon, Images, Layers, Sparkles } from "lucide-react";
import { useApp, A, currentPromptModel } from "../store";
import { Batch, BatchItem, isReady, splitIdeas, videoModelsIn } from "../api";
import { TemplatesButton } from "./Extras";
import { Btn, Card, Chip, Chips, Field, GpuNeeded, MediaSwitch, Progress, Switch, Thumb } from "./common";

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
  const video = st.multiVideo;
  const noVideoModel = video && !!st.state && !videoModelsIn(st.state, st.mode).length;
  const total = video ? ideas.length : ideas.length * st.multiCount;
  return (
    <div className="page">
      <MediaSwitch kind="MULTI" />
      <GpuNeeded what="the multi generator" />
      <Card title="Multi generator" icon={Layers}>
        <Chips>
          <Chip on={!video} onClick={() => A.updateMultiVideo(false)}><ImageIcon size={16} /> Photos</Chip>
          <Chip on={video} onClick={() => A.updateMultiVideo(true)}><Film size={16} /> Videos</Chip>
        </Chips>
        <p className="small muted">Write one idea per paragraph, with a blank line between ideas. Each idea goes to Prompt AI, which writes the prompt and picks the model and LoRAs, then the {video ? "video clip" : "picture"} is made. It all runs on your server: close the page and come back later, the {video ? "videos" : "pictures"} are in the gallery.</p>
        <div className="row nowrap field-tools"><span className="grow" />
          <TemplatesButton key={video ? "v" : "i"} kind={video ? "video" : "image"} onUse={(p) => A.updateMultiText((st.multiText.trim() ? st.multiText.trim() + "\n\n" : "") + p)} /></div>
        <Field label="Ideas" rows={12} value={st.multiText} onChange={A.updateMultiText}
          placeholder={video ? "a woman of 30 dances slowly in a neon-lit room, camera circles her\n\nwaves crash on black rocks at sunset, slow motion\n\n…"
            : "a redhead in red latex on a leather sofa\n\na zombie bride in a foggy graveyard\n\n…"} />
        <p className="body">{ideas.length} idea{ideas.length === 1 ? "" : "s"} · up to 150</p>
        {video ? <>
          <span className="small">Length of each clip</span>
          <Chips>{[0, 2, 3, 4, 5].map((n) => <Chip key={n} on={st.multiSeconds === n} onClick={() => A.updateMultiSeconds(n)}>{n ? `${n} s` : "Auto"}</Chip>)}</Chips>
          <p className="small muted">One clip per idea, made with the video model and its LoRAs. Auto lets Prompt AI pick 2–5 s. A clip takes several minutes, so a long list runs for hours.</p>
          {noVideoModel && <p className="small err">There is no video model on the server.</p>}
        </> : <>
          <span className="small">Pictures per idea</span>
          <Chips>{[1, 2, 3, 4].map((n) => <Chip key={n} on={st.multiCount === n} onClick={() => A.updateMultiCount(n)}>{n}</Chip>)}</Chips>
          <Switch on={st.multiLabel} onChange={A.updateMultiLabel} label="Print the model and LoRAs" hint="in a band under each picture" />
        </>}
        {pm && <p className="small muted">Prompt model: {pm.name} (change it on the Prompt tab)</p>}
        <Btn full icon={Sparkles} disabled={!isReady(st.state) || !ideas.length || !!running || st.actionBusy || noVideoModel} onClick={() => A.startBatch()}>
          {running ? "A multi generation is running" : `Generate ${total} ${video ? (total === 1 ? "video" : "videos") : (total === 1 ? "picture" : "pictures")}`}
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
    <Card title={`${fmtDay(b.created)} · ${b.target === "video" ? "videos · " : ""}${done} of ${b.items.length} made`}>
      {b.status === "running" ? <>
        <Progress value={finished / Math.max(1, b.items.length)} />
        <div className="row nowrap"><span className="small grow">Running: you can close the page.</span>
          <Btn kind="text" icon={Ban} disabled={busy} onClick={() => A.cancelBatch(b.id)}>Cancel the rest</Btn></div>
      </> : <p className="small">{b.status === "cancelled" ? "Cancelled" : "Finished"}</p>}
      {b.items.map((it, i) => <ItemRow key={i} n={i + 1} it={it} video={b.target === "video"} />)}
      <Btn kind="outlined" icon={Images} full onClick={() => { A.setTab("GALLERY"); A.refreshGallery(); }}>Open the gallery</Btn>
    </Card>
  );
}

function ItemRow({ n, it, video }: { n: number; it: BatchItem; video: boolean }) {
  const text = ({ waiting: "waiting", writing: "Prompt AI is writing the prompt…", generating: `making the ${video ? "video" : "picture"} with ${it.model ?? ""}…`,
    done: `done · ${it.model ?? ""}`, cancelled: "cancelled" } as Record<string, string>)[it.status] ?? `failed: ${it.error ?? ""}`;
  return (
    <div className="col">
      <p className="body clamp2">{n}. {it.idea}</p>
      <p className={"small " + (it.status === "done" ? "ok" : it.status === "error" ? "err" : "muted")}>{text}</p>
      {it.images.length > 0 && <div className="row">{it.images.map((name, i) => <div key={name} className="thumb-72"><Thumb name={name} onClick={() => A.openViewer(it.images, i)} /></div>)}</div>}
    </div>
  );
}

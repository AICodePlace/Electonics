import { noStories } from "../api";
import { useEffect } from "react";
import { BookOpen, Check, Copy, Eraser, Film, Image as ImageIcon, Lightbulb, PenLine, Play, RefreshCw, Sparkles, Settings, Square, Wand2, X } from "lucide-react";
import { useApp, A, currentPromptModel, say } from "../store";
import { isReady, planRunning } from "../api";
import { Btn, Card, Chip, Chips, Field, GpuNeeded, IconBtn, Progress, Slider, Switch, llmStateText } from "./common";
import { cap } from "./CreateScreen";

/** Prompt AI: describe an idea, get a finished prompt with the right model and LoRAs, sent to Create or Video. */
export function PromptAiScreen() {
  const st = useApp();
  const stories = !noStories(st.mode);
  const sub = st.aiTab === "story" && !stories ? "simple" : st.aiTab;
  return (
    <div className="page">
      <GpuNeeded what="Prompt AI" />
      <div className="segmented" role="tablist">
        <button role="tab" className={sub === "simple" ? "on" : ""} onClick={() => A.updateCx({ aiTab: "simple" })}><Lightbulb size={18} />Simple</button>
        <button role="tab" className={sub === "complex" ? "on" : ""} onClick={() => A.updateCx({ aiTab: "complex" })}><Sparkles size={18} />Complex</button>
        {stories && <button role="tab" className={sub === "story" ? "on" : ""} onClick={() => A.updateCx({ aiTab: "story" })}><BookOpen size={18} />Story</button>}
      </div>
      {sub === "complex" ? <ComplexPrompt /> : sub === "story" ? <StoryPrompt /> : <SimplePrompt />}
      <ModelLine />
    </div>
  );
}

function TargetSwitch() {
  const video = useApp((x) => x.aiTarget) === "video";
  return (
    <div className="segmented">
      <button className={!video ? "on" : ""} onClick={() => A.updateAi({ aiTarget: "image" })}><ImageIcon size={18} />Image</button>
      <button className={video ? "on" : ""} onClick={() => A.updateAi({ aiTarget: "video" })}><Film size={18} />Video</button>
    </div>
  );
}

/** Complex: plans many different prompts from one idea (or one carefully written prompt), then makes them all. */
function ComplexPrompt() {
  const st = useApp();
  const video = st.aiTarget === "video";
  const ready = isReady(st.state);
  const running = planRunning(st.plan);
  const items = st.planItems;
  const batch = st.batches.find((b) => b.id === st.planBatch);
  const batchOn = !!batch && batch.status === "running";
  useEffect(() => {
    if (!batchOn) return;
    const t = setInterval(() => A.refreshBatches(), 5000);
    return () => clearInterval(t);
  }, [batchOn]);
  const made = batch ? batch.items.filter((i) => i.status === "done").length : 0;
  const total = st.plan?.count ?? 0;
  return <>
    <TargetSwitch />
    <Field label="Your idea" rows={5} value={st.cxIdea} onChange={(v) => A.updateCx({ cxIdea: v })}
      placeholder={video ? "a woman in a summer dress on a beach at sunset, different moves and camera angles"
        : "deskate2 in underwear of different colours, in bed, living room and kitchen, relaxed poses"}
      hint="Name a LoRA (e.g. deskate2) or a model to use it in every prompt. Say what should change between them." />
    <Switch on={st.cxMulti} onChange={(v) => A.updateCx({ cxMulti: v })} label="Multiple prompts"
      hint="The AI plans different variations of the idea, then writes each one with the model and LoRAs that fit." />
    {st.cxMulti && <div className="row nowrap">
      <span className="label">How many</span>
      <div className="grow"><Slider value={st.cxCount} min={2} max={30} step={1} onChange={(v) => A.updateCx({ cxCount: v })} /></div>
      <span className="label" style={{ minWidth: 24, textAlign: "right" }}>{st.cxCount}</span>
    </div>}
    {running
      ? <Btn big full kind="outlined" icon={Square} onClick={() => A.cancelPlan()}>Stop writing</Btn>
      : <Btn big full icon={Wand2} disabled={!ready || !st.cxIdea.trim()} onClick={() => A.writePlan()}>
          {st.cxMulti ? `Write ${st.cxCount} prompts` : "Write the prompt"}</Btn>}
    {running && <>
      <p className="body">{cap(st.plan!.progress || (st.plan!.status === "planning" ? "planning the variations" : "writing"))}</p>
      <Progress value={st.plan!.status === "planning" || !total ? undefined : items.length / total} />
    </>}
    {items.length > 0 && <>
      <div className="row nowrap">
        <span className="label grow">{items.length} prompt{items.length === 1 ? "" : "s"}</span>
        <Btn kind="text" icon={Copy} onClick={() => { navigator.clipboard?.writeText(items.map((r) => r.prompt).join("\n\n")); say("Copied"); }}>Copy all</Btn>
        {!running && <Btn kind="text" icon={Eraser} onClick={() => A.clearPlan()}>Clear</Btn>}
      </div>
      {items.map((r, i) => (
        <Card key={i} title={<span className="row nowrap"><span className="grow">{i + 1}. {r.idea.length > 90 ? r.idea.slice(0, 90) + "…" : r.idea}</span>
          {!running && <button className="icon-btn" title="Remove" aria-label="Remove" onClick={() => A.removePlanItem(i)}><X size={16} /></button>}</span>}>
          <p className="body" style={{ userSelect: "text" }}>{r.prompt}</p>
          {r.negativePrompt?.trim() && <p className="small muted">Avoid: {r.negativePrompt}</p>}
          <p className="label">Model: {r.model}{r.seconds != null ? ` · ${Math.floor(r.seconds)} s` : ""} · {r.shape}</p>
          {r.loras.length ? <div className="chips wrap">{r.loras.map(([n, w]) => <span key={n} className="chip">{n}  {w.toFixed(2)}</span>)}</div>
            : <p className="small">No LoRA needed.</p>}
          <div className="row even">
            <Btn kind="outlined" icon={Check} onClick={() => A.applyPrompt(r, true)}>Use in {r.target === "video" ? "Video" : "Create"}</Btn>
            <Btn kind="outlined" icon={Copy} onClick={() => { navigator.clipboard?.writeText(r.prompt); say("Copied"); }}>Copy</Btn>
          </div>
        </Card>
      ))}
      {!running && <Card title="Make them all">
        {items[0].target !== "video" && <div className="row nowrap">
          <span className="label grow">Pictures of each</span>
          <Chips>{[1, 2, 3, 4].map((n) => <Chip key={n} on={st.cxPer === n} onClick={() => A.updateCx({ cxPer: n })}>{n}</Chip>)}</Chips>
        </div>}
        <Btn big full icon={Play} disabled={!ready || st.actionBusy || batchOn} onClick={() => A.runPlan()}>
          {items.length === 1 ? "Make it" : `Make all ${items.length}`}</Btn>
        {batch && <p className="small muted">{batchOn ? `Making: ${made} of ${batch.items.length} done. It goes on with the page closed; everything lands in the gallery.`
          : `Finished: ${made} of ${batch.items.length} made${batch.items.some((x) => x.status === "error") ? ` (${batch.items.filter((x) => x.status === "error").length} failed)` : ""}.`}</p>}
      </Card>}
    </>}
  </>;
}

/** Story: the reader writes what they want in their own words; the AI fills in the Story creator for them. */
function StoryPrompt() {
  const st = useApp();
  const ready = isReady(st.state);
  const p = st.stPlan;
  const edit = (k: keyof NonNullable<typeof p>, v: string) => p && A.editStoryPlan({ ...p, [k]: v });
  return <>
    <Field label="What should the story be?" rows={9} value={st.stText} onChange={(v) => A.updateSt({ stText: v })}
      placeholder={"Who the characters are, how they meet, what happens and how it ends. Write as much as you like, in your own words.\n\n" +
        "e.g. Anna (34, dark hair, shy) and her new neighbour Mark (38). They keep meeting at the pool, flirt, and one evening she invites him in…"}
      hint="The AI turns it into the Story tab's characters and a plot of numbered parts, which the story then follows part by part." />
    <div className="row nowrap">
      <span className="label grow">Parts</span>
      <Chips>{[0, 3, 4, 5, 6, 8].map((n) => <Chip key={n} on={st.stParts === n} onClick={() => A.updateSt({ stParts: n })}>{n ? n : "Auto"}</Chip>)}</Chips>
    </div>
    <Btn big full icon={Wand2} disabled={!ready || !st.stText.trim() || st.stBusy} onClick={() => A.planStory()}>{st.stBusy ? "Planning…" : p ? "Plan it again" : "Plan the story"}</Btn>
    {st.stBusy && <><p className="body">{cap(st.stStatus)}</p><Progress /></>}
    {p && !st.stBusy && <Card title="The story plan (edit anything)">
      <Field label="Title" value={p.title} onChange={(v) => edit("title", v)} />
      <Field label="Women" rows={3} value={p.women} onChange={(v) => edit("women", v)} />
      <Field label="Men" rows={3} value={p.men} onChange={(v) => edit("men", v)} />
      <Field label="Plot, part by part" rows={8} value={p.plot} onChange={(v) => edit("plot", v)} />
      <Field label="Style and tone" rows={2} value={p.notes} onChange={(v) => edit("notes", v)} />
      <div className="row nowrap">
        <span className="label grow">Length</span>
        <Chips>{(["short", "medium", "long"] as const).map((l) => <Chip key={l} on={p.length === l} onClick={() => edit("length", l)}>{cap(l)}</Chip>)}</Chips>
      </div>
      <Btn big full icon={PenLine} disabled={!ready || st.actionBusy} onClick={() => A.useStoryPlan(true)}>Write the story</Btn>
      <Btn kind="outlined" full icon={BookOpen} onClick={() => A.useStoryPlan(false)}>Open it in the Story tab</Btn>
    </Card>}
  </>;
}

function SimplePrompt() {
  const st = useApp();
  const video = st.aiTarget === "video";
  const dest = video ? "Video" : "Create";
  const r = st.aiResult;
  const ready = isReady(st.state);
  return (
    <>
      <div className="segmented">
        <button className={!video ? "on" : ""} onClick={() => A.updateAi({ aiTarget: "image" })}><ImageIcon size={18} />Image</button>
        <button className={video ? "on" : ""} onClick={() => A.updateAi({ aiTarget: "video" })}><Film size={18} />Video</button>
      </div>
      <Field label="Your idea" rows={4} value={st.aiIdea} onChange={(v) => A.updateAi({ aiIdea: v })}
        placeholder={video ? "a woman in a red dress dancing slowly in a dim club, camera circling her" : "a tanned brunette on a yacht at sunset, topless, wet hair, candid photo"} />
      <Switch on={st.aiAutoSend} onChange={(v) => A.updateAi({ aiAutoSend: v })} label={`Send to the ${dest} tab by itself`} hint="Fills in the prompt, model and LoRAs when the AI is done." />
      <Btn big full icon={Lightbulb} disabled={!ready || !st.aiIdea.trim() || st.aiBusy} onClick={() => A.writePrompt()}>{st.aiBusy ? "Writing…" : "Write the prompt"}</Btn>
      {st.aiBusy && <><p className="body">{cap(st.aiStatus)}</p><Progress /></>}
      {r && (
        <Card title={`The AI's prompt (${r.target === "video" ? "video" : "image"})`}>
          {r.notes && <p className="small muted">{r.notes}</p>}
          <p className="body" style={{ userSelect: "text" }}>{r.prompt}</p>
          {r.negativePrompt?.trim() && <p className="small muted">Avoid: {r.negativePrompt}</p>}
          <p className="label">Model: {r.model}{r.seconds != null ? ` · ${Math.floor(r.seconds)} s` : ""} · {r.shape}</p>
          {r.loras.length ? <div className="chips wrap">{r.loras.map(([n, w]) => <span key={n} className="chip">{n}  {w.toFixed(2)}</span>)}</div>
            : <p className="small">No LoRA needed.</p>}
          <Btn full icon={Check} onClick={() => A.applyPrompt(r, true)}>Use it in {r.target === "video" ? "Video" : "Create"}</Btn>
          <div className="row even">
            <Btn kind="outlined" icon={Copy} onClick={() => { navigator.clipboard?.writeText(r.prompt); say("Copied"); }}>Copy</Btn>
            <Btn kind="outlined" icon={RefreshCw} disabled={st.aiBusy || !ready} onClick={() => A.writePrompt()}>Try again</Btn>
          </div>
        </Card>
      )}
      <div><Btn kind="text" icon={Eraser} onClick={() => A.updateAi({ aiIdea: "" })}>Clear the idea</Btn></div>
    </>
  );
}

/** The prompt model in one line; it is picked, started and stopped in Settings → Models. */
function ModelLine() {
  const m = useApp((x) => currentPromptModel(x));
  if (!m) return null;
  return (
    <div className="row nowrap">
      <span className="small grow ellipsis muted">Prompt model: {m.name} · {llmStateText(m)}{m.state === "off" ? " (loads by itself)" : ""}</span>
      <IconBtn icon={Settings} label="Prompt model (Settings)" onClick={() => A.setPage("settings")} />
    </div>
  );
}

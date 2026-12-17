import { Check, Copy, Eraser, Film, Image as ImageIcon, Lightbulb, RefreshCw } from "lucide-react";
import { useApp, A, currentPromptModel, say } from "../store";
import { isReady } from "../api";
import { Btn, Card, Field, GpuNeeded, LlmModelCard, Progress, Switch } from "./common";
import { cap } from "./CreateScreen";

/** Prompt AI: describe an idea, get a finished prompt with the right model and LoRAs, sent to Create or Video. */
export function PromptAiScreen() {
  const st = useApp();
  const video = st.aiTarget === "video";
  const dest = video ? "Video" : "Create";
  const r = st.aiResult;
  const ready = isReady(st.state);
  return (
    <div className="page">
      <GpuNeeded what="Prompt AI" />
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
      <LlmModelCard title="Prompt model" models={(st.state?.llms ?? []).filter((m) => m.role === "prompt")} current={currentPromptModel(st)}
        note="Small enough to run beside images and videos. It loads by itself the first time you write a prompt (a few minutes); Stop frees its GPU memory."
        onPick={(n) => A.updateAi({ aiModel: n })} />
      <div><Btn kind="text" icon={Eraser} onClick={() => A.updateAi({ aiIdea: "" })}>Clear the idea</Btn></div>
    </div>
  );
}

// The Cast (saved characters), prompt templates and story presets: kept on the server, shared with the phone.
import { useEffect, useMemo, useState } from "react";
import { BookmarkPlus, FileText, Pencil, Plus, Trash2, UserPlus, Users } from "lucide-react";
import { useApp, A } from "../store";
import { CastMember, Template, characterText, fillTemplate, templateSlots } from "../api";
import { Btn, Card, Chip, Chips, Dialog, Field, IconBtn } from "./common";

const EMPTY: Partial<CastMember> = { name: "", gender: "woman", age: 30, looks: "", personality: "", style: "" };

/** Files → Cast: the characters you reuse in stories, pictures and videos. */
export function CastScreen() {
  const cast = useApp((x) => x.cast);
  const [edit, setEdit] = useState<Partial<CastMember> | null>(null);
  const [del, setDel] = useState<CastMember | null>(null);
  useEffect(() => { A.loadExtras(); }, []);
  return (
    <div className="page">
      <Card title="Cast" icon={Users}>
        <p className="small muted">Save a character once and use it everywhere: "From Cast" on the Story tab, and the
          {" {character}"} blank of a prompt template. Everyone is 21 or older.</p>
        {cast == null ? <p className="small muted">Loading…</p> : cast.length === 0 && <p className="small muted">No characters yet.</p>}
        {(cast ?? []).map((c) => (
          <div key={c.id} className="row nowrap">
            <div className="grow col" style={{ cursor: "pointer", padding: "6px 0" }} onClick={() => setEdit(c)}>
              <span className="title-s ellipsis">{c.name}, {c.age}</span>
              <span className="small muted ellipsis">{c.gender}{c.looks ? " · " + c.looks : ""}</span>
            </div>
            <IconBtn icon={Pencil} label="Edit" onClick={() => setEdit(c)} />
            <IconBtn icon={Trash2} label="Delete" onClick={() => setDel(c)} />
          </div>
        ))}
        <Btn kind="outlined" icon={UserPlus} full onClick={() => setEdit({ ...EMPTY })}>New character</Btn>
      </Card>
      {edit && <CharacterDialog c={edit} onClose={() => setEdit(null)} />}
      {del && (
        <Dialog title={`Delete ${del.name}?`} onClose={() => setDel(null)} actions={<>
          <Btn kind="text" onClick={() => setDel(null)}>Cancel</Btn>
          <Btn kind="text" onClick={() => { A.deleteCastMember(del.id); setDel(null); }}>Delete</Btn>
        </>}><p className="body">Stories that already use this character keep it.</p></Dialog>
      )}
    </div>
  );
}

function CharacterDialog({ c, onClose }: { c: Partial<CastMember>; onClose: () => void }) {
  const [v, setV] = useState<Partial<CastMember>>(c);
  const up = (p: Partial<CastMember>) => setV({ ...v, ...p });
  const age = Number(v.age);
  const ok = !!v.name?.trim() && age >= 21 && age <= 99;
  return (
    <Dialog title={c.id ? "Edit character" : "New character"} onClose={onClose} actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn kind="text" disabled={!ok} onClick={() => A.saveCastMember({ ...v, age }, onClose)}>Save</Btn>
    </>}>
      <Field label="Name" value={v.name ?? ""} onChange={(x) => up({ name: x })} placeholder="Elena" />
      <Chips>{(["woman", "man"] as const).map((g) => <Chip key={g} on={v.gender === g} onClick={() => up({ gender: g })}>{g === "woman" ? "Woman" : "Man"}</Chip>)}</Chips>
      <Field label="Age (21 or older)" type="number" value={String(v.age ?? "")} onChange={(x) => up({ age: Number(x) || ("" as any) })} error={!!v.age && age < 21} />
      <Field label="Looks" rows={2} value={v.looks ?? ""} onChange={(x) => up({ looks: x })} placeholder="tall brunette, green eyes, freckles" />
      <Field label="Personality and voice" rows={2} value={v.personality ?? ""} onChange={(x) => up({ personality: x })} placeholder="confident, teasing, a hotel manager" />
      <Field label="Clothing style" value={v.style ?? ""} onChange={(x) => up({ style: x })} placeholder="tailored dresses, red lipstick" />
    </Dialog>
  );
}

/** "From Cast" next to a story's Woman / Man field: picks a character and adds its description. */
export function CastPicker({ gender, value, onChange }: { gender: "woman" | "man"; value: string; onChange: (v: string) => void }) {
  const cast = useApp((x) => x.cast);
  const [open, setOpen] = useState(false);
  const mine = (cast ?? []).filter((c) => c.gender === gender);
  return <>
    <Btn kind="text" icon={Users} onClick={() => { A.loadExtras(); setOpen(true); }}>From Cast</Btn>
    {open && (
      <Dialog title={gender === "woman" ? "Pick a woman" : "Pick a man"} onClose={() => setOpen(false)} actions={<>
        <Btn kind="text" onClick={() => { setOpen(false); A.setTab("CAST"); }}>Edit the Cast</Btn>
        <Btn kind="text" onClick={() => setOpen(false)}>Close</Btn>
      </>}>
        {mine.length === 0 && <p className="small muted">No {gender === "woman" ? "women" : "men"} in the Cast yet: add them in Files → Cast.</p>}
        {mine.map((c) => (
          <button key={c.id} type="button" className="list-pick" onClick={() => {
            const t = characterText(c);
            onChange(value.trim() ? value.trim() + "\n" + t : t);
            setOpen(false);
          }}><span className="title-s">{c.name}, {c.age}</span><span className="small muted ellipsis">{c.looks}</span></button>
        ))}
      </Dialog>
    )}
  </>;
}

/** Saved story instructions as chips under Extra instructions; tap adds the text. */
export function PresetRow({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const presets = useApp((x) => x.presets);
  const [saving, setSaving] = useState(false);
  const [manage, setManage] = useState(false);
  const [name, setName] = useState("");
  useEffect(() => { A.loadExtras(); }, []);
  return <>
    <div className="row" style={{ flexWrap: "wrap", gap: 6 }}>
      {(presets ?? []).map((p) => (
        <Chip key={p.id} on={value.includes(p.text)} onClick={() => onChange(value.includes(p.text)
          ? value.replace(p.text, "").replace(/\n{2,}/g, "\n").trim() : (value.trim() ? value.trim() + "\n" : "") + p.text)}>{p.name}</Chip>
      ))}
      <Btn kind="text" icon={BookmarkPlus} disabled={!value.trim()} onClick={() => { setName(""); setSaving(true); }}>Save as preset</Btn>
      {(presets ?? []).length > 0 && <Btn kind="text" icon={Pencil} onClick={() => setManage(true)}>Presets</Btn>}
    </div>
    {saving && (
      <Dialog title="Save as preset" onClose={() => setSaving(false)} actions={<>
        <Btn kind="text" onClick={() => setSaving(false)}>Cancel</Btn>
        <Btn kind="text" disabled={!name.trim()} onClick={() => A.savePreset({ name, text: value.trim() }, () => setSaving(false))}>Save</Btn>
      </>}>
        <p className="small muted">{value.trim()}</p>
        <Field label="Name" value={name} onChange={setName} placeholder="Her point of view" autoFocus />
      </Dialog>
    )}
    {manage && (
      <Dialog title="Story presets" onClose={() => setManage(false)} actions={<Btn kind="text" onClick={() => setManage(false)}>Close</Btn>}>
        {(presets ?? []).map((p) => (
          <div key={p.id} className="row nowrap">
            <div className="grow col"><span className="title-s">{p.name}</span><span className="small muted">{p.text}</span></div>
            <IconBtn icon={Trash2} label="Delete" onClick={() => A.deletePreset(p.id)} />
          </div>
        ))}
      </Dialog>
    )}
  </>;
}

/** "Templates" on Create, Video and Multi: pick one, fill its blanks, use the prompt. */
export function TemplatesButton({ kind, onUse, current }: {
  kind: "image" | "video"; onUse: (prompt: string, t: Template) => void; current?: Partial<Template>;
}) {
  const [open, setOpen] = useState(false);
  return <>
    <Btn kind="text" icon={FileText} onClick={() => { A.loadExtras(); setOpen(true); }}>Templates</Btn>
    {open && <TemplatesDialog kind={kind} current={current} onClose={() => setOpen(false)} onUse={(p, t) => { setOpen(false); onUse(p, t); }} />}
  </>;
}

function TemplatesDialog({ kind, onUse, onClose, current }: {
  kind: "image" | "video"; onUse: (prompt: string, t: Template) => void; onClose: () => void; current?: Partial<Template>;
}) {
  const all = useApp((x) => x.templates);
  const mode = useApp((x) => x.mode);
  const cast = useApp((x) => x.cast) ?? [];
  const [pick, setPick] = useState<Template | null>(null);
  const [vals, setVals] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);
  const list = (all ?? []).filter((t) => t.kind === kind && (t.mode === "any" || t.mode === mode));
  const slots = pick ? templateSlots(pick.prompt) : [];
  const filled = pick ? fillTemplate(pick.prompt, vals) : "";
  if (saving && current) return <SaveTemplateDialog t={{ ...current, kind, mode }} onClose={onClose} />;
  if (!pick) return (
    <Dialog title="Prompt templates" onClose={onClose} actions={<>
      {current?.prompt?.trim() && <Btn kind="text" icon={Plus} onClick={() => setSaving(true)}>Save this prompt</Btn>}
      <Btn kind="text" onClick={onClose}>Close</Btn>
    </>}>
      {all == null && <p className="small muted">Loading…</p>}
      {all != null && list.length === 0 && <p className="small muted">No {kind} templates for this mode yet. Save one from a picture (viewer → Template) or with "Save this prompt".</p>}
      {list.map((t) => (
        <div key={t.id} className="row nowrap">
          <button type="button" className="list-pick grow" onClick={() => { setPick(t); setVals({}); }}>
            <span className="title-s">{t.name}</span><span className="small muted ellipsis">{t.prompt}</span></button>
          <IconBtn icon={Trash2} label="Delete" onClick={() => A.deleteTemplate(t.id)} />
        </div>
      ))}
    </Dialog>
  );
  return (
    <Dialog title={pick.name} onClose={onClose} wide actions={<>
      <Btn kind="text" onClick={() => setPick(null)}>Back</Btn>
      <Btn kind="text" disabled={!filled} onClick={() => onUse(filled, pick)}>Use</Btn>
    </>}>
      {slots.map((k) => {
        const opts = k === "character" ? cast.map((c) => characterText(c)) : pick.slots[k] ?? [];
        const label = k === "character" ? "Character (from the Cast)" : k;
        return (
          <div key={k} className="col" style={{ gap: 4 }}>
            <span className="label">{label}</span>
            {opts.length > 0 && <Chips wrap>{opts.map((o, i) => (
              <Chip key={i} on={vals[k] === o} onClick={() => setVals((cur) => ({ ...cur, [k]: cur[k] === o ? "" : o }))}>
                {k === "character" ? cast[i].name : o}</Chip>))}</Chips>}
            <Field value={vals[k] ?? ""} onChange={(v) => setVals((cur) => ({ ...cur, [k]: v }))} placeholder={k === "character" && !cast.length ? "Describe someone, or add people in Files → Cast" : "or type your own"} />
          </div>
        );
      })}
      <p className="small muted">{filled || "Fill in the blanks."}</p>
    </Dialog>
  );
}

/** Saves a prompt (and its model, LoRAs, negative) as a template: from the viewer or the Templates dialog. */
export function SaveTemplateDialog({ t, onClose }: { t: Partial<Template>; onClose: () => void }) {
  const [name, setName] = useState("");
  const [prompt, setPrompt] = useState(t.prompt ?? "");
  const blanks = useMemo(() => templateSlots(prompt), [prompt]);
  return (
    <Dialog title="Save as template" onClose={onClose} wide actions={<>
      <Btn kind="text" onClick={onClose}>Cancel</Btn>
      <Btn kind="text" disabled={!name.trim() || !prompt.trim()} onClick={() => A.saveTemplate({ ...t, name, prompt, slots: {} }, onClose)}>Save</Btn>
    </>}>
      <Field label="Name" value={name} onChange={setName} placeholder="Rooftop portrait" autoFocus />
      <Field label="Prompt" rows={5} value={prompt} onChange={setPrompt} />
      <p className="small muted">Tip: turn a part into a blank by writing it in braces, e.g. {"{place}"} or {"{character}"} (from the Cast).
        {blanks.length ? " Blanks: " + blanks.join(", ") : ""}</p>
    </Dialog>
  );
}

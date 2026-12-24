import { useEffect, useState } from "react";
import { ArrowLeft, Lock, Plus, Save, ScrollText, X, FileText } from "lucide-react";
import { useApp, A } from "../store";
import { RuleList } from "../api";
import { Btn, Card, Field, HelpButton, IconBtn } from "./common";

/** Rules & keywords: add words to each rule (built-in words are locked) and write extra instructions for
 *  Prompt AI's modes and the story writer. Nothing is saved until Save is clicked. */
export function RulesScreen() {
  const r = useApp((x) => x.rules);
  const busy = useApp((x) => x.actionBusy);
  const [words, setWords] = useState<Record<string, string[]>>({});
  const [texts, setTexts] = useState<Record<string, string>>({});
  useEffect(() => {
    if (!r) return;
    setWords(Object.fromEntries(r.lists.map((l) => [l.id, l.words])));
    setTexts(Object.fromEntries(r.texts.map((t) => [t.id, t.text])));
  }, [r]);
  const changed = !!r && (r.lists.some((l) => JSON.stringify(words[l.id] ?? []) !== JSON.stringify(l.words)) || r.texts.some((t) => (texts[t.id] ?? "") !== t.text));
  const saveBtn = (label: string, full?: boolean) => <Btn kind={full ? "filled" : "text"} full={full} icon={Save} disabled={!changed || busy} onClick={() => A.saveRules(words, texts)}>{label}</Btn>;
  return (
    <>
      <div className="subpage-bar"><IconBtn icon={ArrowLeft} label="Back" onClick={() => A.setPage(null)} /><h1>Rules & keywords</h1><HelpButton topic="RULES" />{saveBtn("Save")}</div>
      <div className="content"><div className="page">
        <p className="small muted">Add your own words to any rule, or remove the ones you added. The built-in words (with a lock) keep minors, non-consent, relatives and sex mixed with gore out of everything. They can't be changed here: they are in backend/builtin_rules.py on the server. A word ending in * matches any ending: stab* = stab, stabs, stabbing.</p>
        {!r && <p className="body">Loading…</p>}
        {r?.lists.map((l) => <WordRule key={l.id} l={l} words={words[l.id] ?? []} onChange={(w) => setWords({ ...words, [l.id]: w })} />)}
        {r && <>
          <h3 className="title-m" style={{ marginTop: 8 }}>Extra instructions</h3>
          <p className="small muted">Added to what the AI is told: style, lighting, wording, tone. The rules above still apply.</p>
          {r.texts.map((t) => (
            <Card key={t.id} title={t.title} icon={FileText}>
              <Field rows={3} value={texts[t.id] ?? ""} onChange={(v) => setTexts({ ...texts, [t.id]: v })} placeholder={placeholderFor(t.id)} />
            </Card>
          ))}
          {saveBtn(changed ? "Save the changes" : "No changes to save", true)}
        </>}
        <div style={{ height: 24 }} />
      </div></div>
    </>
  );
}

const placeholderFor = (id: string) => id === "story" ? "e.g. British spelling, more dialogue, always a happy ending"
  : id === "gore" ? "e.g. prefer fog and candlelight, 1970s film look" : "e.g. prefer warm natural light and real skin texture";

function WordRule({ l, words, onChange }: { l: RuleList; words: string[]; onChange: (w: string[]) => void }) {
  const [input, setInput] = useState("");
  const [showBuiltin, setShowBuiltin] = useState(false);
  const add = () => {
    const nw = input.split(",").map((w) => w.trim().toLowerCase()).filter((w) => w && !words.includes(w));
    if (nw.length) onChange([...words, ...new Set(nw)]);
    setInput("");
  };
  return (
    <Card title={l.title} icon={ScrollText}>
      <p className="small muted">{l.about}</p>
      <span className="label">{words.length ? `Your words (${words.length})` : "Your words: none yet"}</span>
      {words.length > 0 && <div className="chips wrap">{words.map((w) => (
        <button key={w} className="chip on" style={{ display: "inline-flex", alignItems: "center", gap: 4 }} onClick={() => onChange(words.filter((x) => x !== w))} title={`Remove ${w}`}>{w}<X size={14} /></button>
      ))}</div>}
      <div className="row nowrap">
        <div className="grow"><Field value={input} onChange={setInput} placeholder="Add a word or phrase" onEnter={add} /></div>
        <IconBtn icon={Plus} label="Add" disabled={!input.trim()} onClick={add} />
      </div>
      <div><Btn kind="text" icon={Lock} onClick={() => setShowBuiltin(!showBuiltin)}>{showBuiltin ? "Hide the built-in words" : `Show the ${l.builtin.length} built-in words`}</Btn></div>
      {showBuiltin && <div className="chips wrap">{l.builtin.map((w) => <span key={w} className="tag">{w}</span>)}</div>}
    </Card>
  );
}

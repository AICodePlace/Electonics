import { noStories, CivitaiStats, CxPick, resultToSet } from "./api";
// The app's state and actions: the web version of the Android app's AppViewModel.
import { create } from "zustand";
import {
  ApiClient, ApiError, AppEvent, Batch, Catalog, CatalogEntry, ChatMsg, ColabSessions, ImageInfo, Job, LlmModel, MODES,
  PromptResult, Rules, SavedChatInfo, SearchItem, SearchVersion, ServerState, Story, StoryPatch, archOf, chatDone, closestPreset, closestVideoShape,
  framesFor, imageModelsIn, modelsForLora, isBusy, isReady, isVideoName, jobFinished, llmBusy, llmReady, lorasFor, modeLabel, presetSize,
  splitIdeas, storyAsText, storyParagraphs, storyRunning, videoModelsIn, videoShape, infoSeconds,
  CastMember, Template, Preset, Album, Plan, PlanItem, planRunning, StoryPlan, parseStoryPlan,
} from "./api";
import { Character, STARTER, newId, systemPrompt } from "./characters";

/** A LoRA gathered for the Agent, with the keywords picked for it (none: the agent picks). */
export interface AgentLora { name: string; weight: number; words: string[] }
/** "name 0.8 [keywords: a, b]", as the Agent's + picker writes it. */
export const loraText = (l: AgentLora) => `${l.name} ${l.weight}${l.words.length ? ` [keywords: ${l.words.join(", ")}]` : ""}`;

export type Tab = "SESSION" | "CREATE" | "VIDEO" | "PROMPT_AI" | "MULTI" | "STORY" | "CHAT" | "WORKFLOW" | "AGENT" | "GALLERY" | "LIBRARY" | "CAST" | "LORAS" | "EVENTS" | "MANAGE";
export type Page = null | "settings" | "search" | "rules" | "catalog" | "models";

export interface Draft {
  prompt: string; negative: string | null; model: string | null; loras: Record<string, number>; size: string;
  steps: number | null; cfg: number | null; scheduler: string | null; seed: number; count: number;
}
export interface VideoDraft {
  prompt: string; negative: string | null; model: string | null; loras: Record<string, number>; shape: string; seconds: number;
  steps: number | null; cfg: number | null; seed: number; startImage: string | null;
}
const EMPTY_DRAFT: Draft = { prompt: "", negative: null, model: null, loras: {}, size: "PORTRAIT", steps: null, cfg: null, scheduler: null, seed: -1, count: 1 };
const EMPTY_VDRAFT: VideoDraft = { prompt: "", negative: null, model: null, loras: {}, shape: "PORTRAIT", seconds: 3, steps: null, cfg: null, seed: -1, startImage: null };

// -- preferences in the browser (the key only when "remember" is on; else for this tab only)
const P = "imagegen.";
function load<T>(k: string, d: T): T {
  try { const v = localStorage.getItem(P + k); return v == null ? d : (JSON.parse(v) as T); } catch { return d; }
}
function save(k: string, v: unknown) { try { localStorage.setItem(P + k, JSON.stringify(v)); } catch { /* full or blocked */ } }
function loadKey(): string { return sessionStorage.getItem(P + "key") ?? load<string>("key", ""); }

export const splitWords = (t: string) => t.split(",").map((w) => w.trim()).filter((w) => w);

export function errorText(e: unknown): string {
  if (e instanceof ApiError) return e.message || `Server error ${e.code}`;
  return (e as Error)?.message ?? String(e);
}

function makeClient(url: string, key: string) { return key.trim() ? new ApiClient(url, key.trim()) : null; }

let queryTimer: ReturnType<typeof setTimeout> | undefined;
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

interface S {
  client: ApiClient | null; page: Page; tab: Tab; state: ServerState | null; connError: string | null; actionBusy: boolean;
  gpu: string; mode: string; messages: { id: number; text: string }[];
  draft: Draft; job: Job | null; results: string[];
  gallery: ImageInfo[]; galleryTotal: number; galleryLoading: boolean; galleryKind: string; gallerySort: string; galleryQuery: string; galleryAlbum: string; albums: Album[]; infoCache: Record<string, ImageInfo>;
  viewer: { names: string[]; index: number } | null;
  events: AppEvent[]; unseenProblems: number; lastEventId: number; eventsFilter: "all" | "gpu" | "problems";
  /** Manage → "Use with the Agent": a picture model and up to 4 LoRAs, gathered to go into the Agent's message. */
  agentPick: { model: string; loras: AgentLora[] } | null;
  /** Manage → the robot on a LoRA: the dialog to choose its model and keywords is open. */
  agentChoosing: { lora: string; weight: number; words: string[]; picked: string[]; models: string[]; model: string } | null;
  /** Text the Agent screen puts into its message box when it opens. */
  agentInsert: string | null;
  /** Manage tab: which view is open. */
  manageView: "models" | "loras" | "chat" | "find";
  colabSessions: ColabSessions | null; sessionsLoading: boolean; sessionsError: string | null;
  catalog: Catalog | null; tokens: Record<string, boolean>; civitaiPreview: CatalogEntry | null; civitaiStats: Record<string, CivitaiStats>;
  multiText: string; multiCount: number; multiLabel: boolean; batches: Batch[];
  /** Multi makes videos instead of pictures; multiSeconds: 0 = Prompt AI picks the length. */
  multiVideo: boolean; multiSeconds: number;
  rules: Rules | null;
  storyWomen: string; storyMen: string; storyPlot: string; storyNotes: string; storyLength: string; stories: Story[]; openStory: Story | null; libraryStory: Story | null;
  /** The Cast, prompt templates and story presets (kept on the server); null until loaded. */
  cast: CastMember[] | null; templates: Template[] | null; presets: Preset[] | null;
  searchSource: string; searchKind: string; searchQuery: string; searchResults: SearchItem[]; searchNext: string | null; searching: boolean;
  searchError: string | null; addedFromSearch: Set<string>;
  characters: Character[]; characterId: string; chatMessages: ChatMsg[]; chatModel: string | null; replying: boolean; replyText: string; replyStatus: string;
  /** Chat tab: "roleplay" (a character, with its persona, scenario, names and first message) or "plain" (only the messages). */
  chatMode: ChatMode;
  /** Saved chats on the server (newest first), and the saved chat the open conversation belongs to (it saves itself). */
  savedChats: SavedChatInfo[]; chatSavedId: string | null;
  aiIdea: string; aiTarget: string; aiModel: string | null; aiAutoSend: boolean; aiBusy: boolean; aiStatus: string; aiResult: PromptResult | null;
  stText: string; stParts: number; stBusy: boolean; stStatus: string; stPlan: StoryPlan | null; createKind: string;
  aiTab: string; cxIdea: string; cxMulti: boolean; cxCount: number; cxPer: number; cxAuto: boolean; cxPick: CxPick | null; plan: Plan | null; planItems: PlanItem[]; planBatch: string | null;
  videoDraft: VideoDraft; videoJob: Job | null; videoResult: string | null;
  resumed: boolean;
}

export type ChatMode = "roleplay" | "plain";
const chatMode0: ChatMode = load<string>("chat_mode", "roleplay") === "plain" ? "plain" : "roleplay";
const characters0 = load<Character[]>("characters", []);
const chars = characters0.length ? characters0 : [STARTER];
const charId0 = load<string | null>("character", null) ?? chars[0].id;

export const useApp = create<S>(() => ({
  client: makeClient(load("url", ""), loadKey()),
  page: loadKey() ? null : "settings",
  tab: "SESSION", state: null, connError: null, actionBusy: false,
  gpu: load("gpu", "L4"), mode: (MODES as readonly string[]).includes(load("mode", "sex")) ? load("mode", "sex") : "sex", messages: [],
  draft: { ...EMPTY_DRAFT, ...load<Partial<Draft>>("draft", {}) }, job: null, results: [],
  gallery: [], galleryTotal: 0, galleryLoading: false, galleryKind: load("gallery_kind", "all"), gallerySort: load("gallery_sort", "new"), galleryQuery: "", galleryAlbum: load("gallery_album", ""), albums: [], infoCache: {}, viewer: null,
  events: [], unseenProblems: 0, lastEventId: -1, eventsFilter: "all", agentPick: null, agentChoosing: null, agentInsert: null, manageView: ((typeof localStorage !== "undefined" && localStorage.getItem("manage_view")) || "models") as "models" | "loras" | "chat" | "find",
  colabSessions: null, sessionsLoading: false, sessionsError: null,
  catalog: null, tokens: {}, civitaiPreview: null, civitaiStats: {},
  multiText: load("multi_text", ""), multiCount: load("multi_count", 1), multiLabel: load("multi_label", true), batches: [],
  multiVideo: load("multi_video", false), multiSeconds: load("multi_seconds", 0),
  rules: null,
  storyWomen: load("story_women", ""), storyMen: load("story_men", ""), storyPlot: load("story_plot", ""), storyNotes: load("story_notes", ""),
  storyLength: load("story_length", "medium"), stories: [], openStory: null, libraryStory: null,
  cast: null, templates: null, presets: null,
  searchSource: load("search_source", "civitai_red"), searchKind: "loras", searchQuery: "", searchResults: [], searchNext: null, searching: false,
  searchError: null, addedFromSearch: new Set(),
  characters: chars, characterId: charId0, chatMessages: load<ChatMsg[]>(chatMode0 === "plain" ? "chat_plain" : "chat_" + charId0, []), chatModel: load("chat_model", null),
  chatMode: chatMode0,
  savedChats: [], chatSavedId: load<string | null>("chat_sid_" + (chatMode0 === "plain" ? "plain" : charId0), null),
  replying: false, replyText: "", replyStatus: "",
  aiIdea: load("ai_idea", ""), aiTarget: load("ai_target", "image"), aiModel: load("ai_model", null), aiAutoSend: load("ai_auto", true),
  aiBusy: false, aiStatus: "", aiResult: null,
  stText: load("st_text", ""), stParts: load("st_parts", 0), stBusy: false, stStatus: "", stPlan: load<StoryPlan | null>("st_plan", null),
  createKind: load("create_kind", "CREATE"),
  aiTab: load("ai_tab", "simple"), cxIdea: load("cx_idea", ""), cxMulti: load("cx_multi", true), cxCount: load("cx_count", 10), cxPer: load("cx_per", 1),
  cxAuto: load("cx_auto", true), cxPick: load<CxPick | null>("cx_pick", null),
  plan: null, planItems: load("cx_items", []), planBatch: null,
  videoDraft: { ...EMPTY_VDRAFT, ...load<Partial<VideoDraft>>("vdraft", {}) }, videoJob: null, videoResult: null,
  resumed: false,
}));

const get = useApp.getState;
const set = useApp.setState;

let msgId = 0;
export function say(text: string) {
  const id = ++msgId;
  set((s) => ({ messages: [...s.messages, { id, text }] }));
  setTimeout(() => set((s) => ({ messages: s.messages.filter((m) => m.id !== id) })), 4500);
}

export async function call<T>(f: (c: ApiClient) => Promise<T>): Promise<T> {
  const c = get().client;
  if (!c) throw new Error("Not connected");
  return f(c);
}

/** Following a job: network failures and 5xx are tried again quietly for up to 5 minutes; a 4xx is final. */
async function patient<T>(waiting: (m: string) => void, f: (c: ApiClient) => Promise<T>): Promise<T> {
  let since = 0;
  for (;;) {
    try { return await call(f); } catch (e) {
      if (e instanceof ApiError && e.code >= 400 && e.code < 500) throw e;
      if (!since) since = Date.now();
      if (Date.now() - since > 300_000) throw e;
    }
    waiting("reconnecting to the server…");
    await sleep(3000);
  }
}

function action(f: () => Promise<void>) {
  if (get().actionBusy) return;
  set({ actionBusy: true });
  f().catch((e) => say(errorText(e))).finally(() => set({ actionBusy: false }));
}

export const llmsFor = (role: string) => (get().state?.llms ?? []).filter((m) => m.role === role);
export function currentChatModel(s: S = get()): LlmModel | null {
  const l = (s.state?.llms ?? []).filter((m) => m.role === "chat");
  return l.find((m) => m.name === s.chatModel) ?? l[0] ?? null;
}
export function currentPromptModel(s: S = get()): LlmModel | null {
  const l = (s.state?.llms ?? []).filter((m) => m.role === "prompt");
  return l.find((m) => m.name === s.aiModel) ?? l[0] ?? null;
}
export const currentCharacter = (s: S = get()) => s.characters.find((c) => c.id === s.characterId) ?? s.characters[0] ?? null;

// ------------------------------------------------------------ settings and polling
export const A = {
  /** The Files tab: back to Gallery or Stories, whichever was open last. */
  openFiles() {
    const v = load<string>("files_view", "GALLERY");
    A.setTab(v === "CAST" ? "CAST" : v === "LORAS" ? "LORAS" : !noStories(get().mode) && v === "LIBRARY" ? "LIBRARY" : "GALLERY");
  },
  setTab(t: Tab) { set({ tab: t }); if (t === "GALLERY" || t === "LIBRARY" || t === "CAST" || t === "LORAS") save("files_view", t); if (t === "CAST") A.loadExtras(); if (t === "LORAS") A.refreshCatalog(); if (t === "EVENTS") set({ unseenProblems: 0 }); if (t === "MANAGE") A.refreshCatalog(); if (t === "GALLERY") { if (!get().gallery.length) A.refreshGallery(); else A.loadAlbums(); } if (t === "LIBRARY") A.refreshStories(); },
  setPage(p: Page) { set({ page: p }); },
  selectMode(m: string) {
    if (!(MODES as readonly string[]).includes(m) || m === get().mode) return;
    save("mode", m);
    const tab = get().tab;
    set({ mode: m, tab: m !== "god" && tab === "MULTI" ? "CREATE" : noStories(m) && tab === "STORY" ? "SESSION" : noStories(m) && tab === "LIBRARY" ? "GALLERY" : tab });
  },

  connect(url: string, key: string, remember: boolean) {
    const c = makeClient(url, key);
    if (!c) return say("Enter the key.");
    action(async () => {
      const s = await c.state();
      save("url", c.base);
      if (remember) { save("key", key.trim()); sessionStorage.removeItem(P + "key"); } else { localStorage.removeItem(P + "key"); sessionStorage.setItem(P + "key", key.trim()); }
      set({ client: c, state: s, connError: null, page: null, gallery: [], events: [], lastEventId: -1, unseenProblems: 0, colabSessions: null, resumed: false });
      say("Connected");
    });
  },
  /** Forget the key on this browser and go back to the setup screen. */
  forget() {
    localStorage.removeItem(P + "key"); sessionStorage.removeItem(P + "key");
    set({ client: null, state: null, page: "settings" });
  },
  savedUrl: () => load("url", ""),
  savedKey: () => loadKey(),

  async pollLoop(stop: { stopped: boolean }) {
    while (!stop.stopped) {
      const s = get();
      if (s.client && s.page !== "settings") { await A.refreshState(); await refreshEvents(); }
      const st = get();
      const fast = isBusy(st.state) || st.state?.stuck || (st.job && !jobFinished(st.job));
      await sleep(fast ? 3000 : 10000);
    }
  },
  async refreshState() {
    try {
      const s = await call((c) => c.state());
      set({ state: s, connError: null });
      if (isReady(s)) resumeJobs();
    } catch (e) { set({ connError: errorText(e) }); }
  },

  // -- session
  setGpu(g: string) { set({ gpu: g }); },
  startSession() { save("gpu", get().gpu); action(async () => { set({ state: await call((c) => c.startSession(get().gpu)) }); }); },
  stopSession() { action(async () => { set({ state: await call((c) => c.stopSession()) }); }); },
  refreshColabSessions() {
    if (get().sessionsLoading || !get().client) return;
    set({ sessionsLoading: true });
    call((c) => c.colabSessions()).then((l) => set({ colabSessions: l, sessionsError: null }))
      .catch((e) => set({ sessionsError: errorText(e) })).finally(() => set({ sessionsLoading: false }));
  },
  deleteColabSession(key: string, label: string) {
    set({ sessionsLoading: true });
    call((c) => c.deleteColabSession(key)).then(async (l) => { set({ colabSessions: l }); say("Deleted " + label); await A.refreshState(); })
      .catch((e) => say(errorText(e))).finally(() => set({ sessionsLoading: false }));
  },
  joinColabSession(key: string, label: string) { action(async () => { set({ state: await call((c) => c.joinColabSession(key)) }); say(`Joining ${label}…`); }); },
  cancelStuck() {
    action(async () => {
      const n = await call((c) => c.cancelStuck());
      say(n > 0 ? "Cancelled the stuck call. ImageGen tries again." : "Nothing is stuck right now.");
      await A.refreshState();
    });
  },
  loadModel(name: string) { action(async () => { await call((c) => c.loadModel(name)); say(`Loading ${name}…`); await A.refreshState(); }); },
  setGpuSettings(b: { high_mem?: boolean; fallback?: boolean }) { action(async () => { set({ state: await call((c) => c.setGpuSettings(b)) }); }); },
  setStartWith(w: "pictures" | "agent") { action(async () => { set({ state: await call((c) => c.setStartWith(w)) }); }); },
  unloadModel() { action(async () => { set({ state: await call((c) => c.unloadModel()) }); say("Unloading the picture model…"); }); },
  setAutoStop(m: number) { action(async () => { set({ state: await call((c) => c.setAutoStop(m)) }); }); },
  fetchLog: async () => { try { return await call((c) => c.log()); } catch (e) { return errorText(e); } },

  // -- catalog
  openCatalog() { set({ page: "catalog" }); A.refreshCatalog(); },
  refreshCatalog() {
    (async () => {
      try { set({ catalog: await call((c) => c.catalog()), tokens: await call((c) => c.tokens()) }); } catch (e) { say(errorText(e)); }
      try { set({ civitaiStats: await call((c) => c.catalogStats()) }); } catch { /* the numbers are extra */ }
    })();
  },
  setCivitaiPreview(p: CatalogEntry | null) { set({ civitaiPreview: p }); },
  lookupCivitai(url: string) { action(async () => { set({ civitaiPreview: null }); set({ civitaiPreview: await call((c) => c.civitai(url.trim(), { dryRun: true })) }); }); },
  addFromCivitai(url: string, name: string, weight: number, category: string, keywords: string | null, onOk: () => void) {
    action(async () => {
      const e = await call((c) => c.civitai(url.trim(), { name, weight, category, triggerWords: keywords == null ? null : splitWords(keywords) }));
      set({ civitaiPreview: null }); await afterCatalogChange(); say("Added " + e.name); onOk();
    });
  },
  addByLink(kind: string, name: string, source: string, arch: string, weight: number, triggers: string, family: string, category: string, onOk: () => void) {
    action(async () => {
      const e = await call((c) => c.addEntry(kind, name, source, arch, weight, splitWords(triggers), family, category));
      await afterCatalogChange(); say("Added " + e.name); onOk();
    });
  },
  removeEntry(e: CatalogEntry) {
    action(async () => {
      await call((c) => c.removeEntry(e.kind, e.name));
      if (e.kind === "loras") { const l = { ...get().draft.loras }; delete l[e.name]; A.updateDraft({ ...get().draft, loras: l }); }
      await afterCatalogChange(); say("Removed " + e.name);
    });
  },
  setDefaultModel(name: string) { action(async () => { set({ catalog: await call((c) => c.setDefaultModel(name)) }); await A.refreshState(); }); },
  setModelCategory(name: string, cat: string) { action(async () => { await call((c) => c.updateModel(name, cat)); await afterCatalogChange(); }); },
  setLoraKeywords(name: string, kw: string) { action(async () => { await call((c) => c.updateLora(name, { triggerWords: splitWords(kw) })); await afterCatalogChange(); say("Keywords saved for " + name); }); },
  setFamily(kind: string, name: string, family: string) { action(async () => { await call((c) => c.setFamily(kind, name, family)); await afterCatalogChange(); say(family === "auto" ? "Family: from Civitai" : "Family saved"); }); },
  /** A LoRA for the Agent: added to the model picked already when it fits; else the models it fits are offered. */
  /** The robot on a LoRA: opens the dialog with the models it works with (the one picked already first, if it
   *  fits) and its keywords to pick. */
  agentPickLora(lora: string, weight: number, words: string[]) {
    const s = get().state, p = get().agentPick;
    if (!s) return say("Not connected to the server.");
    const all = modelsForLora(s, lora, null), here = modelsForLora(s, lora, get().mode);
    const models = here.length ? here : all;
    if (!models.length) return say(`No picture model on the server fits ${lora}.`);
    const had = p?.loras.find((l) => l.name === lora);
    if (!had && p && p.loras.length >= 4 && models.includes(p.model)) return say("Up to 4 LoRAs");
    const model = p && models.includes(p.model) ? p.model : models[0];
    set({ agentChoosing: { lora, weight, words, picked: had?.words ?? [], models, model } });
  },
  /** The dialog's Add: the LoRA with its keywords, on that model; LoRAs gathered before that don't fit it go. */
  agentAddLora(model: string, l: AgentLora) {
    const s = get().state, p = get().agentPick;
    const fits = (n: string) => !!s && lorasFor(s, model, null).some((x) => x.name === n);
    const before = p && p.model === model ? p.loras : (p?.loras ?? []).filter((x) => fits(x.name));
    const dropped = (p?.loras.filter((x) => x.name !== l.name).length ?? 0) - before.filter((x) => x.name !== l.name).length;
    const loras = [...before.filter((x) => x.name !== l.name), l].slice(-4);
    set({ agentPick: { model, loras }, agentChoosing: null });
    say(`${l.name} on ${model}` + (dropped > 0 ? ` (${dropped} LoRA${dropped > 1 ? "s" : ""} that don't fit it left out)` : ""));
  },
  /** The robot on a model: the Agent starts with it; LoRAs gathered so far that fit it stay. */
  agentPickModel(model: string) {
    const s = get().state, p = get().agentPick;
    const fits = (n: string) => !!s && lorasFor(s, model, null).some((l) => l.name === n);
    const loras = (p?.loras ?? []).filter((l) => fits(l.name));
    const dropped = (p?.loras.length ?? 0) - loras.length;
    set({ agentPick: { model, loras }, agentChoosing: null });
    say(`Agent: ${model}` + (dropped > 0 ? ` (${dropped} LoRA${dropped > 1 ? "s" : ""} that don't fit it left out)` : ""));
  },
  agentPickClear() { set({ agentPick: null, agentChoosing: null }); },
  /** Opens the Agent with the gathered model and LoRAs in its message box, to add what to make and send. */
  agentPickSend() {
    const p = get().agentPick;
    if (!p) return;
    const text = `(model: ${p.model}${p.loras.length ? `; LoRAs: ${p.loras.map(loraText).join(", ")}` : ""}) `;
    set({ agentInsert: text, agentPick: null });
    localStorage.setItem("imagegen.ai_tab", "AGENT");  // the AI button opens the Agent from now on, as if picked there
    A.setTab("AGENT");
  },
  setLoraCategory(name: string, cat: string) { action(async () => { await call((c) => c.updateLora(name, { category: cat })); await afterCatalogChange(); }); },
  setLoraWeight(name: string, w: number) { action(async () => { await call((c) => c.updateLora(name, { weight: w })); await afterCatalogChange(); }); },
  setToken(which: string, value: string) { action(async () => { set({ tokens: await call((c) => c.setToken(which, value)) }); say(value.trim() ? "Token saved on the server" : "Token removed"); }); },

  // -- downloads to the VM
  startDownloads(items: [string, string][]) {
    action(async () => {
      if (!items.length) return say("Choose something to download first.");
      await call((c) => c.startDownloads(items)); say(`Downloading ${items.length} to the VM`); await A.refreshState();
    });
  },
  cancelDownloads() { action(async () => { await call((c) => c.cancelDownloads()); say("The queued downloads are cancelled; the one running finishes."); }); },

  // -- multi
  updateMultiText(t: string) { set({ multiText: t }); save("multi_text", t); },
  updateMultiCount(n: number) { set({ multiCount: n }); save("multi_count", n); },
  updateMultiLabel(on: boolean) { set({ multiLabel: on }); save("multi_label", on); },
  updateMultiVideo(on: boolean) { set({ multiVideo: on }); save("multi_video", on); },
  updateMultiSeconds(n: number) { set({ multiSeconds: n }); save("multi_seconds", n); },
  startBatch() {
    action(async () => {
      const s = get(), ideas = splitIdeas(s.multiText);
      if (!ideas.length) return say("Write one idea per paragraph first.");
      if (!isReady(s.state)) return say("Start the GPU session first.");
      const b = await call((c) => c.startBatch(ideas, s.mode, currentPromptModel()?.name ?? null, s.multiCount, s.multiLabel,
        s.multiVideo, s.multiSeconds || null));
      set({ batches: [b, ...get().batches.filter((x) => x.id !== b.id)] });
      say(`Started ${ideas.length} ideas: you can close the page, the ${s.multiVideo ? "videos" : "pictures"} go to the gallery.`);
    });
  },
  cancelBatch(id: string) { action(async () => { await call((c) => c.cancelBatch(id)); await A.refreshBatches(); }); },
  async refreshBatches() { try { set({ batches: await call((c) => c.batches()) }); } catch { /* shown elsewhere */ } },

  // -- rules
  openRules() { set({ page: "rules" }); action(async () => { set({ rules: await call((c) => c.rules()) }); }); },
  saveRules(lists: Record<string, string[]>, texts: Record<string, string>) {
    action(async () => { set({ rules: await call((c) => c.saveRules(lists, texts)) }); say("Rules saved: they apply right away"); });
  },

  // -- stories
  updateStory(k: "storyWomen" | "storyMen" | "storyPlot" | "storyNotes" | "storyLength", v: string) {
    set({ [k]: v } as Partial<S>);
    save({ storyWomen: "story_women", storyMen: "story_men", storyPlot: "story_plot", storyNotes: "story_notes", storyLength: "story_length" }[k], v);
  },
  startStory() {
    action(async () => {
      const s = get();
      if (!s.storyWomen.trim() && !s.storyMen.trim() && !s.storyPlot.trim()) return say("Describe the characters and the plot first.");
      if (!isReady(s.state)) return say("Start the GPU session first.");
      const st = await call((c) => c.startStory(s.storyWomen, s.storyMen, s.storyPlot, s.storyNotes, s.storyLength, currentChatModel()?.name ?? null));
      set({ stories: [st, ...get().stories.filter((x) => x.id !== st.id)], openStory: st });
      say(`Writing the story with ${st.model}: you can close the page and come back.`);
    });
  },
  continueStory(id: string, length: string, notes: string) {
    action(async () => {
      if (!isReady(get().state)) return say("Start the GPU session first.");
      const st = await call((c) => c.continueStory(id, length, notes, currentChatModel()?.name ?? null));
      putStory(st, true);
      say(`Continuing the story with ${st.model}: you can close the page and come back.`);
    });
  },
  cancelStory(id: string) { action(async () => { await call((c) => c.cancelStory(id)); await A.refreshStories(); }); },
  deleteStory(id: string) {
    action(async () => {
      await call((c) => c.deleteStory(id));
      if (get().openStory?.id === id) set({ openStory: null });
      if (get().libraryStory?.id === id) set({ libraryStory: null });
      await A.refreshStories();
    });
  },
  /** Rename, edit, keep in the Library or bookmark; the server keeps the previous text on an edit. */
  patchStory(id: string, body: StoryPatch, done?: string) {
    action(async () => { putStory(await call((c) => c.patchStory(id, body)), false); if (done) say(done); });
  },
  /** A cover picture from the story's characters and plot (needs the GPU; follows Multi's rules). */
  makeCover(id: string) {
    action(async () => {
      if (!isReady(get().state)) return say("Start the GPU session first.");
      putStory(await call((c) => c.makeCover(id)), false);
      say("Making the cover: it appears here when it is ready.");
    });
  },
  /** The next part, as a new story with the same characters (it knows how this part ended). */
  nextChapter(id: string, length: string, notes: string) {
    action(async () => {
      if (!isReady(get().state)) return say("Start the GPU session first.");
      const st = await call((c) => c.nextChapter(id, length, notes));
      set({ stories: [st, ...get().stories.filter((x) => x.id !== st.id)] });
      if (get().libraryStory) set({ libraryStory: st }); else set({ openStory: st });
      say(`Writing ${st.title}: you can close the page and come back.`);
    });
  },
  /** The whole roleplay becomes a story with the given title; it opens on the Story tab and fills in live. */
  chatToStory(title: string, notes: string) {
    action(async () => {
      const s = get(), c = currentCharacter();
      if (!isReady(s.state)) return say("Start the GPU session first.");
      if (!c || !s.chatMessages.length) return say("The chat is empty.");
      if (!title.trim()) return say("Give the story a title.");
      const st = await call((x) => x.storyFromChat(title.trim(), { name: c.name, persona: c.persona, scenario: c.scenario },
        c.userName, [...(c.greeting.trim() ? [{ role: "assistant", content: c.greeting }] : []), ...s.chatMessages], notes,
        currentChatModel()?.name ?? null));
      set({ stories: [st, ...get().stories.filter((x) => x.id !== st.id)], openStory: st, libraryStory: null, tab: "STORY" });
      say(`Writing "${st.title}" from the chat: you can close the page and come back.`);
    });
  },
  /** A better version as a new story ("1 <title>"); it opens and fills in live. The original stays. */
  rewriteStory(id: string, notes: string) {
    action(async () => {
      if (!isReady(get().state)) return say("Start the GPU session first.");
      const st = await call((c) => c.rewriteStory(id, notes));
      set({ stories: [st, ...get().stories.filter((x) => x.id !== st.id)] });
      if (get().libraryStory) set({ libraryStory: st }); else set({ openStory: st });
      say(`Rewriting as ${st.title}: you can close the page and come back.`);
    });
  },
  /** Pictures for 4–8 moments of the story, shown between its paragraphs. */
  illustrate(id: string, count: number) {
    action(async () => {
      if (!isReady(get().state)) return say("Start the GPU session first.");
      putStory(await call((c) => c.illustrate(id, count)), false);
      say("Choosing the scenes, then making the pictures: they appear in the story when ready.");
    });
  },

  // -- Cast, prompt templates, story presets
  async loadExtras(force = false) {
    const s = get();
    if (!s.client || (!force && s.cast && s.templates && s.presets)) return;
    try {
      const [cast, templates, presets] = await Promise.all([call((c) => c.castList()), call((c) => c.templates()), call((c) => c.presets())]);
      set({ cast, templates, presets });
    } catch (e) { say(errorText(e)); }
  },
  saveCastMember(c: Partial<CastMember>, done?: () => void) {
    action(async () => { await call((x) => x.saveCharacter(c)); await A.loadExtras(true); say(c.id ? "Character saved" : "Added to the Cast"); done?.(); });
  },
  deleteCastMember(id: string) { action(async () => { await call((x) => x.deleteCharacter(id)); await A.loadExtras(true); say("Character deleted"); }); },
  saveTemplate(t: Partial<Template>, done?: () => void) {
    action(async () => { await call((x) => x.saveTemplate(t)); await A.loadExtras(true); say("Template saved"); done?.(); });
  },
  deleteTemplate(id: string) { action(async () => { await call((x) => x.deleteTemplate(id)); await A.loadExtras(true); say("Template deleted"); }); },
  savePreset(p: Partial<Preset>, done?: () => void) {
    action(async () => { await call((x) => x.savePreset(p)); await A.loadExtras(true); say("Preset saved"); done?.(); });
  },
  deletePreset(id: string) { action(async () => { await call((x) => x.deletePreset(id)); await A.loadExtras(true); say("Preset deleted"); }); },
  /** Viewer → Story tab, with the plot started from the picture's prompt. */
  storyFromPicture(prompt: string) {
    A.updateStory("storyPlot", "Inspired by this picture: " + prompt.trim());
    set({ viewer: null, openStory: null });
    A.setTab("STORY");
    say("The plot starts from the picture: add the characters and write the story.");
  },

  /** A bookmark is saved quietly (no busy state), so it never blocks the reader. */
  async bookmarkStory(id: string, bookmark: number | null) {
    try { putStory(await call((c) => c.patchStory(id, { bookmark })), false); say(bookmark == null ? "Bookmark removed" : "Bookmarked"); }
    catch (e) { say(errorText(e)); }
  },
  showLibraryStory(id: string) { action(async () => { set({ libraryStory: await call((c) => c.story(id)) }); }); },
  closeLibraryStory() { set({ libraryStory: null }); },
  showStory(id: string) { action(async () => { set({ openStory: await call((c) => c.story(id)) }); }); },
  closeStory() { set({ openStory: null }); },
  async refreshStories() {
    try { set({ stories: await call((c) => c.stories()) }); } catch { return; }
    for (const key of ["openStory", "libraryStory"] as const) {
      const o = get()[key];
      if (!o) continue;
      const listed = get().stories.find((x) => x.id === o.id);
      const illus = (x?: Story | null) => x?.illusStatus ?? "";
      if (storyRunning(o) || o.coverStatus === "making" || /^(choosing|making)/.test(illus(o)) || listed?.status !== o.status
        || listed?.coverStatus !== o.coverStatus || illus(listed) !== illus(o)) {
        try { const st = await call((c) => c.story(o.id)); if (get()[key]?.id === st.id) set({ [key]: st } as Partial<S>); } catch { /* next time */ }
      }
    }
  },
  exportStory(st: Story, format: "txt" | "md" = "txt") {
    const base = st.title.replace(/[^A-Za-z0-9 _-]/g, "").trim().slice(0, 50) || "Story";
    downloadText(base + "." + format, format === "md" ? storyAsMarkdown(st) : storyAsText(st), format === "md" ? "text/markdown" : "text/plain");
    say("Story saved");
  },

  // -- search
  setSearch(p: Partial<Pick<S, "searchSource" | "searchKind" | "searchQuery">>) { set(p); },
  search(more = false) {
    const s = get();
    if (s.searching) return;
    save("search_source", s.searchSource);
    set({ searching: true, searchError: null });
    const cursor = more ? s.searchNext : null;
    call((c) => c.search(s.searchSource, s.searchKind, s.searchQuery.trim(), cursor))
      .then((p) => set({ searchResults: more ? [...get().searchResults, ...p.items] : p.items, searchNext: p.next }))
      .catch((e) => set({ searchError: errorText(e) })).finally(() => set({ searching: false }));
  },
  addFromSearch(item: SearchItem, v: SearchVersion, name: string, category: string, keywords: string | null) {
    action(async () => {
      const words = keywords == null ? null : splitWords(keywords);
      const e = item.source === "hf" ? await call((c) => c.addFromHf(item.id, item.kind, name, category, words))
        : await call((c) => c.civitai(v.url, { name, weight: item.kind === "loras" ? 0.8 : 1, category, triggerWords: words }));
      set({ addedFromSearch: new Set([...get().addedFromSearch, `${item.kind}/${item.id}/${v.id}`]) });
      await afterCatalogChange();
      say(`Added ${e.name} to ${modeLabel(category)}`);
    });
  },

  // -- chat models
  startLlm(name: string) { call((c) => c.startLlm(name)).then((l) => { setLlms(l); pollLlms(); }).catch((e) => say(errorText(e))); },
  stopLlm(name: string) { call((c) => c.stopLlm(name)).then((l) => { setLlms(l); pollLlms(); }).catch((e) => say(errorText(e))); },

  // -- roleplay chat
  selectChatModel(n: string) { set({ chatModel: n }); save("chat_model", n); },
  setChatMode(mode: ChatMode) {
    if (get().replying || get().chatMode === mode) return;
    save("chat_mode", mode);
    const slot = mode === "plain" ? "plain" : get().characterId;
    set({ chatMode: mode, chatMessages: load<ChatMsg[]>(mode === "plain" ? "chat_plain" : "chat_" + get().characterId, []), chatSavedId: load<string | null>("chat_sid_" + slot, null) });
  },
  selectCharacter(id: string) {
    if (get().replying) return;
    save("character", id);
    set(get().chatMode === "plain" ? { characterId: id } : { characterId: id, chatMessages: load<ChatMsg[]>("chat_" + id, []), chatSavedId: load<string | null>("chat_sid_" + id, null) });
  },
  /** Role-play characters live on the server (shared with the phone); this browser keeps a copy for offline use.
   *  The first time, the characters made here before are uploaded. */
  async syncCharacters() {
    if (!get().client) return;
    try {
      let server = await call((c) => c.roleplayList());
      if (!load<boolean>("rp_synced", false)) {
        const missing = get().characters.filter((c) => !server.some((x) => x.id === c.id));
        for (const c of missing) await call((x) => x.saveRoleplay(c));
        save("rp_synced", true);
        if (missing.length) server = await call((c) => c.roleplayList());
      }
      if (!server.length) { await call((x) => x.saveRoleplay(STARTER)); server = [STARTER]; }
      set({ characters: server }); save("characters", server);
      if (!server.some((c) => c.id === get().characterId) && get().chatMode === "roleplay" && !get().replying) A.selectCharacter(server[0].id);
    } catch { /* offline: keep the copy */ }
  },
  saveCharacter(c: Character) {
    const list = get().characters.some((x) => x.id === c.id) ? get().characters.map((x) => (x.id === c.id ? c : x)) : [...get().characters, c];
    set({ characters: list }); save("characters", list); A.selectCharacter(c.id);
    action(async () => { await call((x) => x.saveRoleplay(c)); });
  },
  deleteCharacter(id: string) {
    let list = get().characters.filter((x) => x.id !== id);
    if (!list.length) list = [STARTER];
    set({ characters: list }); save("characters", list); localStorage.removeItem(P + "chat_" + id); A.selectCharacter(list[0].id);
    action(async () => { await call((x) => x.deleteRoleplay(id)).catch(() => undefined); if (list[0] === STARTER) await call((x) => x.saveRoleplay(STARTER)); });
  },
  /** Start over: the conversation is cleared here; a saved copy stays in Saved chats. */
  clearChat() { if (!get().replying) { setChatSavedId(null); setChat([]); } },

  // -- saved chats (on the server, like sessions)
  refreshSavedChats() {
    action(async () => { set({ savedChats: await call((c) => c.savedChats()) }); });
  },
  /** Saves the open conversation (a new saved chat, or its own saved chat again); from then on it saves itself. */
  saveChatSession(title?: string) {
    action(async () => {
      const info = await call((c) => c.saveChat(chatBody(title)));
      setChatSavedId(info.id);
      set({ savedChats: [info, ...get().savedChats.filter((x) => x.id !== info.id)] });
      say(`Saved as "${info.title}": it keeps saving itself as you chat.`);
    });
  },
  openSavedChat(id: string) {
    if (get().replying) return;
    action(async () => {
      const sc = await call((c) => c.savedChat(id));
      if (sc.mode === "plain") {
        save("chat_mode", "plain"); set({ chatMode: "plain" });
      } else if (sc.character) {
        const ch = sc.character;
        const have = get().characters.find((x) => x.id === ch.id) ??
          get().characters.find((x) => x.name === ch.name && (x.persona === ch.persona || !ch.persona.trim()));
        let charId = have?.id;
        if (!have) {  // a character from the other device, or one deleted here: add it back
          const c: Character = { ...ch, id: ch.id && !get().characters.some((x) => x.id === ch.id) ? ch.id : newId(), userName: ch.userName || "You" };
          const list = [...get().characters, c];
          set({ characters: list }); save("characters", list); charId = c.id;
          await call((x) => x.saveRoleplay(c));
        }
        save("chat_mode", "roleplay"); save("character", charId);
        set({ chatMode: "roleplay", characterId: charId! });
      }
      if (sc.model && (get().state?.llms ?? []).some((m) => m.name === sc.model)) A.selectChatModel(sc.model);
      set({ chatMessages: sc.messages });
      save(get().chatMode === "plain" ? "chat_plain" : "chat_" + get().characterId, sc.messages);
      setChatSavedId(sc.id);
      say(`Opened "${sc.title}"`);
    });
  },
  /** A chat saved as .txt (Save .txt, here or on the phone) becomes a saved chat, and opens. */
  importChatFile(file: File) {
    action(async () => {
      if (file.size > 3_000_000) return say("This file is too big.");
      const info = await call(async (c) => c.importChat(await file.text()));
      set({ savedChats: [info, ...get().savedChats.filter((x) => x.id !== info.id)] });
      say(`Imported "${info.title}" (${info.count} messages)`);
      setTimeout(() => A.openSavedChat(info.id), 0);
    });
  },
  renameSavedChat(id: string, title: string) {
    action(async () => {
      const info = await call((c) => c.renameChat(id, title));
      set({ savedChats: get().savedChats.map((x) => (x.id === id ? info : x)) });
    });
  },
  deleteSavedChat(id: string) {
    action(async () => {
      await call((c) => c.deleteSavedChat(id));
      if (get().chatSavedId === id) setChatSavedId(null);
      set({ savedChats: get().savedChats.filter((x) => x.id !== id) });
      say("Saved chat deleted");
    });
  },
  sendChat(text: string) {
    const s = get();
    if (s.chatMode === "plain" && !text.trim()) return;
    const history = text.trim() ? [...s.chatMessages, { role: "user", content: text.trim() }] : s.chatMessages;
    if (!history.length && !currentCharacter()?.greeting.trim()) return;
    setChat(history); reply(history);
  },
  regenerate() {
    if (get().replying) return;
    const h = [...get().chatMessages];
    while (h.length && h[h.length - 1].role === "assistant") h.pop();
    setChat(h); reply(h);
  },
  undoChat() {
    const m = get().chatMessages;
    if (get().replying || !m.length) return;
    const i = m.map((x) => x.role).lastIndexOf("user");
    setChat(i >= 0 ? m.slice(0, i) : m.slice(0, -1));
  },
  exportChat() {
    const name = (get().chatMode === "plain" ? currentChatModel()?.name ?? "chat" : currentCharacter()?.name ?? "chat").replace(/[^A-Za-z0-9 _-]/g, "").trim() || "chat";
    const d = new Date(), p = (n: number) => String(n).padStart(2, "0");
    downloadText(`Chat with ${name} ${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}${p(d.getMinutes())}.txt`, chatAsText());
    say("Chat saved");
  },

  // -- Prompt AI
  updateAi(p: Partial<Pick<S, "aiIdea" | "aiTarget" | "aiModel" | "aiAutoSend">>) {
    set(p);
    const s = get();
    save("ai_idea", s.aiIdea); save("ai_target", s.aiTarget); save("ai_model", s.aiModel); save("ai_auto", s.aiAutoSend);
  },
  writePrompt() {
    const s = get();
    if (!s.state) return;
    if (!s.aiIdea.trim()) return say("Describe your idea first.");
    if (!isReady(s.state)) return say("Start the GPU session first.");
    if (s.aiBusy) return;
    const m = currentPromptModel();
    if (!m) return say("There is no prompt model on the server.");
    const loading = `loading ${m.name} (first time: a few minutes)`;
    set({ aiBusy: true, aiStatus: llmReady(m) ? "writing the prompt" : loading });
    (async () => {
      try {
        const id = await call((c) => c.promptAi(s.aiIdea, s.aiTarget, m.name, s.mode));
        for (;;) {
          await sleep(1200);
          const j = await patient((t) => set({ aiStatus: t }), (c) => c.chatJob(id));
          set({ aiStatus: j.progress === "loading model" ? loading : j.text ? `writing the prompt (${j.text.length} characters)` : get().aiStatus });
          if (chatDone(j)) {
            if (j.status === "error" || !j.result) say(j.error ?? "Prompt AI failed: try again.");
            else {
              set({ aiResult: j.result });
              if (get().aiAutoSend) { A.applyPrompt(j.result, false); say(`Prompt, model and LoRAs are set in the ${j.result.target === "video" ? "Video" : "Create"} tab.`); }
            }
            break;
          }
        }
        try { setLlms(await call((c) => c.llms())); } catch { /* keep */ }
      } catch (e) { say(errorText(e)); } finally { set({ aiBusy: false, aiStatus: "" }); }
    })();
  },
  // -- Prompt AI, Story tab: the reader's words -> the Story creator's fields
  updateSt(p: Partial<Pick<S, "stText" | "stParts">>) { set(p); const s = get(); save("st_text", s.stText); save("st_parts", s.stParts); },
  planStory() {
    const s = get();
    if (!s.stText.trim()) return say("Write what the story should be about first.");
    if (!isReady(s.state)) return say("Start the GPU session first.");
    if (s.stBusy) return;
    const m = currentPromptModel();
    if (!m) return say("There is no prompt model on the server.");
    const loading = `loading ${m.name} (first time: a few minutes)`;
    set({ stBusy: true, stStatus: llmReady(m) ? "planning the story" : loading });
    (async () => {
      try {
        const id = await call((c) => c.promptStory(s.stText, s.stParts, m.name));
        for (;;) {
          await sleep(1200);
          const j = await patient((t) => set({ stStatus: t }), (c) => c.chatJob(id));
          set({ stStatus: j.progress === "loading model" ? loading : j.text ? `planning the story (${j.text.length} characters)` : get().stStatus });
          if (chatDone(j)) {
            if (j.status === "error" || !j.raw) say(j.error ?? "Prompt AI failed: try again.");
            else { const p = parseStoryPlan(j.raw); set({ stPlan: p }); save("st_plan", p); }
            break;
          }
        }
        try { setLlms(await call((c) => c.llms())); } catch { /* keep */ }
      } catch (e) { say(errorText(e)); } finally { set({ stBusy: false, stStatus: "" }); }
    })();
  },
  /** Fills the Story tab with the plan; write: start writing it right away (with its title). */
  useStoryPlan(write: boolean) {
    const p = get().stPlan;
    if (!p) return;
    A.updateStory("storyWomen", p.women); A.updateStory("storyMen", p.men); A.updateStory("storyPlot", p.plot);
    A.updateStory("storyNotes", p.notes); A.updateStory("storyLength", p.length);
    if (!write) { set({ tab: "STORY" }); return say("The Story tab is filled in: check it and tap Write."); }
    action(async () => {
      const s = get();
      if (!isReady(s.state)) return say("Start the GPU session first.");
      const st = await call((c) => c.startStory(p.women, p.men, p.plot, p.notes, p.length, currentChatModel()?.name ?? null, p.title));
      set({ stories: [st, ...get().stories.filter((x) => x.id !== st.id)], openStory: st, tab: "STORY" });
      say(`Writing "${st.title}" with ${st.model}: you can close the page and come back.`);
    });
  },
  editStoryPlan(p: StoryPlan) { set({ stPlan: p }); save("st_plan", p); },
  /** Create's Photo / Video / Multi switch: all live under one bottom-bar icon. */
  setCreateKind(k: "CREATE" | "VIDEO" | "MULTI") { save("create_kind", k); set({ createKind: k, tab: k }); },

  // -- Prompt AI, Complex tab
  updateCx(p: Partial<Pick<S, "aiTab" | "cxIdea" | "cxMulti" | "cxCount" | "cxPer" | "cxAuto" | "cxPick">>) {
    set(p);
    const s = get();
    save("ai_tab", s.aiTab); save("cx_idea", s.cxIdea); save("cx_multi", s.cxMulti); save("cx_count", s.cxCount); save("cx_per", s.cxPer);
    save("cx_auto", s.cxAuto); save("cx_pick", s.cxPick);
  },
  /** Plans the variations and writes every prompt on the server; the list fills as they come. */
  writePlan() {
    const s = get();
    if (!s.cxIdea.trim()) return say("Describe your idea first.");
    if (!isReady(s.state)) return say("Start the GPU session first.");
    if (planRunning(s.plan)) return;
    const m = currentPromptModel();
    if (!m) return say("There is no prompt model on the server.");
    const count = s.cxMulti ? Math.max(2, Math.min(30, s.cxCount)) : 1;
    const pick = s.cxAuto ? null : s.cxPick;
    if (!s.cxAuto && (!pick || pick.video !== (s.aiTarget === "video"))) return say(`Manual: pick ${s.aiTarget === "video" ? "a video" : "a picture"} model and LoRAs with + first.`);
    (async () => {
      try {
        let p = await call((c) => c.startPlan(s.cxIdea, s.aiTarget, count, m.name, s.mode, pick));
        set({ plan: p, planItems: [], planBatch: null });
        while (planRunning(p)) {
          await sleep(2000);
          p = await patient(() => {}, (c) => c.plan(p.id));
          set({ plan: p, planItems: p.items });
          save("cx_items", p.items);
        }
        if (p.status === "error") say(p.error ?? "Prompt AI failed: try again.");
        else if (p.status === "done") say(`${p.items.length} prompt${p.items.length === 1 ? "" : "s"} ready` + (p.errors ? ` (${p.errors} failed)` : ""));
        try { setLlms(await call((c) => c.llms())); } catch { /* keep */ }
      } catch (e) { say(errorText(e)); set({ plan: null }); }
    })();
  },
  /** Each prompt the owner liked becomes its own Workflow set, made as it is (count pictures; clips: 1). */
  planToWorkflow(items: PlanItem[]) {
    action(async () => {
      if (!items.length) return;
      const per = get().cxPer;
      const n = await call((c) => c.addWorkflowSets(items.map((r) => resultToSet(r, r.target === "video" ? 1 : per))));
      say(`Added ${n} set${n === 1 ? "" : "s"} to the Workflow tab: run them there.`);
    });
  },
  cancelPlan() { const p = get().plan; if (p) call((c) => c.cancelPlan(p.id)).catch((e) => say(errorText(e))); },
  removePlanItem(i: number) { const items = get().planItems.filter((_, k) => k !== i); set({ planItems: items }); save("cx_items", items); },
  clearPlan() { set({ planItems: [], plan: null, planBatch: null }); save("cx_items", []); },
  /** Makes every prompt in the list (through Multi: it goes on with the page closed). */
  runPlan() {
    action(async () => {
      const s = get();
      if (!s.planItems.length) return;
      if (!isReady(s.state)) return say("Start the GPU session first.");
      const target = s.planItems[0].target === "video" ? "video" : "image";
      const b = await call((c) => c.startPromptBatch(s.planItems, target, s.mode, s.cxPer, s.multiLabel));
      set({ batches: [b, ...get().batches.filter((x) => x.id !== b.id)], planBatch: b.id });
      say(`Making ${s.planItems.length} prompts: you can close the page, they go to the gallery.`);
    });
  },
  applyPrompt(r: PromptResult, open: boolean) {
    const loras = Object.fromEntries(r.loras);
    if (r.target === "video") {
      const v = get().videoDraft;
      A.updateVideoDraft({ ...v, prompt: r.prompt, negative: r.negativePrompt ?? v.negative, model: r.model, loras,
        shape: r.shape === "landscape" ? "LANDSCAPE" : r.shape === "square" ? "SQUARE" : "PORTRAIT", seconds: r.seconds ?? v.seconds });
      if (open) set({ tab: "VIDEO" });
    } else {
      A.updateDraft({ ...get().draft, prompt: r.prompt, negative: r.negativePrompt, model: r.model, loras,
        size: r.shape === "landscape" ? "LANDSCAPE" : r.shape === "square" ? "SQUARE" : "PORTRAIT" });
      if (open) set({ tab: "CREATE" });
    }
  },

  // -- create
  updateDraft(d: Draft) { set({ draft: d }); save("draft", d); },
  generate() {
    const { state: s, draft: d, mode } = get();
    if (!s) return;
    if (!d.prompt.trim()) return say("Write a prompt first.");
    if (!isReady(s)) return say("Start the GPU session first.");
    const model = createModel(s, d, mode);
    const [w, h] = presetSize(d.size, archOf(s, model));
    const allowed = new Set(lorasFor(s, model, mode).map((l) => l.name));
    const loras = Object.entries(d.loras).filter(([n]) => allowed.has(n));
    set({ job: { status: "queued", progress: "Sending…", images: [], error: null, seed: null, model: null } });
    (async () => {
      try {
        const id = await call((c) => c.generate({ prompt: d.prompt.trim(), negativePrompt: d.negative, model, loras, width: w, height: h,
          steps: d.steps, cfg: d.cfg, scheduler: d.scheduler, seed: d.seed, count: d.count }));
        await followImage(id);
      } catch (e) { set({ job: { status: "error", progress: "", images: [], error: errorText(e), seed: null, model: null } }); say(errorText(e)); }
    })();
  },

  // -- video
  updateVideoDraft(d: VideoDraft) { set({ videoDraft: d }); save("vdraft", d); },
  generateVideo() {
    const { state: s, videoDraft: d, mode } = get();
    if (!s) return;
    if (!d.prompt.trim()) return say("Describe the video (or the motion) first.");
    if (!isReady(s)) return say("Start the GPU session first.");
    const vm = videoModelsIn(s, mode);
    const model = d.model && vm.includes(d.model) ? d.model : vm[0];
    if (!model) return say("There is no video model on the server.");
    const allowed = new Set(lorasFor(s, model, mode).map((l) => l.name));
    const loras = Object.entries(d.loras).filter(([n]) => allowed.has(n));
    const shape = videoShape(d.shape);
    set({ videoJob: { status: "queued", progress: "Sending…", images: [], error: null, seed: null, model: null }, videoResult: null });
    (async () => {
      try {
        const id = await call((c) => c.generate({ prompt: d.prompt.trim(), negativePrompt: d.negative, model, loras, width: shape.width, height: shape.height,
          steps: d.steps, cfg: d.cfg, seed: d.seed, image: d.startImage, frames: framesFor(d.seconds), fps: 24 }));
        await followVideo(id);
      } catch (e) { set({ videoJob: { status: "error", progress: "", images: [], error: errorText(e), seed: null, model: null } }); say(errorText(e)); }
    })();
  },
  animate(name: string) {
    const info = get().infoCache[name];
    const v = get().videoDraft;
    A.updateVideoDraft({ ...v, startImage: name, shape: info?.width && info.height ? closestVideoShape(info.width, info.height) : v.shape });
    set({ viewer: null, tab: "VIDEO" });
  },
  reuse(info: ImageInfo, sameSeed: boolean) {
    const loras = Object.fromEntries(info.loras);
    if (isVideoName(info.name)) {
      const v = get().videoDraft;
      A.updateVideoDraft({ ...v, prompt: info.prompt, negative: info.negativePrompt, model: info.model, loras,
        shape: info.width && info.height ? closestVideoShape(info.width, info.height) : v.shape, seconds: infoSeconds(info) ?? v.seconds,
        steps: info.steps, cfg: info.cfg, seed: sameSeed ? info.seed ?? -1 : -1, startImage: info.startImage });
      set({ viewer: null, tab: "VIDEO" });
      return;
    }
    const d = get().draft;
    A.updateDraft({ ...d, prompt: info.prompt, negative: info.negativePrompt, model: info.model, loras,
      size: info.width && info.height ? closestPreset(info.width, info.height) : d.size, steps: info.steps, cfg: info.cfg,
      scheduler: info.scheduler, seed: sameSeed ? info.seed ?? -1 : -1, count: 1 });
    set({ viewer: null, tab: "CREATE" });
  },

  // -- gallery
  openViewer(names: string[], index: number) { set({ viewer: { names, index } }); },
  closeViewer() { set({ viewer: null }); },
  refreshGallery() { loadGallery(true); A.loadAlbums(); },
  loadAlbums() { call((c) => c.albums()).then((albums) => set({ albums })).catch(() => {}); },
  /** "" = everything, "none" = not in any album, else an album's id. */
  setGalleryAlbum(id: string) { if (id === get().galleryAlbum) return; set({ galleryAlbum: id, gallery: [], galleryTotal: 0 }); save("gallery_album", id); loadGallery(true); },
  /** A new album, with these items in it (may be none); shows it when open is set. */
  createAlbum(name: string, items: string[] = [], open = false) {
    action(async () => {
      const a = await call((c) => c.createAlbum(name, items));
      A.loadAlbums();
      say(items.length ? `Album "${a.name}" made with ${a.count} item${a.count === 1 ? "" : "s"}` : `Album "${a.name}" made`);
      if (open) A.setGalleryAlbum(a.id);
    });
  },
  renameAlbum(id: string, name: string) { action(async () => { await call((c) => c.renameAlbum(id, name)); A.loadAlbums(); say("Album renamed"); }); },
  /** Deletes only the album: its pictures stay in the gallery. */
  deleteAlbum(id: string) {
    action(async () => {
      await call((c) => c.deleteAlbum(id));
      if (get().galleryAlbum === id) A.setGalleryAlbum("");
      A.loadAlbums(); say("Album deleted; its pictures are still in the gallery");
    });
  },
  addToAlbum(id: string, names: string[]) {
    action(async () => {
      const a = await call((c) => c.albumItems(id, names));
      A.loadAlbums(); say(`Added to "${a.name}"`);
      if (get().galleryAlbum === "none") { const gone = new Set(names); const s = get(); set({ gallery: s.gallery.filter((g) => !gone.has(g.name)), galleryTotal: Math.max(0, s.galleryTotal - names.length) }); }
    });
  },
  removeFromAlbum(id: string, names: string[]) {
    action(async () => {
      const a = await call((c) => c.albumItems(id, [], names));
      A.loadAlbums(); say(`Removed from "${a.name}"`);
      if (get().galleryAlbum === id) { const gone = new Set(names); const s = get(); set({ gallery: s.gallery.filter((g) => !gone.has(g.name)), galleryTotal: Math.max(0, s.galleryTotal - names.length) }); }
    });
  },
  /** Words that must be in the prompt; the list reloads shortly after typing stops. */
  setGalleryQuery(q: string) {
    set({ galleryQuery: q });
    clearTimeout(queryTimer);
    queryTimer = setTimeout(() => { set({ gallery: [], galleryTotal: 0 }); loadGallery(true); }, 400);
  },
  /** A heart on a picture or video; in the ♥ view an un-hearted item leaves the list. */
  async toggleFav(name: string) {
    const was = get().infoCache[name]?.fav ?? get().gallery.find((g) => g.name === name)?.fav ?? false;
    try { await call((c) => c.favorite(name, !was)); } catch (e) { return say(errorText(e)); }
    const s = get();
    const upd = (g: ImageInfo) => (g.name === name ? { ...g, fav: !was } : g);
    const cache = { ...s.infoCache };
    if (cache[name]) cache[name] = { ...cache[name], fav: !was };
    set({ infoCache: cache, gallery: s.galleryKind === "fav" && was ? s.gallery.filter((g) => g.name !== name) : s.gallery.map(upd),
      galleryTotal: s.galleryKind === "fav" && was ? Math.max(0, s.galleryTotal - 1) : s.galleryTotal });
    say(was ? "Removed from favourites" : "Added to favourites");
  },
  /** Stars 0-5 on a picture or video (0 clears them). */
  async rate(name: string, rating: number) {
    try { await call((c) => c.rateImage(name, rating)); } catch (e) { return say(errorText(e)); }
    const s = get();
    const cache = { ...s.infoCache };
    if (cache[name]) cache[name] = { ...cache[name], rating };
    set({ infoCache: cache, gallery: s.gallery.map((g) => (g.name === name ? { ...g, rating } : g)) });
  },
  /** new: newest first; best: most stars first. */
  setGallerySort(sort: string) { if (sort === get().gallerySort) return; set({ gallerySort: sort, gallery: [], galleryTotal: 0 }); save("gallery_sort", sort); loadGallery(true); },
  /** The album as a zip file, saved by the browser. */
  downloadAlbum(id: string, name: string) {
    say("Packing the album…");
    action(async () => {
      const blob = await call((c) => c.albumZip(id));
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob); a.download = (name.replace(/[^\w .-]+/g, "_").trim() || "album") + ".zip"; a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 60_000);
    });
  },
  /** All, only photos, only videos or only favourites. */
  setGalleryKind(kind: string) { if (kind === get().galleryKind) return; set({ galleryKind: kind, gallery: [], galleryTotal: 0 }); save("gallery_kind", kind); loadGallery(true); },
  loadMoreGallery() { const s = get(); if (!s.galleryLoading && s.gallery.length < s.galleryTotal) loadGallery(false); },
  deleteImage(name: string) {
    action(async () => {
      await call((c) => c.deleteImage(name));
      const s = get();
      const viewer = s.viewer ? (() => { const left = s.viewer.names.filter((n) => n !== name); return left.length ? { names: left, index: Math.min(s.viewer.index, left.length - 1) } : null; })() : null;
      set({ gallery: s.gallery.filter((g) => g.name !== name), galleryTotal: s.galleryTotal - 1, results: s.results.filter((r) => r !== name),
        videoResult: s.videoResult === name ? null : s.videoResult, viewer });
      if (s.videoDraft.startImage === name) A.updateVideoDraft({ ...s.videoDraft, startImage: null });
      say("Deleted");
    });
  },
  /** Several gallery items at once (the grid's Select mode). */
  deleteImages(names: string[]) {
    action(async () => {
      const r = await call((c) => c.deleteImages(names));
      const gone = new Set(r.deleted);
      const s = get();
      set({ gallery: s.gallery.filter((g) => !gone.has(g.name)), galleryTotal: Math.max(0, s.galleryTotal - gone.size),
        results: s.results.filter((x) => !gone.has(x)), videoResult: s.videoResult && gone.has(s.videoResult) ? null : s.videoResult });
      if (s.videoDraft.startImage && gone.has(s.videoDraft.startImage)) A.updateVideoDraft({ ...s.videoDraft, startImage: null });
      say(r.failed.length ? `Deleted ${r.deleted.length}; ${r.failed.length} could not be deleted` : `Deleted ${r.deleted.length}`);
    });
  },
  saveToDevice(name: string) {
    action(async () => {
      const blob = await call((c) => c.imageBlob(name, false));
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob); a.download = name; a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 10_000);
    });
  },
  share(name: string) {
    action(async () => {
      const blob = await call((c) => c.imageBlob(name, false));
      const file = new File([blob], name, { type: isVideoName(name) ? "video/mp4" : "image/png" });
      const nav = navigator as Navigator & { canShare?: (d: unknown) => boolean };
      if (nav.share && nav.canShare?.({ files: [file] })) await nav.share({ files: [file] }).catch(() => undefined);
      else say("This browser can't share files: use Save.");
    });
  },
};

export function createModel(s: ServerState, d: Draft, mode: string): string | null {
  const im = imageModelsIn(s, mode);
  return (d.model && im.includes(d.model) ? d.model : null) ?? (s.model && im.includes(s.model) ? s.model : null)
    ?? (s.defaultModel && im.includes(s.defaultModel) ? s.defaultModel : null) ?? im[0] ?? s.defaultModel;
}

async function afterCatalogChange() { set({ catalog: await call((c) => c.catalog()) }); await A.refreshState(); }

function setLlms(l: LlmModel[]) { const s = get().state; if (s) set({ state: { ...s, llms: l } }); }

let llmPolling = false;
function pollLlms() {
  if (llmPolling) return;
  llmPolling = true;
  (async () => {
    for (;;) {
      await sleep(2500);
      let l: LlmModel[];
      try { l = await call((c) => c.llms()); } catch { continue; }
      setLlms(l);
      if (!l.some(llmBusy)) { const err = l.find((m) => m.state === "error")?.error; if (err) say(err); break; }
    }
    llmPolling = false;
  })();
}

async function refreshEvents() {
  const s = get();
  const serverLast = s.state?.lastEventId;
  if (serverLast == null) return;
  if (s.lastEventId >= 0 && serverLast === s.lastEventId) return;
  try {
    const since = s.lastEventId < 0 || serverLast < s.lastEventId ? 0 : s.lastEventId;
    const page = await call((c) => c.events(since));
    const events = since === 0 ? page.events.slice(-300) : [...get().events, ...page.events].slice(-300);
    let unseen = get().unseenProblems;
    if (s.lastEventId >= 0) {
      const problems = page.events.filter((e) => e.level === "error");
      if (get().tab !== "EVENTS") unseen += problems.length;
      if (problems.length) say(problems[problems.length - 1].text);
    }
    set({ events, unseenProblems: unseen, lastEventId: page.lastId });
  } catch { /* shown by refreshState */ }
}

async function followImage(id: string) {
  for (;;) {
    const j = await patient((m) => set({ job: get().job ? { ...get().job!, progress: m } : null }), (c) => c.job(id));
    set({ job: j });
    if (jobFinished(j)) break;
    await sleep(1500);
  }
  const j = get().job!;
  if (j.status === "done") { set({ results: j.images }); A.refreshGallery(); } else say(j.error ?? "Generation failed");
}

async function followVideo(id: string) {
  for (;;) {
    const j = await patient((m) => set({ videoJob: get().videoJob ? { ...get().videoJob!, progress: m } : null }), (c) => c.job(id));
    set({ videoJob: j });
    if (jobFinished(j)) break;
    await sleep(2000);
  }
  const j = get().videoJob!;
  if (j.status === "done") { set({ videoResult: j.images[0] ?? null }); A.refreshGallery(); } else say(j.error ?? "The video failed");
}

/** After the page was closed: follow the newest unfinished image and video jobs on the server again. */
function resumeJobs() {
  if (get().resumed || !get().client) return;
  set({ resumed: true });
  call((c) => c.jobs()).then((list) => {
    const img = list.find(([, k, j]) => k === "image" && !jobFinished(j));
    if (img && !get().job) { set({ job: img[2] }); followImage(img[0]).catch(() => undefined); }
    const vid = list.find(([, k, j]) => k === "video" && !jobFinished(j));
    if (vid && !get().videoJob) { set({ videoJob: vid[2] }); followVideo(vid[0]).catch(() => undefined); }
  }).catch(() => set({ resumed: false }));
}

function loadGallery(reset: boolean) {
  if (!get().client) return;
  set({ galleryLoading: true });
  const kind = get().galleryKind, q = get().galleryQuery, album = get().galleryAlbum, sort = get().gallerySort;
  call((c) => c.images(reset ? 0 : get().gallery.length, 60, kind, q, album, sort)).then((p) => {
    if (get().galleryKind !== kind || get().galleryQuery !== q || get().galleryAlbum !== album || get().gallerySort !== sort) return;  // the filter changed meanwhile
    const cache = { ...get().infoCache };
    p.images.forEach((i) => { cache[i.name] = i; });
    set({ infoCache: cache, gallery: reset ? p.images : [...get().gallery, ...p.images], galleryTotal: p.total });
  }).catch((e) => {
    if (album && /no such album/i.test(errorText(e))) { set({ galleryAlbum: "" }); save("gallery_album", ""); loadGallery(true); return; }
    say(errorText(e));
  }).finally(() => set({ galleryLoading: false }));
}

function setChat(list: ChatMsg[]) {
  set({ chatMessages: list });
  save(get().chatMode === "plain" ? "chat_plain" : "chat_" + get().characterId, list);
  const sid = get().chatSavedId;
  if (sid && list.length) {  // a saved chat keeps saving itself (quietly; Save shows any problem)
    const ac = get().client;
    ac?.saveChat(chatBody()).then((info) => set({ savedChats: [info, ...get().savedChats.filter((x) => x.id !== info.id)] })).catch(() => {});
  }
}

function setChatSavedId(id: string | null) {
  const slot = get().chatMode === "plain" ? "plain" : get().characterId;
  save("chat_sid_" + slot, id); set({ chatSavedId: id });
}

/** The open conversation as the server saves it. */
function chatBody(title?: string) {
  const s = get(), plain = s.chatMode === "plain", c = plain ? null : currentCharacter();
  return { id: s.chatSavedId, ...(title?.trim() ? { title: title.trim() } : {}), mode: s.chatMode, character: c, model: currentChatModel()?.name ?? null, messages: s.chatMessages };
}

function reply(history: ChatMsg[]) {
  const plain = get().chatMode === "plain";
  const c = currentCharacter();
  if (!c && !plain) return;
  const m = currentChatModel();
  if (!m) return say("There is no chat model on the server.");
  if (get().replying) return;  // a model that is off starts by itself on the server (after any pictures being made)
  set({ replying: true, replyText: "", replyStatus: llmReady(m) ? "writing" : `starting ${m.name}` });
  (async () => {
    try {
      // Plain chat: only the conversation goes to the model (no system prompt, names or first message).
      const send: ChatMsg[] = [];
      if (!plain && c) {
        send.push({ role: "system", content: systemPrompt(c) });
        if (c.greeting.trim()) send.push({ role: "assistant", content: c.greeting });
      }
      send.push(...history.slice(-60));
      const id = await call((cl) => plain ? cl.chat(m.name, send, 0.7, 1200) : cl.chat(m.name, send, 0.9, 450));
      for (;;) {
        await sleep(1200);
        const j = await patient((t) => set({ replyStatus: t }), (cl) => cl.chatJob(id));
        set({ replyText: j.text, replyStatus: j.status === "running" && j.text ? "writing" : j.progress || (j.status === "running" ? "writing" : get().replyStatus) });
        if (chatDone(j)) {
          if (j.status === "error") say(j.error ?? "The reply failed.");
          else if (j.text.trim()) setChat([...history, { role: "assistant", content: j.text.trim() }]);
          break;
        }
      }
    } catch (e) { say(errorText(e)); } finally { set({ replying: false, replyText: "", replyStatus: "" }); }
  })();
}

function chatAsText() {
  const s = get(), plain = s.chatMode === "plain", c = plain ? undefined : currentCharacter();
  const me = c?.userName.trim() || "You", them = plain ? s.chatModel || "Model" : c?.name.trim() || "Character";
  const d = new Date(), p = (n: number) => String(n).padStart(2, "0");
  let t = `Chat with ${them}\n${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  if (s.chatModel) t += " · " + s.chatModel;
  t += "\n\n";
  if (c?.scenario.trim()) t += "Scenario: " + c.scenario.trim() + "\n\n";
  if (c?.greeting.trim()) t += them + ":\n" + c.greeting.trim() + "\n\n";
  s.chatMessages.forEach((m) => { t += (m.role === "user" ? me : them) + ":\n" + m.content.trim() + "\n\n"; });
  return t.trimEnd() + "\n";
}

/** A changed story into the list and into whichever reader shows it (or, with open, the Story tab's reader). */
function putStory(st: Story, open: boolean) {
  const s = get();
  const p: Partial<S> = { stories: s.stories.some((x) => x.id === st.id) ? s.stories.map((x) => (x.id === st.id ? st : x)) : [st, ...s.stories] };
  if (s.libraryStory?.id === st.id) p.libraryStory = st;
  if (s.openStory?.id === st.id || (open && s.libraryStory?.id !== st.id)) p.openStory = st;
  set(p);
}

function storyAsMarkdown(st: Story) {
  return `# ${st.title || "Story"}\n\n` + storyParagraphs(st.text).join("\n\n") + "\n";
}

function downloadText(name: string, text: string, type = "text/plain") {
  const a = document.createElement("a");
  a.href = URL.createObjectURL(new Blob([text], { type: type + ";charset=utf-8" }));
  a.download = name; a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 10_000);
}

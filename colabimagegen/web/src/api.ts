import type { Character } from "./characters";
// The ImageGen backend's API: the same calls and types as the Android app's core/Api.kt.
/* eslint-disable @typescript-eslint/no-explicit-any */

export class ApiError extends Error {
  constructor(public code: number, message: string) { super(message); }
}

export const MODES = ["sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "god"] as const;
/** Modes with violence and no sexual content: no sex stories there. */
export const noStories = (m: string) => m === "gore";
export const CATEGORIES = ["sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "any"];
export function modeLabel(m: string) {
  return m === "bdsm" ? "BDSM" : m === "hentai" ? "Hentai" : m === "pixg" ? "PixG" : m === "presex" ? "PreSex" : m === "ansex" ? "AnSex" : m === "hesex" ? "HeSex" : m === "gore" ? "Gore" : m === "god" ? "God" : m === "any" ? "Every mode" : "Sex";
}
/** The modes of a category: one ("sex") or several ("sex,bdsm"). */
export const categoriesOf = (c?: string | null) => String(c ?? "").split(",").map((x) => x.trim()).filter(Boolean);
/** "Sex, BDSM", or "every mode". */
export const categoryText = (c?: string | null) => { const cs = categoriesOf(c); return !cs.length || cs.includes("any") ? "every mode" : cs.map(modeLabel).join(", "); };
/** Whether something of [category] shows in [mode]. Hentai mode shows only hentai models and LoRAs. */
export function inMode(category: string, mode: string | null) {
  const cs = categoriesOf(category);
  if (mode === "hentai") return cs.includes("hentai");
  return mode == null || mode === "god" || cs.includes("any") || cs.includes(mode);
}
/** The families a model or LoRA of [arch] can be set to ("" = worked out from Civitai's base model). */
export const familiesFor = (arch: string, kind: string): string[] =>
  arch === "sdxl" ? ["sdxl", "pony", "illustrious", ...(kind === "loras" ? ["any"] : [])] : arch === "sd15" ? ["sd15", ...(kind === "loras" ? ["any"] : [])] : [];
export function familyLabel(f?: string | null) {
  if (f === "pony") return "Pony";
  if (f === "illustrious") return "Illustrious";
  if (f === "sd15") return "SD 1.5";
  if (f === "any") return "any";
  if (f === "wan5b") return "Video";
  if (f === "wan14b") return "Video 14B (A100)";
  return "SDXL";
}
/** The capsule colour for a model family (the same on the phone). */
export const FAMILY_COLORS: Record<string, string> = {
  pony: "#e8590c", illustrious: "#7c3aed", sdxl: "#2563eb", sd15: "#0d9488", wan5b: "#db2777", wan14b: "#be123c", any: "#6b7280",
};
export const familyColor = (f?: string | null) => FAMILY_COLORS[f ?? ""] ?? FAMILY_COLORS.sdxl;
/** A model's family: the catalog's family, or its architecture when the family is not known. */
export const familyKey = (f?: string | null) => (f && FAMILY_COLORS[f] ? f : "sdxl");

/** The pictures on a Civitai page, small, straight from Civitai's public API (no token needed).
 *  civitaiUrl: the page link the catalog keeps (…/models/<id>?modelVersionId=<v>). */
export async function civitaiPictures(civitaiUrl: string, width = 320): Promise<string[]> {
  const v = civitaiUrl.match(/modelVersionId=(\d+)/)?.[1];
  const m = civitaiUrl.match(/\/models\/(\d+)/)?.[1];
  let images: any[] = [];
  if (v) {
    const r = await fetch(`https://civitai.com/api/v1/model-versions/${v}`);
    if (r.ok) images = (await r.json()).images ?? [];
  } else if (m) {
    const r = await fetch(`https://civitai.com/api/v1/models/${m}`);
    if (r.ok) images = (await r.json()).modelVersions?.[0]?.images ?? [];
  }
  return images.filter((i) => i?.url && (i.type ?? "image") === "image")
    .map((i) => String(i.url).replace(/\/(original=true|width=\d+)(,[^/]*)?\//, `/width=${width}/`));
}

export const isVideoArch = (a?: string | null) => a === "wan5b" || a === "wan14b";
export const isVideoName = (n: string) => n.endsWith(".mp4");
/** Frames for a clip of [seconds] at [fps]: Wan wants 4k+1 frames. */
export const framesFor = (seconds: number, fps = 24) => Math.floor((seconds * fps) / 4) * 4 + 1;

const str = (o: any, k: string): string | null => (o == null || o[k] == null ? null : String(o[k]));
const strings = (a: any): string[] => (Array.isArray(a) ? a.map(String) : []);
const num = (v: any, d: number) => (typeof v === "number" && !isNaN(v) ? v : v != null && !isNaN(+v) ? +v : d);

export interface LoraInfo { name: string; arch: string; defaultWeight: number; triggerWords: string[]; family: string | null; category: string }
export interface DownloadInfo { state: string; doneMb: number; totalMb: number | null; error: string | null }
export interface GpuOption { id: string; label: string; vramGb: number; cuPerHour: string; note: string }
export interface LlmModel { name: string; role: string; title: string; exclusive: boolean; sizeGb: number | null; state: string; progress: string; error: string | null }
export interface ColabCall { cmd: string; seconds: number }
export interface Defaults { negativePrompt: string; steps: number; cfg: number; width: number; height: number; scheduler: string }

export const GPU_DEFAULTS: GpuOption[] = [
  { id: "T4", label: "T4", vramGb: 16, cuPerHour: "1.1–1.2", note: "Cheapest, about 2–3× slower than L4. Free tier too." },
  { id: "L4", label: "L4", vramGb: 24, cuPerHour: "1.5–1.7", note: "Good speed for images and video, low cost. Recommended." },
  { id: "A100", label: "A100", vramGb: 40, cuPerHour: "5.3–5.4", note: "Fast; about 3× the cost of L4." },
  { id: "A100-80", label: "A100 80GB", vramGb: 80, cuPerHour: "6.8–7.5", note: "A100 with high RAM (80 GB), about 4–5× the cost of L4." },
];

export const llmReady = (m: LlmModel) => m.state === "ready";
export const llmBusy = (m: LlmModel) => ["starting", "downloading", "loading"].includes(m.state);

function parseLlms(a: any): LlmModel[] {
  return Array.isArray(a) ? a.map((o: any) => ({
    name: String(o.name ?? ""), role: String(o.role ?? "chat"), title: String(o.title ?? ""), exclusive: !!o.exclusive,
    sizeGb: o.size_gb == null ? null : +o.size_gb, state: String(o.state ?? "off"), progress: String(o.progress ?? ""),
    error: str(o, "error"),
  })) : [];
}

export interface ServerState {
  state: string; message: string; gpu: string | null; gpus: string[]; autoStopMinutes: number; idleMinutes: number; startWith: "pictures" | "agent"; highMem: boolean; fallback: boolean;
  stopsInMinutes: number | null; model: string | null; status: string | null; gpuInfo: string | null;
  models: Record<string, string>; loras: LoraInfo[]; defaults: Defaults; schedulers: string[];
  uiUrl: string | null; uiUser: string | null; uiPassword: string | null; jobsRunning: number; defaultModel: string | null;
  stuck: boolean; colabCalls: ColabCall[]; lastEventId: number; modelFamilies: Record<string, string>; llms: LlmModel[];
  gpuOptions: GpuOption[]; modelCategories: Record<string, string>; sizes: Record<string, number>;
  downloads: Record<string, DownloadInfo>; onDisk: Set<string>; diskFreeGb: number | null; diskTotalGb: number | null;
}

export function parseState(o: any): ServerState {
  const loras: LoraInfo[] = Object.keys(o.loras ?? {}).sort().map((k) => {
    const v = o.loras[k];
    return { name: k, arch: v.arch ?? "sdxl", defaultWeight: num(v.default_weight, 1), triggerWords: strings(v.trigger_words),
      family: str(v, "family"), category: v.category || "sex" };
  });
  const models: Record<string, string> = {};
  Object.keys(o.models ?? {}).sort().forEach((k) => { models[k] = o.models[k] ?? "sdxl"; });
  const d = o.defaults ?? {};
  const downloads: Record<string, DownloadInfo> = {};
  Object.entries(o.downloads ?? {}).forEach(([k, v]: [string, any]) => {
    downloads[k] = { state: v.state ?? "", doneMb: num(v.done_mb, 0), totalMb: v.total_mb == null ? null : +v.total_mb, error: str(v, "error") };
  });
  const gpuOptions: GpuOption[] = Array.isArray(o.gpu_options) && o.gpu_options.length
    ? o.gpu_options.map((g: any) => ({ id: String(g.id), label: String(g.label ?? g.id), vramGb: num(g.vram_gb, 0), cuPerHour: String(g.cu_per_hour ?? ""), note: String(g.note ?? "") }))
    : GPU_DEFAULTS;
  return {
    state: o.state ?? "off", message: o.message ?? "", gpu: str(o, "gpu"),
    gpus: strings(o.gpus).length ? strings(o.gpus) : GPU_DEFAULTS.map((g) => g.id),
    autoStopMinutes: num(o.auto_stop_minutes, 30), idleMinutes: num(o.idle_minutes, 0), startWith: o.start_with === "agent" ? "agent" : "pictures", highMem: o.high_mem === true, fallback: o.fallback !== false,
    stopsInMinutes: o.stops_in_minutes == null ? null : +o.stops_in_minutes,
    model: str(o, "model"), status: str(o, "status"), gpuInfo: str(o, "gpu_info"), models, loras,
    defaults: { negativePrompt: d.negative_prompt ?? "", steps: num(d.steps, 30), cfg: num(d.cfg, 5.5), width: num(d.width, 832),
      height: num(d.height, 1216), scheduler: d.scheduler ?? "dpmpp_2m_karras" },
    schedulers: strings(o.schedulers), uiUrl: str(o, "ui_url"), uiUser: str(o, "ui_user"), uiPassword: str(o, "ui_password"),
    jobsRunning: num(o.jobs_running, 0), defaultModel: str(o, "default_model"), stuck: !!o.stuck,
    colabCalls: Array.isArray(o.colab_calls) ? o.colab_calls.map((c: any) => ({ cmd: String(c.cmd), seconds: num(c.seconds, 0) })) : [],
    lastEventId: num(o.last_event_id, 0), modelFamilies: o.model_families ?? {}, llms: parseLlms(o.llms), gpuOptions,
    modelCategories: o.model_categories ?? {}, sizes: o.sizes ?? {}, downloads, onDisk: new Set(strings(o.on_disk)),
    diskFreeGb: o.disk?.free_gb ?? null, diskTotalGb: o.disk?.total_gb ?? null,
  };
}

// -- helpers on the state, as in ServerState (Kotlin)
export const isReady = (s?: ServerState | null) => s?.state === "ready";
export const isBusy = (s?: ServerState | null) => s?.state === "starting" || s?.state === "stopping";
export const modelCategory = (s: ServerState, n: string) => s.modelCategories[n] ?? "any";
export const archOf = (s: ServerState, m?: string | null) => s.models[m ?? s.model ?? ""] ?? "sdxl";
export const familyOf = (s: ServerState, m?: string | null): string | null => s.modelFamilies[m ?? s.model ?? ""] ?? null;
export const imageModels = (s: ServerState) => Object.keys(s.models).filter((k) => !isVideoArch(s.models[k]));
export const videoModels = (s: ServerState) => Object.keys(s.models).filter((k) => isVideoArch(s.models[k]));
export const imageModelsIn = (s: ServerState, mode: string) => imageModels(s).filter((m) => inMode(modelCategory(s, m), mode));
export const videoModelsIn = (s: ServerState, mode: string) => videoModels(s).filter((m) => inMode(modelCategory(s, m), mode));
/** The LoRAs made for this model: same arch and family; with a mode, only that mode's and the "any" ones. */
export function lorasFor(s: ServerState, model: string | null, mode: string | null): LoraInfo[] {
  const arch = archOf(s, model), family = familyOf(s, model);
  return s.loras.filter((l) => l.arch === arch && (family == null || l.family == null || l.family === "any" || l.family === family) && inMode(l.category, mode));
}

/** The picture models a LoRA works with (same arch and family) that show in this mode. */
export function modelsForLora(s: ServerState, lora: string, mode: string | null): string[] {
  return (mode ? imageModelsIn(s, mode) : imageModels(s)).filter((m) => lorasFor(s, m, null).some((l) => l.name === lora));
}

/** LoRAs whose name or keywords hold every typed word (any case); the ones in `keep` (turned on) always stay. */
export function searchLoras<T extends { name: string; triggerWords: string[] }>(list: T[], query: string, keep: (name: string) => boolean = () => false): T[] {
  const words = query.toLowerCase().split(/\s+/).filter(Boolean);
  if (!words.length) return list;
  return list.filter((l) => keep(l.name) || words.every((w) => l.name.toLowerCase().includes(w) || l.triggerWords.some((t) => t.toLowerCase().includes(w))));
}

export interface Job { status: string; progress: string; images: string[]; error: string | null; seed: number | null; model: string | null }
export const jobFinished = (j?: Job | null) => j != null && (j.status === "done" || j.status === "error");
const parseJob = (o: any): Job => ({ status: o.status ?? "", progress: o.progress ?? "", images: strings(o.images), error: str(o, "error"),
  seed: o.seed == null ? null : +o.seed, model: str(o, "model") });

export interface ImageInfo {
  name: string; time: number; prompt: string; negativePrompt: string | null; model: string | null; loras: [string, number][];
  seed: number | null; steps: number | null; cfg: number | null; width: number | null; height: number | null; scheduler: string | null;
  frames: number | null; fps: number | null; startImage: string | null;
  /** A heart (favourite), kept on the server. */
  fav: boolean;
  /** Stars 0-5 (0 = not rated), kept on the server. */
  rating: number;
}
export const infoSeconds = (i: ImageInfo) => (i.frames != null && i.fps ? i.frames / i.fps : null);
function parseImage(o: any): ImageInfo {
  const m = o.meta ?? {};
  const loras: [string, number][] = Array.isArray(m.loras) ? m.loras.map((x: any) =>
    Array.isArray(x) ? [String(x[0]), num(x[1], 1)] : [String(x.name), num(x.weight, 1)]) : [];
  const n = (k: string) => (m[k] == null ? null : +m[k]);
  return { name: o.name, fav: o.fav === true, rating: Math.max(0, Math.min(5, num(o.rating, 0))), time: num(o.time, 0), prompt: m.prompt ?? "", negativePrompt: str(m, "negative_prompt"), model: str(m, "model"),
    loras, seed: n("seed"), steps: n("steps"), cfg: n("cfg"), width: n("width"), height: n("height"), scheduler: str(m, "scheduler"),
    frames: n("frames"), fps: n("fps"), startImage: str(m, "start_image") };
}

export interface ChatMsg { role: string; content: string }
export interface PromptResult { target: string; model: string; loras: [string, number][]; prompt: string; negativePrompt: string | null; shape: string; seconds: number | null; notes: string }
export interface ChatJob { status: string; text: string; progress: string; error: string | null; result: PromptResult | null; raw: any }
/** The Story tab's answer: the Story creator's fields (plot as numbered parts). */
export interface StoryPlan { title: string; women: string; men: string; plot: string; notes: string; length: string }
export const parseStoryPlan = (o: any): StoryPlan => ({ title: o?.title ?? "", women: o?.women ?? "", men: o?.men ?? "", plot: o?.plot ?? "",
  notes: o?.notes ?? "", length: ["short", "medium", "long"].includes(o?.length) ? o.length : "medium" });
export const chatDone = (j: ChatJob) => j.status === "done" || j.status === "error";
function parseResult(o: any): PromptResult {
  return { target: o.target ?? "image", model: o.model ?? "", loras: (o.loras ?? []).map((x: any) => [String(x.name), num(x.weight, 0.8)]),
    prompt: o.prompt ?? "", negativePrompt: str(o, "negative_prompt"), shape: o.shape ?? "portrait",
    seconds: o.seconds == null ? null : +o.seconds, notes: o.notes ?? "" };
}

/** The Complex tab's job: variations of an idea, each written into a full prompt (shown as they come). */
export interface PlanItem extends PromptResult { idea: string }
/** Complex, manual: the model and LoRAs the owner picked with + (words: the keywords they ticked). */
export interface CxPick { video: boolean; model: string; loras: { name: string; weight: number; words: string[] }[] }
/** A finished prompt as its own Workflow set (made as it is, count times). */
export const resultToSet = (r: PromptResult, count = 1): WfImage => ({
  album: "", model: r.model, loras: r.loras.map(([name, weight]) => ({ name, weight })), count, kind: r.target === "video" ? "video" : "image",
  shape: ["portrait", "landscape", "square"].includes(r.shape) ? r.shape : "portrait", prompt: r.prompt,
  seconds: Math.max(2, Math.min(5, Math.floor(r.seconds ?? 3))), exact: true, negative: r.negativePrompt ?? "" });
export interface Plan { id: string; status: string; count: number; variations: string[]; items: PlanItem[]; errors: number; progress: string; error: string | null }
export const planRunning = (p: Plan | null) => !!p && (p.status === "planning" || p.status === "writing");
const parsePlan = (o: any): Plan => ({ id: o.id ?? "", status: o.status ?? "", count: num(o.count, 1), variations: strings(o.variations),
  items: (o.items ?? []).map((x: any) => ({ ...parseResult(x), idea: x.idea ?? "" })), errors: num(o.errors, 0), progress: o.progress ?? "",
  error: str(o, "error") });
/** A prompt as the server takes it back (Make all). */
export const resultJson = (r: PromptResult & { idea?: string }) => ({ target: r.target, model: r.model, loras: r.loras.map(([name, weight]) => ({ name, weight })),
  prompt: r.prompt, negative_prompt: r.negativePrompt, shape: r.shape, seconds: r.seconds, notes: r.notes, idea: r.idea ?? r.prompt });

export interface CatalogEntry {
  kind: string; name: string; source: string; arch: string; defaultWeight: number; triggerWords: string[]; baseModel: string | null;
  title: string | null; civitaiUrl: string | null; sizeMb: number | null; family: string | null; category: string;
}
const parseEntry = (kind: string, o: any): CatalogEntry => ({
  kind, name: o.name ?? "", source: o.source ?? "", arch: o.arch ?? "sdxl", defaultWeight: num(o.default_weight, 1),
  triggerWords: strings(o.trigger_words), baseModel: str(o, "base_model"), title: str(o, "title"), civitaiUrl: str(o, "civitai_url"),
  sizeMb: o.size_mb == null ? null : +o.size_mb, family: str(o, "family"), category: o.category || "sex",
});
export interface Catalog { defaultModel: string; models: CatalogEntry[]; loras: CatalogEntry[] }
const parseCatalog = (o: any): Catalog => ({ defaultModel: o.default_model ?? "", models: (o.models ?? []).map((x: any) => parseEntry("models", x)),
  loras: (o.loras ?? []).map((x: any) => parseEntry("loras", x)) });

/** gpu: what the GPU itself did (started, stopped, a model loaded or unloaded). */
/** One model on the Models screen. kind: llm | picture; state: off | queued | downloading | starting | loading | ready | error. */
export interface ModelRow { kind: string; name: string; title: string; sizeGb: number | null; state: string; progress: string; error: string | null; downloaded: boolean; category: string }
export interface ModelsOverview { gpu: string; groups: { id: string; title: string; models: ModelRow[] }[] }
const parseOverview = (o: any): ModelsOverview => ({
  gpu: o.gpu ?? "", groups: (o.groups ?? []).map((g: any) => ({ id: g.id ?? "", title: g.title ?? "", models: (g.models ?? []).map((m: any) => ({
    kind: m.kind ?? "", name: m.name ?? "", title: m.title ?? "", sizeGb: typeof m.size_gb === "number" ? m.size_gb : null, state: m.state ?? "off",
    progress: m.progress ?? "", error: m.error ?? null, downloaded: !!m.downloaded, category: m.category ?? "" })) })),
});
export interface LlmManaged { name: string; role: string; title: string; sizeGb: number | null; source: string; removed: boolean }
const parseManaged = (o: any): LlmManaged[] => (o?.models ?? []).map((m: any) => ({ name: String(m.name), role: String(m.role ?? "chat"),
  title: String(m.title ?? ""), sizeGb: m.size_gb == null ? null : +m.size_gb, source: String(m.source ?? ""), removed: m.removed === true }));
export interface CivitaiStats { downloads: number | null; up: number | null; down: number | null }
/** 1234 -> "1.2k", 2400000 -> "2.4M". */
export const shortCount = (n: number) => n >= 1e6 ? `${(n / 1e6).toFixed(n >= 1e7 ? 0 : 1)}M` : n >= 1e3 ? `${(n / 1e3).toFixed(n >= 1e4 ? 0 : 1)}k` : String(n);
export type EditOp = "upscale" | "fix" | "vary" | "outpaint" | "pose";
export interface AppEvent { id: number; time: number; level: string; kind: string; text: string; gpu: boolean }
export interface ColabSession { name: string | null; endpoint: string; hardware: string | null; shape: string | null; variant: string | null; ours: boolean; joinable: boolean; adoptable: boolean; training: boolean }
export interface ColabSessions { sessions: ColabSession[]; balance: number | null; ratePerHour: number | null }
const parseSessions = (o: any): ColabSessions => ({
  sessions: (o.sessions ?? []).map((x: any) => ({ name: str(x, "name"), endpoint: x.endpoint ?? "", hardware: str(x, "hardware"), shape: str(x, "shape"),
    variant: str(x, "variant"), ours: !!x.ours, joinable: !!x.joinable, adoptable: !!x.adoptable, training: !!x.training })),
  balance: o.usage?.balance ?? null, ratePerHour: o.usage?.rate_per_hour ?? null,
});

/** A gallery album: a named group of pictures and videos (an item can be in several). */
export interface Album { id: string; name: string; count: number; cover: string | null }
const parseAlbum = (o: any): Album => ({ id: o.id ?? "", name: o.name ?? "", count: num(o.count, 0), cover: str(o, "cover") });

export interface BatchItem { idea: string; status: string; prompt: string | null; model: string | null; images: string[]; error: string | null }
/** target: "image" or "video" (one clip per idea). */
export interface Batch { id: string; created: number; status: string; count: number; target: string; items: BatchItem[] }
const parseBatch = (o: any): Batch => ({ id: o.id ?? "", created: num(o.created, 0), status: o.status ?? "", count: num(o.count, 1),
  target: o.target === "video" ? "video" : "image",
  items: (o.items ?? []).map((x: any) => ({ idea: x.idea ?? "", status: x.status ?? "", prompt: str(x, "prompt"), model: str(x, "model"), images: strings(x.images), error: str(x, "error") })) });

/** A LoRA training: a draft with pictures until it starts, then its progress on the GPU. */
export interface Train {
  id: string; created: number; status: string; name: string; trigger: string; caption: string; model: string;
  strength: string; rank: number; resolution: number; category: string; images: string[]; captions: Record<string, string>;
  imageCount: number; steps: number; step: number; total: number | null; loss: number | null; etaS: number | null;
  progress: string; error: string | null; lora: string | null; partial: boolean; gpu: string;
}
export const TRAIN_RUNNING = ["starting", "uploading", "preparing", "loading", "caching", "training", "saving"];
const parseTrain = (o: any): Train => ({
  id: o.id ?? "", created: num(o.created, 0), status: o.status ?? "draft", name: o.name ?? "", trigger: o.trigger ?? "",
  caption: o.caption ?? "", model: o.model ?? "", strength: o.strength ?? "normal", rank: num(o.rank, 16), resolution: num(o.resolution, 1024),
  category: o.category ?? "sex", images: strings(o.images), captions: o.captions ?? {}, imageCount: num(o.image_count, 0),
  steps: num(o.steps, 0), step: num(o.step, 0), total: o.total == null ? null : +o.total, loss: o.loss == null ? null : +o.loss,
  etaS: o.eta_s == null ? null : +o.eta_s, progress: o.progress ?? "", error: str(o, "error"), lora: str(o, "lora"), partial: !!o.partial, gpu: o.gpu ?? "main",
});
export type TrainFields = Partial<Pick<Train, "name" | "trigger" | "caption" | "model" | "strength" | "rank" | "resolution" | "category">> & { captions?: Record<string, string> };

export interface Story {
  id: string; created: number; status: string; title: string; women: string; men: string; plot: string; words: number; model: string;
  part: number; parts: number; progress: string; text: string; error: string | null; notes: string; length: string | null;
  /** In the Library (never removed by the server); the bookmarked paragraph; when the text was last edited. */
  kept: boolean; bookmark: number | null; edited: number | null;
  /** The cover picture (a gallery name); "making" or "failed: …" while/if it is being made; an edit can be restored. */
  cover: string | null; coverStatus: string | null; hasPrevious: boolean;
  /** Next chapters share a series (the first part's id); part 1, 2, … */
  series: string | null; partNo: number | null;
  /** Pictures between the paragraphs: [{p, image}]; "choosing the scenes" / "making the pictures" / "failed: …". */
  illustrations: { p: number; image: string }[]; illusStatus: string | null;
  /** Your 1-5 star rating (null: not rated). */
  rating: number | null;
}
/** A Cast character (21 or older). */
export interface CastMember { id: string; name: string; gender: "woman" | "man"; age: number; looks: string; personality: string; style: string }
/** A prompt template: {slot}s are filled from short lists (a {character} slot from the Cast). */
export interface Template {
  id: string; name: string; kind: "image" | "video"; mode: string; prompt: string; slots: Record<string, string[]>;
  negative?: string; model?: string; loras?: Record<string, number>; size?: string; shape?: string;
}
/** Saved story instructions (Extra instructions). */
export interface Preset { id: string; name: string; text: string }
export const characterText = (c: CastMember) => {
  const rest = [c.looks, c.personality, c.style ? "wears " + c.style : ""].filter((x) => x).join("; ");
  return `${c.name}, ${c.age}, ${c.gender}` + (rest ? `: ${rest}` : "");
};
export const templateSlots = (prompt: string) => [...new Set([...prompt.matchAll(/\{(\w+)\}/g)].map((m) => m[1]))];
/** Same as the server's story.fill_template: an empty slot disappears with its comma. */
export function fillTemplate(prompt: string, values: Record<string, string>) {
  let t = prompt.replace(/\{(\w+)\}/g, (_, k) => (values[k] ?? "").trim());
  t = t.replace(/\s*,(\s*,)+/g, ",").replace(/\s+(in|at|with|on|wearing)\s*(,|$)/g, "$2").replace(/\s+,/g, ",");
  return t.replace(/^\s*,\s*|\s*,\s*$/g, "").replace(/\s{2,}/g, " ").trim();
}
export interface StoryPatch { title?: string; text?: string; kept?: boolean; bookmark?: number | null; restore?: boolean; rating?: number }

/** A Chat-tab conversation saved on the server, to reopen and continue later (from the web or the phone). */
export interface SavedChatInfo { id: string; title: string; mode: "roleplay" | "plain"; character: string | null; model: string | null; count: number; created: number; updated: number }
export interface SavedChat extends Omit<SavedChatInfo, "character" | "count"> {
  character: { id: string; name: string; persona: string; scenario: string; greeting: string; userName: string } | null; messages: ChatMsg[];
}
const parseChatInfo = (o: any): SavedChatInfo => ({ id: o.id ?? "", title: o.title ?? "Chat", mode: o.mode === "plain" ? "plain" : "roleplay",
  character: str(o, "character"), model: str(o, "model"), count: num(o.count, 0), created: num(o.created, 0), updated: num(o.updated, 0) });
/** The story's paragraphs, as the server counts them for bookmarks (split on blank lines). */
export const storyParagraphs = (text: string) => text.split(/\n\s*\n/).map((p) => p.trim()).filter((p) => p);
export const storyRunning = (s: Story) => ["waiting", "starting", "writing"].includes(s.status);
export const STORY_LENGTHS: [string, string, number][] = [["short", "Short", 1000], ["medium", "Medium", 2500], ["long", "Long", 5000]];
/** How much a Continue adds: id, label, about how many words. */
export const STORY_MORE: [string, string, number][] = [["short", "A little", 500], ["medium", "Some", 1000], ["long", "A lot", 2000]];
const parseStory = (o: any): Story => ({ id: o.id ?? "", created: num(o.created, 0), status: o.status ?? "", title: o.title ?? "", women: o.women ?? "",
  men: o.men ?? "", plot: o.plot ?? "", words: num(o.words, 0), model: o.model ?? "", part: num(o.part, 0), parts: num(o.parts, 1),
  progress: o.progress ?? "", text: o.text ?? "", error: str(o, "error"), notes: o.notes ?? "", length: str(o, "length"),
  kept: o.kept === true, bookmark: typeof o.bookmark === "number" ? o.bookmark : null, edited: typeof o.edited === "number" ? o.edited : null,
  cover: str(o, "cover"), coverStatus: str(o, "cover_status"), hasPrevious: !!o.prev_text,
  series: str(o, "series"), partNo: typeof o.part_no === "number" ? o.part_no : null,
  illustrations: Array.isArray(o.illustrations) ? o.illustrations.filter((i: any) => i && typeof i.p === "number" && i.image) : [],
  illusStatus: str(o, "illus_status"), rating: typeof o.rating === "number" && o.rating > 0 ? o.rating : null });
export function storyAsText(s: Story) {
  let t = s.title + "\n\n";
  if (s.women.trim()) t += "Woman / women: " + s.women.trim() + "\n";
  if (s.men.trim()) t += "Man / men: " + s.men.trim() + "\n";
  if (s.plot.trim()) t += "Plot: " + s.plot.trim() + "\n";
  if (s.notes.trim()) t += "Instructions: " + s.notes.trim() + "\n";
  return t + "\n" + s.text.trim() + "\n";
}

export interface RuleList { id: string; title: string; about: string; builtin: string[]; words: string[] }
export interface Rules { lists: RuleList[]; texts: { id: string; title: string; text: string }[] }
const parseRules = (o: any): Rules => ({
  lists: (o.lists ?? []).map((x: any) => ({ id: x.id, title: x.title ?? "", about: x.about ?? "", builtin: strings(x.builtin), words: strings(x.words) })),
  texts: (o.texts ?? []).map((x: any) => ({ id: x.id, title: x.title ?? "", text: x.text ?? "" })),
});

export interface SearchVersion { id: string; name: string; baseModel: string; family: string | null; sizeMb: number | null; triggerWords: string[]; thumb: string | null; url: string }
export interface SearchItem {
  source: string; id: string; kind: string; name: string; suggestedName: string; creator: string | null; nsfw: boolean; downloads: number;
  likes: number; tags: string[]; thumb: string | null; page: string; versions: SearchVersion[];
}
const parseSearchItem = (o: any): SearchItem => ({
  source: o.source ?? "", id: String(o.id ?? ""), kind: o.kind ?? "", name: o.name ?? "", suggestedName: o.suggested_name ?? "",
  creator: str(o, "creator"), nsfw: !!o.nsfw, downloads: num(o.downloads, 0), likes: num(o.likes, 0), tags: strings(o.tags),
  thumb: str(o, "thumb"), page: o.page ?? "",
  versions: (o.versions ?? []).map((v: any) => ({ id: String(v.id ?? ""), name: v.name ?? "", baseModel: v.base_model ?? "", family: str(v, "family"),
    sizeMb: v.size_mb == null ? null : +v.size_mb, triggerWords: strings(v.trigger_words), thumb: str(v, "thumb"), url: v.url ?? "" })),
});

export interface GenParams {
  prompt: string; negativePrompt?: string | null; model?: string | null; loras: [string, number][]; width?: number; height?: number;
  steps?: number | null; cfg?: number | null; scheduler?: string | null; seed: number; count?: number; image?: string | null; frames?: number; fps?: number;
}

/** The ideas in a multi-generator text: paragraphs separated by a blank line. */
export function splitIdeas(text: string) {
  return text.replace(/\r/g, "").split(/\n\s*\n/).map((t) => t.trim().replace(/\s*\n\s*/g, " ")).filter((t) => t);
}

export const MANUAL_SITES: [string, string][] = [["hf", "Hugging Face"], ["civitai", "Civitai"], ["civitai_red", "civitai.red"], ["link", "Other link"]];
/** The catalog source for something added by hand, or an error message. */
export function manualSource(site: string, input: string, lora: boolean): { ok: string } | { err: string } {
  const t = input.trim().replace(/\/$/, "");
  if (!t) return { err: "Paste the link first." };
  if (site === "hf") {
    if (t.startsWith("hf:")) return { ok: t };
    const path = (t.includes("huggingface.co/") ? t.split("huggingface.co/")[1] : t).split("?")[0];
    const parts = path.split("/").filter((p) => p);
    if (parts.length >= 4 && (parts[2] === "blob" || parts[2] === "resolve"))
      return parts.length >= 5 ? { ok: `hf:${parts[0]}/${parts[1]}/${parts.slice(4).join("/")}` } : { err: "That link has no file in it." };
    if (parts.length >= 3 && parts[parts.length - 1].endsWith(".safetensors")) return { ok: "hf:" + parts.join("/") };
    if (parts.length === 2 && !lora) return { ok: parts.join("/") };
    if (parts.length === 2) return { err: "Give the LoRA's file: open it on Hugging Face and copy the link of the .safetensors file." };
    return { err: "Not a Hugging Face file link or owner/repo." };
  }
  if (site === "civitai" || site === "civitai_red") {
    const host = site === "civitai" ? "civitai.com" : "civitai.red";
    const v = /modelVersionId=(\d+)/.exec(t)?.[1] ?? /\/api\/download\/models\/(\d+)/.exec(t)?.[1] ?? (/^\d+$/.test(t) ? t : null);
    return v == null ? { err: `Open the version you want on ${host} and copy its link (it has ?modelVersionId=…).` } : { ok: `https://${host}/api/download/models/${v}` };
  }
  return t.startsWith("https://") || t.startsWith("http://") ? { ok: t } : { err: "The link must start with https://" };
}

/** Image shapes, with sizes that suit each model type (SDXL ~1 MP, SD 1.5 ~0.4 MP). */
export const SIZE_PRESETS: { id: string; label: string; xl: [number, number]; sd15: [number, number] }[] = [
  { id: "PORTRAIT", label: "Portrait", xl: [832, 1216], sd15: [512, 768] },
  { id: "LANDSCAPE", label: "Landscape", xl: [1216, 832], sd15: [768, 512] },
  { id: "SQUARE", label: "Square", xl: [1024, 1024], sd15: [512, 512] },
  { id: "TALL", label: "Tall 9:16", xl: [768, 1344], sd15: [448, 768] },
  { id: "WIDE", label: "Wide 16:9", xl: [1344, 768], sd15: [768, 448] },
];
export const presetSize = (id: string, arch: string) => { const p = SIZE_PRESETS.find((x) => x.id === id) ?? SIZE_PRESETS[0]; return arch === "sd15" ? p.sd15 : p.xl; };
export const closestPreset = (w: number, h: number) =>
  SIZE_PRESETS.reduce((a, b) => (Math.abs(b.xl[0] / b.xl[1] - w / h) < Math.abs(a.xl[0] / a.xl[1] - w / h) ? b : a)).id;
export const VIDEO_SHAPES: { id: string; label: string; width: number; height: number }[] = [
  { id: "PORTRAIT", label: "Portrait", width: 480, height: 832 },
  { id: "LANDSCAPE", label: "Landscape", width: 832, height: 480 },
  { id: "SQUARE", label: "Square", width: 640, height: 640 },
  { id: "PORTRAIT_HD", label: "Portrait HD", width: 704, height: 1280 },
  { id: "LANDSCAPE_HD", label: "Landscape HD", width: 1280, height: 704 },
];
export const videoShape = (id: string) => VIDEO_SHAPES.find((v) => v.id === id) ?? VIDEO_SHAPES[0];
export const closestVideoShape = (w: number, h: number) =>
  VIDEO_SHAPES.reduce((a, b) => {
    const s = (v: typeof b) => Math.abs(v.width / v.height - w / h) + Math.abs(v.width * v.height - w * h) / 1e6;
    return s(b) < s(a) ? b : a;
  }).id;

const enc = encodeURIComponent;

/** "img.example.com" -> "https://img.example.com"; drops a trailing "/" or "/api". Empty: this page's own server. */
export function normalizeUrl(url: string) {
  let u = url.trim().replace(/\/+$/, "");
  if (!u) return "";
  if (!/^https?:\/\//.test(u)) u = "https://" + u;
  if (u.endsWith("/api")) u = u.slice(0, -4);
  return u;
}

export class ApiClient {
  readonly base: string;
  constructor(baseUrl: string, private key: string) { this.base = normalizeUrl(baseUrl); }

  async request(method: string, path: string, body?: unknown, opts: { auth?: boolean; timeoutMs?: number } = {}): Promise<any> {
    const r = await this.open(method, path, body, opts);
    const text = await r.text();
    return text.trim() ? JSON.parse(text) : {};
  }

  async open(method: string, path: string, body?: unknown, { auth = true, timeoutMs = 60_000 } = {}): Promise<Response> {
    const ctl = new AbortController();
    const timer = setTimeout(() => ctl.abort(), timeoutMs);
    const headers: Record<string, string> = { Accept: "application/json" };
    if (auth) headers.Authorization = "Bearer " + this.key;
    if (body !== undefined) headers["Content-Type"] = "application/json";
    let r: Response;
    try {
      r = await fetch(this.base + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal: ctl.signal, cache: "no-store" });
    } catch (e) {
      throw new ApiError(0, (e as Error).name === "AbortError" ? "The server took too long to answer." : "Can't reach the server.");
    } finally {
      clearTimeout(timer);
    }
    if (!r.ok) {
      let detail = "";
      try { const j = await r.json(); detail = typeof j.detail === "string" ? j.detail : ""; } catch { /* not JSON */ }
      throw new ApiError(r.status, detail || (r.status === 401 ? "Wrong API key." : r.status === 502 || r.status === 503
        ? "The server is up but the backend is not running." : r.status === 504 ? "Colab took too long to answer. Try again." : `Server error ${r.status}`));
    }
    return r;
  }

  // -- LoRA training
  /** Every model by use (agent, chat, video, images) with its state on the GPU. */
  modelsOverview = async (): Promise<ModelsOverview> => parseOverview(await this.request("GET", "/api/models/overview"));
  /** action: download | start | stop. */
  modelsAction = async (kind: string, name: string, action: string) => parseOverview(await this.request("POST", "/api/models/action", { kind, name, action }));
  trains = async (): Promise<Train[]> => ((await this.request("GET", "/api/train")).trains ?? []).map(parseTrain);
  newTrain = async (f: TrainFields) => parseTrain(await this.request("POST", "/api/train", f));
  editTrain = async (id: string, f: TrainFields) => parseTrain(await this.request("PATCH", `/api/train/${enc(id)}`, f));
  /** One picture's bytes as the body (no JSON). */
  addTrainImage = async (id: string, file: Blob) => {
    const ctl = new AbortController();
    const timer = setTimeout(() => ctl.abort(), 300_000);
    try {
      const r = await fetch(this.base + `/api/train/${enc(id)}/images`, { method: "POST", body: file, signal: ctl.signal,
        headers: { Authorization: "Bearer " + this.key, "Content-Type": "application/octet-stream" } });
      const j = await r.json().catch(() => ({}));
      if (!r.ok) throw new ApiError(r.status, typeof j.detail === "string" ? j.detail : `Server error ${r.status}`);
      return parseTrain(j.train);
    } catch (e) {
      if (e instanceof ApiError) throw e;
      throw new ApiError(0, (e as Error).name === "AbortError" ? "The upload took too long." : "Can't reach the server.");
    } finally { clearTimeout(timer); }
  };
  addTrainGallery = async (id: string, names: string[]) => {
    const j = await this.request("POST", `/api/train/${enc(id)}/gallery`, { names });
    return { added: num(j.added, 0), errors: strings(j.errors), train: parseTrain(j.train) };
  };
  trainImageBlob = async (id: string, file: string) => (await this.open("GET", `/api/train/${enc(id)}/images/${enc(file)}?size=256`)).blob();
  removeTrainImage = async (id: string, file: string) => parseTrain(await this.request("DELETE", `/api/train/${enc(id)}/images/${enc(file)}`));
  /** `gpu`: "main" (the running session) or a GPU type for a Colab session of its own. */
  startTrain = async (id: string, gpu: string) => parseTrain(await this.request("POST", `/api/train/${enc(id)}/start`, { gpu }));
  cancelTrain = async (id: string) => parseTrain(await this.request("POST", `/api/train/${enc(id)}/cancel`, {}));
  deleteTrain = async (id: string) => { await this.request("DELETE", `/api/train/${enc(id)}`); };

  health = async () => !!(await this.request("GET", "/api/health", undefined, { auth: false })).ok;
  state = async () => parseState(await this.request("GET", "/api/state"));
  startSession = async (gpu: string) => parseState(await this.request("POST", "/api/session", { gpu }));
  stopSession = async () => parseState(await this.request("DELETE", "/api/session"));
  generate = async (p: GenParams): Promise<string> => {
    const b: any = { prompt: p.prompt, loras: p.loras.map(([name, weight]) => ({ name, weight })), seed: p.seed, count: p.count ?? 1 };
    if (p.negativePrompt != null) b.negative_prompt = p.negativePrompt;
    if (p.model != null) b.model = p.model;
    for (const k of ["width", "height", "steps", "cfg", "scheduler", "image", "frames", "fps"] as const) if (p[k] != null) b[k] = p[k];
    return (await this.request("POST", "/api/generate", b)).job;
  };
  job = async (id: string) => parseJob(await this.request("GET", `/api/jobs/${enc(id)}`));
  /** Redraws the white part of `mask` (a PNG data URL) in picture `image`: a job like generate's. */
  inpaint = async (p: { image: string; mask: string; prompt: string; negativePrompt?: string; strength: number; onlyMasked: boolean;
    padding: number; count: number; model?: string | null; loras?: { name: string; weight: number }[]; seed?: number | null; mode?: string }) =>
    (await this.request("POST", "/api/inpaint", { image: p.image, mask: p.mask, prompt: p.prompt, negative_prompt: p.negativePrompt || undefined,
      strength: p.strength, only_masked: p.onlyMasked, padding: p.padding, count: p.count, model: p.model || undefined,
      loras: p.loras, seed: p.seed ?? undefined, mode: p.mode })).job as string;
  /** Every chat model, also removed ones (Manage → Chat models). */
  llmManage = async (): Promise<LlmManaged[]> => parseManaged(await this.request("GET", "/api/llm/manage"));
  /** {title?: "" for the original, removed?: bool}: back comes the whole list. */
  llmEdit = async (name: string, b: { title?: string; removed?: boolean }) => parseManaged(await this.request("PUT", `/api/llm/manage/${enc(name)}`, b));
  /** The picture tools (POST /api/edit): body {op, image, ...}; a job like generate's. */
  edit = async (body: Record<string, unknown>) => (await this.request("POST", "/api/edit", body)).job as string;
  jobs = async (): Promise<[string, string, Job][]> =>
    ((await this.request("GET", "/api/jobs")).jobs ?? []).map((o: any) => [String(o.id), o.kind ?? "image", parseJob(o)]);
  loadModel = async (name: string) => { await this.request("POST", "/api/load", { model: name }); };

  llms = async () => parseLlms((await this.request("GET", "/api/llm")).models);
  startLlm = async (name: string) => parseLlms((await this.request("POST", "/api/llm/start", { model: name })).models);
  stopLlm = async (name: string) => parseLlms((await this.request("POST", "/api/llm/stop", { model: name })).models);
  chat = async (model: string, messages: ChatMsg[], temperature: number, maxTokens: number): Promise<string> =>
    (await this.request("POST", "/api/chat", { model, temperature, max_tokens: maxTokens, messages })).job;
  chatJob = async (id: string): Promise<ChatJob> => {
    const o = await this.request("GET", `/api/chat/${enc(id)}`);
    return { status: o.status ?? "", text: o.text ?? "", progress: o.progress ?? "", error: str(o, "error"), result: o.result ? parseResult(o.result) : null, raw: o.result ?? null };
  };
  /** Prompt AI's Story tab: the reader's own words -> the Story creator's fields. -> chat job id */
  promptStory = async (text: string, parts: number, model: string | null): Promise<string> =>
    (await this.request("POST", "/api/promptai/story", { text, parts, ...(model ? { model } : {}) })).job;
  promptAi = async (idea: string, target: string, model: string | null, mode: string): Promise<string> =>
    (await this.request("POST", "/api/promptai", { idea, target, mode, ...(model ? { model } : {}) })).job;
  log = async (): Promise<string> => (await this.request("GET", "/api/log")).log ?? "";

  events = async (since = 0, limit = 200) => {
    const o = await this.request("GET", `/api/events?since=${since}&limit=${limit}`);
    return { events: (o.events ?? []).map((e: any) => ({ id: num(e.id, 0), time: num(e.time, 0), level: e.level ?? "info", kind: e.kind ?? "", text: e.text ?? "", gpu: typeof e.gpu === "boolean" ? e.gpu : ["state", "colab", "session", "gpu"].includes(e.kind) })) as AppEvent[],
      lastId: num(o.last_id, 0) };
  };
  colabSessions = async () => parseSessions(await this.request("GET", "/api/colab/sessions", undefined, { timeoutMs: 150_000 }));
  deleteColabSession = async (key: string) => parseSessions(await this.request("DELETE", `/api/colab/sessions/${enc(key)}`, undefined, { timeoutMs: 240_000 }));
  joinColabSession = async (key: string) => parseState(await this.request("POST", `/api/colab/sessions/${enc(key)}/join`, {}, { timeoutMs: 150_000 }));
  cancelStuck = async (): Promise<number> => num((await this.request("POST", "/api/colab/cancel", {})).cancelled, 0);

  catalog = async () => parseCatalog(await this.request("GET", "/api/catalog"));
  /** Civitai's downloads and thumbs up (likes) / down per catalog name; kept a day on the server. */
  catalogStats = async (): Promise<Record<string, CivitaiStats>> => {
    const o = await this.request("GET", "/api/catalog/stats");
    const out: Record<string, CivitaiStats> = {};
    for (const [k, v] of Object.entries((o?.stats ?? {}) as Record<string, any>)) out[k] = { downloads: v?.downloads ?? null, up: v?.up ?? null, down: v?.down ?? null };
    return out;
  };
  civitai = async (url: string, o: { name?: string; weight?: number; dryRun?: boolean; category?: string; triggerWords?: string[] | null } = {}) => {
    const b: any = { url, weight: o.weight ?? 1, dry_run: !!o.dryRun };
    if (o.name?.trim()) b.name = o.name.trim();
    if (o.category) b.category = o.category;
    if (o.triggerWords) b.trigger_words = o.triggerWords;
    const r = await this.request("POST", "/api/catalog/civitai", b);
    return parseEntry(r.kind ?? "", r);
  };
  addEntry = async (kind: string, name: string, source: string, arch: string, weight: number, triggerWords: string[], family?: string, category?: string) =>
    parseEntry(kind, await this.request("POST", `/api/catalog/${kind}`, { name: name.trim(), source: source.trim(), arch, weight, trigger_words: triggerWords,
      ...(family ? { family } : {}), ...(category ? { category } : {}) }));
  updateLora = async (name: string, o: { weight?: number; triggerWords?: string[]; category?: string }) =>
    parseEntry("loras", await this.request("POST", `/api/catalog/loras/${enc(name)}`, {
      ...(o.weight != null ? { default_weight: o.weight } : {}), ...(o.category ? { category: o.category } : {}), ...(o.triggerWords ? { trigger_words: o.triggerWords } : {}) }));
  updateModel = async (name: string, category: string) => parseEntry("models", await this.request("POST", `/api/catalog/models/${enc(name)}`, { category }));
  /** family: sdxl, pony, illustrious, sd15, any, or "auto" (from Civitai's base model). */
  setFamily = async (kind: string, name: string, family: string) => parseEntry(kind, await this.request("POST", `/api/catalog/${kind}/${enc(name)}`, { family }));
  removeEntry = async (kind: string, name: string) => { await this.request("DELETE", `/api/catalog/${kind}/${enc(name)}`); };
  setDefaultModel = async (name: string) => parseCatalog(await this.request("PUT", "/api/catalog/default", { model: name }));
  addFromHf = async (repo: string, kind: string, name: string, category: string, triggerWords?: string[] | null) =>
    parseEntry(kind, await this.request("POST", "/api/catalog/hf", { repo, kind, name, category, ...(triggerWords ? { trigger_words: triggerWords } : {}) }));
  startDownloads = async (items: [string, string][]) => { await this.request("POST", "/api/downloads", { items: items.map(([kind, name]) => ({ kind, name })) }); };
  cancelDownloads = async () => { await this.request("POST", "/api/downloads/cancel", {}); };
  search = async (source: string, kind: string, q: string, cursor: string | null) => {
    const o = await this.request("GET", `/api/search?source=${enc(source)}&kind=${kind.startsWith("video") ? `loras&video=${kind.slice(5) || "all"}` : enc(kind)}&q=${enc(q)}` + (cursor ? `&cursor=${enc(cursor)}` : ""));
    return { items: (o.items ?? []).map(parseSearchItem) as SearchItem[], next: str(o, "next") };
  };
  tokens = async (): Promise<Record<string, boolean>> => this.request("GET", "/api/secrets");
  setToken = async (which: string, value: string): Promise<Record<string, boolean>> => this.request("PUT", "/api/secrets", { [`${which}_token`]: value.trim() });
  /** high_mem: a high-RAM machine; fallback: try smaller GPUs when the one asked for isn't free. */
  setGpuSettings = async (b: { high_mem?: boolean; fallback?: boolean }) => parseState(await this.request("PUT", "/api/settings", b));
  setStartWith = async (what: "pictures" | "agent") => parseState(await this.request("PUT", "/api/settings", { start_with: what }));
  unloadModel = async () => parseState(await this.request("POST", "/api/model/unload", {}));
  setAutoStop = async (minutes: number) => parseState(await this.request("PUT", "/api/settings", { auto_stop_minutes: minutes }));

  /** video: one clip per idea; seconds 2-5, or null for Prompt AI's choice. */
  startBatch = async (ideas: string[], mode: string, model: string | null, count: number, label: boolean, video = false, seconds: number | null = null) =>
    parseBatch(await this.request("POST", "/api/batch", { ideas, mode, count, label, target: video ? "video" : "image",
      ...(video && seconds ? { seconds } : {}), ...(model ? { model } : {}) }));
  /** pick: the owner's model and LoRAs (manual); none: Prompt AI picks the LoRAs that fit the idea (auto). */
  startPlan = async (idea: string, target: string, count: number, model: string | null, mode: string, pick: CxPick | null = null) =>
    parsePlan(await this.request("POST", "/api/promptai/plan", { idea, target, count, mode, ...(model ? { model } : {}),
      ...(pick ? { pick: { model: pick.model, loras: pick.loras.map((l) => ({ name: l.name, weight: l.weight, keywords: l.words })) } } : {}) }));
  plan = async (id: string) => parsePlan(await this.request("GET", `/api/promptai/plan/${enc(id)}`));
  cancelPlan = async (id: string) => parsePlan(await this.request("POST", `/api/promptai/plan/${enc(id)}/cancel`, {}));
  /** Runs finished prompts through Multi (each made count times; videos once). */
  startPromptBatch = async (prompts: PlanItem[], target: string, mode: string, count: number, label: boolean) =>
    parseBatch(await this.request("POST", "/api/batch", { prompts: prompts.map(resultJson), target, mode, count, label }));
  batches = async (): Promise<Batch[]> => ((await this.request("GET", "/api/batch")).batches ?? []).map(parseBatch);
  cancelBatch = async (id: string) => { await this.request("POST", `/api/batch/${enc(id)}/cancel`, {}); };

  rules = async () => parseRules(await this.request("GET", "/api/rules"));
  saveRules = async (lists: Record<string, string[]>, texts: Record<string, string>) => parseRules(await this.request("PUT", "/api/rules", { lists, texts }));

  startStory = async (women: string, men: string, plot: string, notes: string, length: string, model: string | null, title = "") =>
    parseStory(await this.request("POST", "/api/story", { women, men, plot, notes, length, ...(model ? { model } : {}), ...(title ? { title } : {}) }));
  stories = async (): Promise<Story[]> => ((await this.request("GET", "/api/story")).stories ?? []).map(parseStory);
  story = async (id: string) => parseStory(await this.request("GET", `/api/story/${enc(id)}`));
  continueStory = async (id: string, length: string, notes: string, model: string | null) =>
    parseStory(await this.request("POST", `/api/story/${enc(id)}/continue`, { length, notes, ...(model ? { model } : {}) }));
  patchStory = async (id: string, body: StoryPatch) => parseStory(await this.request("PATCH", `/api/story/${enc(id)}`, body));
  cancelStory = async (id: string) => { await this.request("POST", `/api/story/${enc(id)}/cancel`, {}); };
  deleteStory = async (id: string) => { await this.request("DELETE", `/api/story/${enc(id)}`); };

  /** kind: all | image | video | fav; q: words in the prompt; album: an album id, "none" (in no album), "today", "yesterday" (made then, any album) or "" (any). */
  images = async (offset = 0, limit = 100, kind = "all", q = "", album = "", sort = "new") => {
    const o = await this.request("GET", `/api/images?offset=${offset}&limit=${limit}&kind=${enc(kind)}&q=${enc(q)}${album ? `&album=${enc(album)}` : ""}${album === "today" || album === "yesterday" ? `&tz=${new Date().getTimezoneOffset()}` : ""}${sort === "best" ? "&sort=best" : ""}`);
    return { total: num(o.total, 0), images: (o.images ?? []).map(parseImage) as ImageInfo[] };
  };
  deleteImage = async (name: string) => { await this.request("DELETE", `/api/images/${enc(name)}`); };
  favorite = async (name: string, on: boolean) => { await this.request("POST", `/api/images/${enc(name)}/favorite`, { on }); };
  rateImage = async (name: string, rating: number) => { await this.request("POST", `/api/images/${enc(name)}/rating`, { rating }); };
  /** The album's pictures and clips as one zip file. */
  albumZip = async (id: string) => (await this.open("GET", `/api/albums/${enc(id)}/zip`, undefined, { timeoutMs: 900_000 })).blob();
  makeCover = async (id: string) => parseStory(await this.request("POST", `/api/story/${enc(id)}/cover`, {}));
  nextChapter = async (id: string, length: string, notes: string) =>
    parseStory(await this.request("POST", `/api/story/${enc(id)}/next`, { length, notes }));
  /** The roleplay chat (kept on this device) turned into a story by the chat model. */
  storyFromChat = async (title: string, character: { name: string; persona: string; scenario: string }, userName: string,
    messages: ChatMsg[], notes: string, model: string | null) =>
    parseStory(await this.request("POST", "/api/story/from-chat", { title, character, user_name: userName, messages, notes, ...(model ? { model } : {}) }));
  /** A better version of the story, written as a new story "1 <title>"; the original stays. */
  rewriteStory = async (id: string, notes: string) =>
    parseStory(await this.request("POST", `/api/story/${enc(id)}/rewrite`, { notes }));
  illustrate = async (id: string, count: number) => parseStory(await this.request("POST", `/api/story/${enc(id)}/illustrate`, { count }));
  castList = async (): Promise<CastMember[]> => (await this.request("GET", "/api/characters")).characters ?? [];
  saveCharacter = async (c: Partial<CastMember>): Promise<CastMember> => this.request("POST", "/api/characters", c);
  deleteCharacter = async (id: string) => this.request("DELETE", `/api/characters/${enc(id)}`);
  templates = async (): Promise<Template[]> => (await this.request("GET", "/api/templates")).templates ?? [];
  saveTemplate = async (t: Partial<Template>): Promise<Template> => this.request("POST", "/api/templates", t);
  deleteTemplate = async (id: string) => this.request("DELETE", `/api/templates/${enc(id)}`);
  presets = async (): Promise<Preset[]> => (await this.request("GET", "/api/presets")).presets ?? [];
  savePreset = async (p: Partial<Preset>): Promise<Preset> => this.request("POST", "/api/presets", p);
  deletePreset = async (id: string) => this.request("DELETE", `/api/presets/${enc(id)}`);
  workflowDraft = async (): Promise<WfDraft> => parseDraft(await this.request("GET", "/api/workflow/draft"));
  saveWorkflowDraft = async (d: WfDraft): Promise<void> => { await this.request("PUT", "/api/workflow/draft", d); };
  /** Puts sets at the end of the Workflow tab's list; returns how many. */
  addWorkflowSets = async (sets: WfImage[]): Promise<number> => (await this.request("POST", "/api/workflow/draft/sets", { sets })).added ?? 0;
  startWorkflow = async (body: unknown): Promise<WfRun> => this.request("POST", "/api/workflow", body);
  workflows = async (): Promise<WfRun[]> => (await this.request("GET", "/api/workflow")).workflows ?? [];
  savedWorkflows = async (): Promise<WfSaved[]> => ((await this.request("GET", "/api/workflow/saved")).saved ?? [])
    .map((x: any): WfSaved => ({ id: String(x.id), name: String(x.name ?? ""), updated: num(x.updated, 0), draft: parseDraft(x.draft) }));
  saveWorkflow = async (name: string, draft: WfDraft): Promise<void> => { await this.request("POST", "/api/workflow/saved", { name, draft }); };
  deleteSavedWorkflow = async (id: string): Promise<void> => { await this.request("DELETE", `/api/workflow/saved/${enc(id)}`); };
  agentChats = async (): Promise<AgentChat[]> => ((await this.request("GET", "/api/agent")).chats ?? []).map(parseAgentChat);
  agentChat = async (id: string): Promise<AgentChat> => parseAgentChat(await this.request("GET", `/api/agent/${enc(id)}`));
  agentSay = async (body: { id?: string | null; message: string; model?: string | null; mode: string; auto_gpu: boolean; length?: string; tz?: string }): Promise<AgentChat> =>
    parseAgentChat(await this.request("POST", "/api/agent", { ...body, id: body.id || undefined }));
  agentCancel = async (id: string): Promise<void> => { await this.request("POST", `/api/agent/${enc(id)}/cancel`, {}); };
  agentDelete = async (id: string): Promise<void> => { await this.request("DELETE", `/api/agent/${enc(id)}`); };
  cancelWorkflow = async (id: string): Promise<WfRun> => this.request("POST", `/api/workflow/${enc(id)}/cancel`);
  pauseWorkflow = async (id: string): Promise<WfRun> => this.request("POST", `/api/workflow/${enc(id)}/pause`);
  resumeWorkflow = async (id: string): Promise<WfRun> => this.request("POST", `/api/workflow/${enc(id)}/start`);
  rerunWorkflow = async (id: string): Promise<WfRun> => this.request("POST", `/api/workflow/${enc(id)}/rerun`);
  copyWorkflow = async (id: string): Promise<WfRun> => this.request("POST", `/api/workflow/${enc(id)}/copy`);
  deleteWorkflowSet = async (id: string, n: number): Promise<WfRun> => this.request("DELETE", `/api/workflow/${enc(id)}/sets/${n}`);
  editWorkflowSet = async (id: string, n: number, set: WfImage): Promise<WfRun> =>
    this.request("PUT", `/api/workflow/${enc(id)}/sets/${n}`, set);
  roleplayList = async (): Promise<Character[]> => ((await this.request("GET", "/api/roleplay")).roleplay ?? []).map((c: Character) =>
    ({ id: c.id, name: c.name, persona: c.persona ?? "", scenario: c.scenario ?? "", greeting: c.greeting ?? "", userName: c.userName || "You" }));
  saveRoleplay = async (c: Character): Promise<void> => { await this.request("POST", "/api/roleplay", c); };
  deleteRoleplay = async (id: string): Promise<void> => { await this.request("DELETE", `/api/roleplay/${enc(id)}`); };
  savedChats = async (): Promise<SavedChatInfo[]> => ((await this.request("GET", "/api/chats")).chats ?? []).map(parseChatInfo);
  savedChat = async (id: string): Promise<SavedChat> => {
    const o = await this.request("GET", `/api/chats/${enc(id)}`);
    const c = o.character && typeof o.character === "object" ? o.character : null;
    return { id: o.id, title: o.title ?? "Chat", mode: o.mode === "plain" ? "plain" : "roleplay", model: str(o, "model"),
      created: num(o.created, 0), updated: num(o.updated, 0), messages: (o.messages ?? []).map((m: any) => ({ role: String(m.role), content: String(m.content ?? "") })),
      character: c && { id: String(c.id || ""), name: String(c.name ?? ""), persona: String(c.persona ?? ""), scenario: String(c.scenario ?? ""), greeting: String(c.greeting ?? ""), userName: String(c.userName ?? "You") } };
  };
  saveChat = async (body: { id?: string | null; title?: string; mode: string; character?: object | null; model?: string | null; messages: ChatMsg[] }): Promise<SavedChatInfo> =>
    parseChatInfo(await this.request("POST", "/api/chats", { ...body, id: body.id || undefined }));
  importChat = async (text: string, title?: string) => parseChatInfo(await this.request("POST", "/api/chats/import", { text, ...(title ? { title } : {}) }));
  renameChat = async (id: string, title: string) => parseChatInfo(await this.request("PATCH", `/api/chats/${enc(id)}`, { title }));
  deleteSavedChat = async (id: string) => { await this.request("DELETE", `/api/chats/${enc(id)}`); };
  albums = async (): Promise<Album[]> => ((await this.request("GET", "/api/albums")).albums ?? []).map(parseAlbum);
  /** Sorts pictures into the albums of the owner's auto-album rules (days 2: today and yesterday; 0: the whole
   *  gallery) and takes them out of catch-all albums like Mix: album -> pictures added, catch-all -> taken out. */
  autoAlbums = async (days = 2): Promise<{ added: Record<string, number>; moved: Record<string, number>; checked: number; days: number }> => {
    const r = await this.request("POST", "/api/auto-albums/run", days ? { days, tz: new Date().getTimezoneOffset() } : {});
    return { added: r.added ?? {}, moved: r.moved ?? {}, checked: +(r.checked ?? 0), days };
  };
  createAlbum = async (name: string, items: string[] = []) => parseAlbum(await this.request("POST", "/api/albums", { name, items }));
  renameAlbum = async (id: string, name: string) => parseAlbum(await this.request("PATCH", `/api/albums/${enc(id)}`, { name }));
  deleteAlbum = async (id: string) => { await this.request("DELETE", `/api/albums/${enc(id)}`); };
  albumItems = async (id: string, add: string[], remove: string[] = []) =>
    parseAlbum(await this.request("POST", `/api/albums/${enc(id)}/items`, { add, remove }));
  deleteImages = async (names: string[]): Promise<{ deleted: string[]; failed: string[] }> => {
    const r = await this.request("POST", "/api/images/delete", { names });
    return { deleted: strings(r.deleted), failed: strings(r.failed) };
  };
  /** The image or video (or its thumbnail) as a Blob: <img> can't send the key, so pictures are fetched. */
  imageBlob = async (name: string, thumb: boolean) => (await this.open("GET", `/api/images/${enc(name)}${thumb ? "/thumb" : ""}`, undefined, { timeoutMs: 180_000 })).blob();
}

/** Workflow: story ideas, then picture sets (album, model, LoRAs, how many, shape, what they show). */
/** keywords: the LoRA keywords to put in every prompt of the set (empty: Prompt AI picks). */
export interface WfImage { album: string; model: string; loras: { name: string; weight: number; keywords?: string[] }[]; count: number; shape: string; prompt: string;
  /** image: pictures; video: clips (seconds long). */
  kind: "image" | "video"; seconds: number;
  /** A finished prompt (from Prompt AI → Complex): each picture is made from it as it is, not rewritten. */
  exact?: boolean; negative?: string }
export interface WfDraft { stories: string; images: WfImage[]; stories_on: boolean; images_on: boolean; auto_gpu: boolean;
  /** After each story: make its cover / its pictures. */
  story_cover: boolean; story_pictures: boolean }
export interface WfStep { status: string; error: string | null }
export interface WfRun {
  id: string; created: number; status: string; step: string; error: string | null; auto_gpu: boolean;
  /** For a run set for later: when it starts (seconds since 1970). */
  at: number | null;
  stories: (WfStep & { text: string; title: string | null; story_id: string | null; extras: string | null })[];
  images: (WfStep & WfImage & { done: number; album_id: string | null })[];
}
export interface WfSaved { id: string; name: string; updated: number; draft: WfDraft }
const parseDraft = (o: any): WfDraft => ({
  stories: typeof o?.stories === "string" ? o.stories : "", stories_on: o?.stories_on !== false, images_on: o?.images_on !== false,
  auto_gpu: o?.auto_gpu !== false, story_cover: o?.story_cover === true, story_pictures: o?.story_pictures === true,
  images: (Array.isArray(o?.images) ? o.images : []).filter((x: any) => x && typeof x === "object").map((x: any): WfImage => ({
    album: String(x.album ?? ""), model: String(x.model ?? ""), count: Math.max(1, Math.min(50, +x.count || 1)),
    shape: ["portrait", "landscape", "square"].includes(x.shape) ? x.shape : "portrait", prompt: String(x.prompt ?? ""),
    kind: x.kind === "video" ? "video" : "image", seconds: Math.max(2, Math.min(5, +x.seconds || 3)),
    loras: (Array.isArray(x.loras) ? x.loras : []).map((l: any) => ({ name: String(l?.name ?? ""), weight: +l?.weight || 0.8, keywords: strings(l?.keywords) })).filter((l: any) => l.name),
    ...(x.exact ? { exact: true, negative: String(x.negative ?? "") } : {}),
  })),
});

/** The Agent tab: a chat with the owner's chat model, which works the app with tools (steps). */
export interface AgentStep { action: string; message: string; ok: boolean; result: string }
export interface AgentMsg { role: "user" | "assistant"; content: string; steps: AgentStep[]; time: number }
export interface AgentChat { id: string; title: string; updated: number; model: string | null; status: string; progress: string; error: string | null; messages: AgentMsg[] }
const parseAgentChat = (o: any): AgentChat => ({
  id: String(o.id), title: o.title ?? "Chat", updated: num(o.updated, 0), model: str(o, "model"), status: o.status ?? "idle",
  progress: o.progress ?? "", error: str(o, "error"),
  messages: (Array.isArray(o.messages) ? o.messages : []).map((m: any): AgentMsg => ({
    role: m.role === "user" ? "user" : "assistant", content: String(m.content ?? ""), time: num(m.time, 0),
    steps: (Array.isArray(m.steps) ? m.steps : []).map((x: any): AgentStep => ({ action: String(x.action ?? ""), message: String(x.message ?? ""),
      ok: x.ok !== false, result: String(x.result ?? "") })),
  })),
});

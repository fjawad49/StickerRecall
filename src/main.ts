import { env } from "@huggingface/transformers";
import { ExactLabelMatcher } from "./matching/exact";
import { Embedder } from "./matching/embedder";
import { FeedbackStore } from "./matching/feedback";
import { SemanticMatcher } from "./matching/semantic";
import type { Matcher, Sticker, Suggestion } from "./matching/types";
import { imageToDataUrl, loadStickers, requestExpansions, resetStickers, saveStickers } from "./stickerStore";

// In the browser, fetch the model from the Hugging Face hub (then cached by the browser).
env.allowLocalModels = false;

type Mode = "browse" | "exact" | "semantic";

// min similarity to show a suggestion (picked from the eval results)
const SEMANTIC_THRESHOLD = 0.47;
const MAX_SUGGESTIONS = 3;
const DEBOUNCE_MS = 120;

// ---------------------------------------------------------------- state
const $ = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const ui = {
  status: $("status"),
  debug: $<HTMLInputElement>("debug"),
  messages: $("messages"),
  suggestions: $("suggestions"),
  suggestionList: $("suggestion-list"),
  panel: $("panel"),
  grid: $("grid"),
  composer: $<HTMLFormElement>("composer"),
  input: $<HTMLInputElement>("input"),
  toast: $("toast"),
  editor: $("editor"),
  editorList: $("editor-list"),
};

let stickers: Sticker[] = loadStickers();
const embedder = new Embedder();
const feedback = new FeedbackStore({
  get: (k) => localStorage.getItem(k),
  set: (k, v) => localStorage.setItem(k, v),
});
let exact: ExactLabelMatcher;
let semantic: SemanticMatcher;
let mode: Mode = (new URLSearchParams(location.search).get("mode") as Mode) ?? (localStorage.getItem("stickerrecall.mode") as Mode) ?? "semantic";
let shown: Suggestion[] = [];
let dismissedForThisMessage = false;
let requestSeq = 0;
let modelState: "loading" | "ready" | "error" = "loading";
// per-sticker message about getting its "other ways to say it" (shown in My stickers)
const variantStatus = new Map<string, string>();

function buildMatchers(): void {
  exact = new ExactLabelMatcher(stickers);
  semantic = new SemanticMatcher(stickers, embedder, {
    useExpansions: true,
    useLexicon: true,
    useNegatives: true, // hide a sticker when the message is closer to one of its "not this" phrases
    threshold: SEMANTIC_THRESHOLD,
    feedback,
    name: "stickerrecall",
  });
  ui.status.textContent = "Loading on-device model…";
  ui.status.classList.remove("ready");
  modelState = "loading";
  const t0 = performance.now();
  semantic
    .index()
    .then(() => {
      ui.status.textContent = `On-device model ready (${((performance.now() - t0) / 1000).toFixed(1)} s)`;
      ui.status.classList.add("ready");
      modelState = "ready";
      refreshSuggestions();
    })
    .catch((err) => {
      ui.status.textContent = `Model failed to load: ${err.message}`;
      modelState = "error";
      refreshSuggestions();
    });
}

// ---------------------------------------------------------------- rendering helpers
// image files that don't exist, so we don't keep requesting them
const missingImages = new Set<string>();

// sticker = image (public/stickers/<id>.png or .jpg) if it exists, otherwise the emoji
function stickerEl(s: Sticker): HTMLElement {
  const el = document.createElement("div");
  el.className = "sticker";
  el.title = s.labels.join(", ");

  const emoji = document.createElement("span");
  emoji.className = "emoji";
  emoji.textContent = s.emoji;

  const candidates = (s.image ? [s.image] : [`/stickers/${s.id}.png`, `/stickers/${s.id}.jpg`]).filter(
    (src) => !missingImages.has(src),
  );
  if (!candidates.length) {
    el.append(emoji);
  } else {
    const img = document.createElement("img");
    img.className = "art";
    img.alt = s.caption;
    img.src = candidates.shift()!;
    img.onerror = () => {
      missingImages.add(img.getAttribute("src")!);
      const next = candidates.shift();
      if (next) img.src = next; // try the next file type
      else img.replaceWith(emoji);
    };
    el.append(img);
  }
  return el;
}

function addMessage(dir: "in" | "out", content: string | Sticker, who?: string): HTMLElement {
  const msg = document.createElement("div");
  msg.className = `msg ${dir}`;
  if (who) {
    const w = document.createElement("div");
    w.className = "who";
    w.textContent = who;
    msg.append(w);
  }
  if (typeof content === "string") {
    const b = document.createElement("div");
    b.className = "bubble";
    b.textContent = content;
    msg.append(b);
  } else {
    msg.append(stickerEl(content));
  }
  ui.messages.append(msg);
  ui.messages.scrollTop = ui.messages.scrollHeight;
  return msg;
}

let toastTimer = 0;
function showToast(text: string, action?: { label: string; run: () => void }): void {
  ui.toast.replaceChildren(document.createTextNode(text));
  if (action) {
    const b = document.createElement("button");
    b.textContent = action.label;
    b.onclick = () => {
      action.run();
      ui.toast.classList.add("hidden");
    };
    ui.toast.append(b);
  }
  ui.toast.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => ui.toast.classList.add("hidden"), 6000);
}

// ---------------------------------------------------------------- suggestions
function activeMatcher(): Matcher | null {
  return mode === "exact" ? exact : mode === "semantic" ? semantic : null;
}

let debounceTimer = 0;
function scheduleSuggestions(): void {
  clearTimeout(debounceTimer);
  debounceTimer = window.setTimeout(refreshSuggestions, DEBOUNCE_MS);
}

async function refreshSuggestions(): Promise<void> {
  const matcher = activeMatcher();
  const text = ui.input.value;
  const seq = ++requestSeq;
  if (!matcher || !text.trim()) return renderSuggestions([]);
  // tell the user why nothing shows up, inside the chat (not just in the researcher bar)
  if (dismissedForThisMessage) {
    return renderNote("Suggestions hidden for this message", { label: "Show", run: undoDismiss });
  }
  if (mode === "semantic" && modelState === "loading") return renderNote("Getting sticker suggestions ready…");
  if (mode === "semantic" && modelState === "error") return renderNote("Sticker suggestions aren't available right now (the model didn't load)");
  const results = await matcher.rank(text, MAX_SUGGESTIONS);
  if (seq === requestSeq) renderSuggestions(results); // ignore stale results from earlier keystrokes
}

// a short message in the suggestion strip instead of stickers
function renderNote(text: string, action?: { label: string; run: () => void }): void {
  shown = [];
  const note = document.createElement("span");
  note.className = "note";
  note.textContent = text;
  const items: HTMLElement[] = [note];
  if (action) {
    const b = document.createElement("button");
    b.className = "note-action";
    b.textContent = action.label;
    b.onclick = action.run;
    items.push(b);
  }
  ui.suggestionList.replaceChildren(...items);
  $("dismiss").classList.add("hidden");
  ui.suggestions.classList.remove("hidden");
}

function renderSuggestions(results: Suggestion[]): void {
  shown = results;
  $("dismiss").classList.remove("hidden");
  ui.suggestionList.replaceChildren(
    ...results.map((r) => {
      const b = document.createElement("button");
      b.className = "suggestion";
      b.setAttribute("aria-label", `Send sticker: ${r.sticker.caption}`);
      b.append(stickerEl(r.sticker));
      if (ui.debug.checked) {
        const why = document.createElement("div");
        why.className = "why";
        why.textContent = `${r.score.toFixed(2)} · ${r.matchedPhrase}`;
        b.append(why);
      }
      b.onclick = () => insertSuggested(r.sticker);
      return b;
    }),
  );
  ui.suggestions.classList.toggle("hidden", results.length === 0);
}

// tapping a suggestion sends the sticker instead of the text (you can undo, which also undoes the learning)
function insertSuggested(sticker: Sticker): void {
  const typed = ui.input.value;
  const msg = addMessage("out", sticker);
  const before = feedback.snapshot();
  let learned: string | null = null;
  if (mode === "semantic") {
    learned = feedback.recordInsert(sticker.id, typed);
    if (learned) void semantic.addPhrase(sticker.id, learned);
  }
  clearComposer();
  showToast("Sticker sent", {
    label: "Undo",
    run: () => {
      msg.remove();
      feedback.restore(before);
      if (learned) semantic.removePhrase(sticker.id, learned);
      ui.input.value = typed;
      ui.input.focus();
      scheduleSuggestions();
    },
  });
}

// ✕ hides suggestions for this message and gives the shown stickers a small penalty (undoable)
let beforeDismiss: ReturnType<typeof feedback.snapshot> | null = null;
function dismissSuggestions(): void {
  beforeDismiss = feedback.snapshot();
  if (mode === "semantic") feedback.recordDismiss(shown.map((s) => s.sticker.id));
  dismissedForThisMessage = true;
  refreshSuggestions(); // shows "Suggestions hidden for this message · Show"
  ui.input.focus();
}

function undoDismiss(): void {
  if (beforeDismiss) feedback.restore(beforeDismiss);
  beforeDismiss = null;
  dismissedForThisMessage = false;
  refreshSuggestions();
  ui.input.focus();
}

function clearComposer(): void {
  ui.input.value = "";
  dismissedForThisMessage = false;
  renderSuggestions([]);
}

// ---------------------------------------------------------------- browse panel
function renderGrid(): void {
  // + tile first (add a sticker), like the Android keyboard
  const add = document.createElement("button");
  add.className = "add-tile";
  add.setAttribute("aria-label", "Add a sticker");
  add.textContent = "+";
  add.onclick = () => {
    ui.panel.classList.add("hidden");
    openEditor();
    openAddForm();
  };
  ui.grid.replaceChildren(
    add,
    ...stickers.map((s) => {
      const b = document.createElement("button");
      b.setAttribute("aria-label", `Send sticker: ${s.caption}`);
      b.append(stickerEl(s));
      b.onclick = () => {
        const msg = addMessage("out", s);
        ui.panel.classList.add("hidden");
        // same Undo as sending from a suggestion
        showToast("Sticker sent", { label: "Undo", run: () => msg.remove() });
      };
      return b;
    }),
  );
}

// ---------------------------------------------------------------- label editor
function renderEditor(): void {
  ui.editorList.replaceChildren(
    ...stickers.map((s) => {
      const row = document.createElement("div");
      row.className = "editor-row";
      row.innerHTML = `
        <div class="preview"></div>
        <div>
          <label>My words for this sticker (comma-separated)<input class="labels" /></label>
          <label>What it means to me (optional)<input class="meaning" /></label>
          <div class="meta"><span class="count"></span><button class="regen"></button></div>
          <div class="row-status"></div>
        </div>`;
      // stickers you added yourself can be deleted
      if (s.id.startsWith("custom-")) {
        const del = document.createElement("button");
        del.className = "delete";
        del.textContent = "Delete";
        del.onclick = () => {
          if (!confirm("Delete this sticker?")) return;
          stickers = stickers.filter((x) => x.id !== s.id);
          saveStickers(stickers);
          renderEditor();
        };
        row.querySelector(".meta")!.append(del);
      }
      row.querySelector(".preview")!.append(stickerEl(s));
      const labels = row.querySelector<HTMLInputElement>(".labels")!;
      const meaning = row.querySelector<HTMLInputElement>(".meaning")!;
      const count = row.querySelector<HTMLElement>(".count")!;
      const regen = row.querySelector<HTMLButtonElement>(".regen")!;
      const rowStatus = row.querySelector<HTMLElement>(".row-status")!;
      labels.value = s.labels.join(", ");
      meaning.value = s.meaning;
      const learnedCount = feedback.learnedPhrases(s.id).length;
      count.textContent = countText(s, learnedCount);
      regen.textContent = s.expansions.length ? "Update ways to say it" : "Get more ways to say it";
      const busy = variantStatus.get(s.id) === UPDATING;
      regen.disabled = busy;
      rowStatus.textContent = variantStatus.get(s.id) ?? (s.expansions.length ? "" : ONLY_OWN_WORDS);

      // saving an edit: the old "ways to say it" described the old words, so get new ones right away
      const commit = () => {
        const next = labels.value.split(",").map((l) => l.trim()).filter(Boolean);
        if (!next.length) return (labels.value = s.labels.join(", "));
        const changed = next.join("|") !== s.labels.join("|") || meaning.value.trim() !== s.meaning;
        if (!changed) return;
        s.labels = next;
        s.caption = next[0];
        s.meaning = meaning.value.trim();
        saveStickers(stickers);
        buildMatchers(); // the new words count right away
        void getVariants(s); // keeps the old ones until the new ones arrive
      };
      labels.onchange = commit;
      meaning.onchange = commit;
      regen.onclick = () => void getVariants(s);
      return row;
    }),
  );
}

const UPDATING = "Getting other ways to say it…";
const ONLY_OWN_WORDS = "Only matches your own words for now. Tap \"Get more ways to say it\" so it also matches slang and paraphrases.";

function countText(s: Sticker, learnedCount: number): string {
  return `${s.expansions.length} other ways to say it · ${learnedCount} learned from your taps`;
}

// asks Claude (through the dev server) for new "ways to say it"; says clearly what happened if it fails
async function getVariants(s: Sticker): Promise<void> {
  variantStatus.set(s.id, UPDATING);
  if (!ui.editor.classList.contains("hidden")) renderEditor();
  try {
    ({ expansions: s.expansions, negatives: s.negatives } = await requestExpansions(s.labels, s.meaning));
    saveStickers(stickers);
    variantStatus.set(s.id, `Updated: ${s.expansions.length} other ways to say it. Suggestions use them right away.`);
    buildMatchers(); // apply now, not only when My stickers is closed
  } catch (err) {
    console.error(err);
    const why = String((err as Error).message ?? err).includes("API key") ? "no Claude API key is set on the laptop" : "the laptop server isn't reachable or Claude didn't answer";
    variantStatus.set(
      s.id,
      `Couldn't get other ways to say it (${why}). ${s.expansions.length ? "It keeps its previous ones." : "It only matches your own words for now."} Tap the button to try again.`,
    );
  }
  if (!ui.editor.classList.contains("hidden")) renderEditor();
}

// ---------------------------------------------------------------- add sticker
const addForm = $<HTMLFormElement>("add-form");
const addImage = $<HTMLInputElement>("add-image");
const addPreview = $("add-preview");
const addLabels = $<HTMLInputElement>("add-labels");
const addMeaning = $<HTMLInputElement>("add-meaning");
const addStatus = $("add-status");
let addImageData = "";

function resetAddForm(): void {
  addForm.reset();
  addImageData = "";
  addPreview.innerHTML = "＋<br />image";
  addStatus.textContent = "";
}

$("add-toggle").onclick = () => {
  resetAddForm();
  addForm.classList.toggle("hidden");
  if (!addForm.classList.contains("hidden")) addLabels.focus();
};
$("add-cancel").onclick = () => addForm.classList.add("hidden");

addImage.onchange = async () => {
  const file = addImage.files?.[0];
  if (!file) return;
  try {
    addImageData = await imageToDataUrl(file);
    const img = document.createElement("img");
    img.src = addImageData;
    addPreview.replaceChildren(img);
  } catch {
    addStatus.textContent = "Couldn't read that image";
  }
};

addForm.onsubmit = async (e) => {
  e.preventDefault();
  const labels = addLabels.value.split(",").map((l) => l.trim()).filter(Boolean);
  if (!addImageData) return (addStatus.textContent = "Pick an image first");
  if (!labels.length) return (addStatus.textContent = "Add at least one label");

  const sticker: Sticker = {
    id: `custom-${Date.now()}`,
    emoji: "🖼️",
    caption: labels[0],
    labels,
    meaning: addMeaning.value.trim(),
    expansions: [],
    negatives: [],
    image: addImageData,
  };
  stickers.unshift(sticker); // show it at the top
  if (!saveStickers(stickers)) {
    stickers.shift();
    return (addStatus.textContent = "Browser storage is full, delete a sticker first");
  }

  // get "other ways to say it" in the background (works without them too, just less smart);
  // the sticker's row says what's happening and if it failed
  addForm.classList.add("hidden");
  renderGrid();
  buildMatchers(); // usable with your own words right away
  await getVariants(sticker);
};

function openEditor(): void {
  renderEditor();
  ui.editor.classList.remove("hidden");
}

function openAddForm(): void {
  resetAddForm();
  addForm.classList.remove("hidden");
  addLabels.value = ui.input.value.trim().slice(0, 60); // what you were typing, like the Android ＋
  addLabels.focus();
}

function closeEditor(): void {
  ui.editor.classList.add("hidden");
  addForm.classList.add("hidden");
  renderGrid();
  buildMatchers(); // re-index with the edited labels
}

// ---------------------------------------------------------------- mode switch
function setMode(next: Mode): void {
  mode = next;
  localStorage.setItem("stickerrecall.mode", mode);
  document.querySelectorAll<HTMLButtonElement>(".segmented button").forEach((b) => {
    b.classList.toggle("active", b.dataset.mode === mode);
    b.setAttribute("aria-checked", String(b.dataset.mode === mode));
  });
  dismissedForThisMessage = false;
  refreshSuggestions();
}

// ---------------------------------------------------------------- wiring
document.querySelectorAll<HTMLButtonElement>(".segmented button").forEach((b) => (b.onclick = () => setMode(b.dataset.mode as Mode)));
ui.debug.onchange = () => refreshSuggestions();
ui.input.addEventListener("input", () => {
  if (!ui.input.value.trim()) dismissedForThisMessage = false;
  scheduleSuggestions();
});
ui.composer.onsubmit = (e) => {
  e.preventDefault();
  const text = ui.input.value.trim();
  if (!text) return;
  addMessage("out", text);
  clearComposer();
};
$("dismiss").onclick = dismissSuggestions;
$("toggle-panel").onclick = () => ui.panel.classList.toggle("hidden");
$("open-editor").onclick = openEditor;
$("close-editor").onclick = closeEditor;
$("reset").onclick = () => {
  if (!confirm("Reset sticker labels and everything StickerRecall has learned?")) return;
  stickers = resetStickers();
  feedback.reset();
  renderEditor();
};

// Seed the conversation so it looks like a real group chat.
addMessage("in", "guys the CSE exam got moved to tomorrow morning 😳", "Maya");
addMessage("in", "WAIT what. I haven't started studying", "Jordan");
addMessage("in", "also did anyone see Sam's haircut 💀", "Maya");

setMode(mode);
renderGrid();
buildMatchers();

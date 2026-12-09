export interface Sticker {
  id: string;
  emoji: string; // shown if there's no image for this sticker
  caption: string;
  image?: string; // optional image path; by default the app tries public/stickers/<id>.png
  labels: string[]; // the user's own words for the sticker
  meaning: string; // optional short meaning typed by the user
  expansions: string[]; // slang/paraphrase variants from Claude (scripts/expand-labels.ts)
  negatives?: string[]; // everyday messages that share the label's words but mean something else (scripts/generate-negatives.ts)
}

export interface Suggestion {
  sticker: Sticker;
  score: number; // similarity (+ feedback boost). exact matcher always gives 1
  matchedPhrase: string; // which phrase matched best (shown with "Match details")
}

// every method (exact, semantic, LLM) uses this so the app and eval can treat them the same
export interface Matcher {
  readonly name: string;
  rank(text: string, k?: number): Promise<Suggestion[]>;
}

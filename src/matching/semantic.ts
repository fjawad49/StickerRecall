import type { Embedder } from "./embedder";
import type { FeedbackStore } from "./feedback";
import { augmentWithSlang } from "./lexicon";
import { cosine, queryParts } from "./text";
import type { Matcher, Sticker, Suggestion } from "./types";

export interface SemanticOptions {
  useExpansions: boolean; // also use the Claude slang variants (and the meaning), not just labels
  useMeaning?: boolean; // use the user-typed meaning (defaults to the same as useExpansions)
  useLexicon: boolean; // run the slang dictionary on the text
  useNegatives?: boolean; // hide a sticker when the message is closer to one of its negative variants
  threshold: number; // min similarity to show a sticker
  feedback?: FeedbackStore;
  name?: string;
}

interface Phrase {
  stickerIndex: number;
  text: string;
  vec: Float32Array;
  negative?: boolean; // "not this" phrase (e.g. "i cooked dinner" for "you're cooked")
}

// Main StickerRecall matcher.
// Embeds the message and every phrase of every sticker. A sticker's score = similarity of its
// best matching phrase + the feedback boost.
export class SemanticMatcher implements Matcher {
  readonly name: string;
  private phrases: Phrase[] = [];
  private ready: Promise<void> | null = null;

  constructor(
    private readonly stickers: Sticker[],
    private readonly embedder: Embedder,
    private readonly opts: SemanticOptions,
  ) {
    this.name =
      opts.name ??
      [
        "semantic",
        opts.useMeaning && !opts.useExpansions && "meaning",
        opts.useExpansions && "expansions",
        opts.useLexicon && "lexicon",
        opts.useNegatives && "negatives",
        opts.feedback && "feedback",
      ]
        .filter(Boolean)
        .join("+");
  }

  // all the phrases we compare against for one sticker
  phrasesFor(sticker: Sticker): string[] {
    const list = [...sticker.labels];
    if ((this.opts.useMeaning ?? this.opts.useExpansions) && sticker.meaning) list.push(sticker.meaning);
    if (this.opts.useExpansions) list.push(...sticker.expansions);
    if (this.opts.feedback) list.push(...this.opts.feedback.learnedPhrases(sticker.id));
    return [...new Set(list.map((p) => p.trim()).filter(Boolean))];
  }

  // embed every sticker phrase once (runs on the first rank() call)
  index(): Promise<void> {
    this.ready ??= (async () => {
      const entries: { stickerIndex: number; text: string; negative?: boolean }[] = this.stickers.flatMap((s, stickerIndex) => [
        ...this.phrasesFor(s).map((text) => ({ stickerIndex, text })),
        ...(this.opts.useNegatives ? (s.negatives ?? []).map((text) => ({ stickerIndex, text, negative: true })) : []),
      ]);
      const vecs = await this.embedder.embed(entries.map((e) => this.prepPhrase(e.text)));
      this.phrases = entries.map((e, i) => ({ ...e, vec: vecs[i] }));
    })();
    return this.ready;
  }

  // add a learned phrase without redoing everything
  async addPhrase(stickerId: string, text: string): Promise<void> {
    await this.index();
    const stickerIndex = this.stickers.findIndex((s) => s.id === stickerId);
    if (stickerIndex < 0) return;
    const [vec] = await this.embedder.embed([this.prepPhrase(text)]);
    this.phrases.push({ stickerIndex, text, vec });
  }

  // undo addPhrase (e.g. the user undid sending a sticker): removes the last copy of that phrase
  removePhrase(stickerId: string, text: string): void {
    const stickerIndex = this.stickers.findIndex((s) => s.id === stickerId);
    for (let i = this.phrases.length - 1; i >= 0; i--) {
      const p = this.phrases[i];
      if (p.stickerIndex === stickerIndex && !p.negative && p.text === text) {
        this.phrases.splice(i, 1);
        return;
      }
    }
  }

  async rank(text: string, k = 3): Promise<Suggestion[]> {
    const parts = queryParts(text);
    if (!parts.length) return [];
    await this.index();

    const queries = parts.map((p) => (this.opts.useLexicon ? augmentWithSlang(p) : p));
    const qvecs = await this.embedder.embed(queries);

    // best phrase for each sticker (and best negative phrase, if negatives are used)
    const best = new Map<number, { score: number; phrase: string }>();
    const bestNegative = new Map<number, number>();
    for (const q of qvecs) {
      for (const p of this.phrases) {
        const s = cosine(q, p.vec);
        if (p.negative) {
          if (s > (bestNegative.get(p.stickerIndex) ?? -1)) bestNegative.set(p.stickerIndex, s);
          continue;
        }
        const cur = best.get(p.stickerIndex);
        if (!cur || s > cur.score) best.set(p.stickerIndex, { score: s, phrase: p.text });
      }
    }

    const results: Suggestion[] = [];
    for (const [i, { score, phrase }] of best) {
      if (score < this.opts.threshold) continue; // check threshold before adding the boost
      if ((bestNegative.get(i) ?? -1) > score) continue; // the message is closer to a "not this" phrase
      const sticker = this.stickers[i];
      const bias = this.opts.feedback?.bias(sticker.id) ?? 0;
      results.push({ sticker, score: score + bias, matchedPhrase: phrase });
    }
    return results.sort((a, b) => b.score - a.score).slice(0, k);
  }

  // sticker phrases go through the slang dictionary too so both sides match
  private prepPhrase(text: string): string {
    return this.opts.useLexicon ? augmentWithSlang(text) : text;
  }
}

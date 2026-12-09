// Feedback / learning:
// - tap a suggestion -> that sticker gets a small boost, and what you typed gets saved as a new
//   phrase for it (so it learns how you personally talk)
// - dismiss -> the shown stickers get a small penalty
// The boost/penalty is capped so it can only nudge the ranking.
export interface FeedbackState {
  bias: Record<string, number>;
  learnedPhrases: Record<string, string[]>;
}

export interface KeyValueStore {
  get(key: string): string | null;
  set(key: string, value: string): void;
}

export const INSERT_BOOST = 0.03;
export const DISMISS_PENALTY = 0.02;
export const MAX_BIAS = 0.12;
export const MAX_LEARNED_PER_STICKER = 10;

const clamp = (x: number) => Math.max(-MAX_BIAS, Math.min(MAX_BIAS, x));

export class FeedbackStore {
  private state: FeedbackState = { bias: {}, learnedPhrases: {} };

  constructor(private readonly store?: KeyValueStore, private readonly key = "stickerrecall.feedback") {
    const saved = store?.get(key);
    if (saved) {
      try {
        this.state = { bias: {}, learnedPhrases: {}, ...JSON.parse(saved) };
      } catch {
        /* corrupt state: start fresh */
      }
    }
  }

  bias(stickerId: string): number {
    return this.state.bias[stickerId] ?? 0;
  }

  learnedPhrases(stickerId: string): string[] {
    return this.state.learnedPhrases[stickerId] ?? [];
  }

  // returns the new phrase so the matcher can add it
  recordInsert(stickerId: string, typedText: string): string | null {
    this.state.bias[stickerId] = clamp(this.bias(stickerId) + INSERT_BOOST);
    const phrase = typedText.trim();
    let learned: string | null = null;
    if (phrase) {
      const list = this.learnedPhrases(stickerId).filter((p) => p.toLowerCase() !== phrase.toLowerCase());
      list.push(phrase);
      this.state.learnedPhrases[stickerId] = list.slice(-MAX_LEARNED_PER_STICKER);
      learned = phrase;
    }
    this.save();
    return learned;
  }

  recordDismiss(stickerIds: string[]): void {
    for (const id of stickerIds) this.state.bias[id] = clamp(this.bias(id) - DISMISS_PENALTY);
    this.save();
  }

  // copy of the current state, so a tap or dismiss can be undone
  snapshot(): FeedbackState {
    return structuredClone(this.state);
  }

  restore(state: FeedbackState): void {
    this.state = structuredClone(state);
    this.save();
  }

  reset(): void {
    this.state = { bias: {}, learnedPhrases: {} };
    this.save();
  }

  private save(): void {
    this.store?.set(this.key, JSON.stringify(this.state));
  }
}

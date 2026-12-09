import { containsPhrase, normalize } from "./text";
import type { Matcher, Sticker, Suggestion } from "./types";

// Baseline: only suggest a sticker if the message contains its label word-for-word
// (like normal keyword sticker search)
export class ExactLabelMatcher implements Matcher {
  readonly name = "exact-label";

  constructor(private readonly stickers: Sticker[]) {}

  async rank(text: string, k = 3): Promise<Suggestion[]> {
    const t = normalize(text);
    const hits: Suggestion[] = [];
    for (const sticker of this.stickers) {
      // Prefer the longest matching label: it is the most specific match.
      const matched = sticker.labels
        .map(normalize)
        .filter((label) => containsPhrase(t, label))
        .sort((a, b) => b.length - a.length)[0];
      if (matched) hits.push({ sticker, score: 1, matchedPhrase: matched });
    }
    return hits.sort((a, b) => b.matchedPhrase.length - a.matchedPhrase.length).slice(0, k);
  }
}

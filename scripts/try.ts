// quick test from the terminal: npm run try -- "it's over for you"
import { ExactLabelMatcher } from "../src/matching/exact";
import { Embedder } from "../src/matching/embedder";
import { SemanticMatcher } from "../src/matching/semantic";
import type { Sticker, Suggestion } from "../src/matching/types";
import { loadStickers } from "./lib";

const stickers: Sticker[] = loadStickers();
const embedder = new Embedder();
const matchers = [
  new ExactLabelMatcher(stickers),
  new SemanticMatcher(stickers, embedder, { useExpansions: false, useLexicon: false, threshold: 0 }),
  new SemanticMatcher(stickers, embedder, { useExpansions: true, useLexicon: true, threshold: 0 }),
];

const queries = process.argv.slice(2);
if (!queries.length) {
  console.error('Usage: npm run try -- "some message" ["another message" ...]');
  process.exit(1);
}

const fmt = (r: Suggestion[]) =>
  r.map((s) => `${s.sticker.emoji} ${s.sticker.id} ${s.score.toFixed(2)} [${s.matchedPhrase}]`).join("  |  ") || "(none)";

const t0 = performance.now();
for (const q of queries) {
  console.log(`\n"${q}"`);
  for (const m of matchers) console.log(`  ${m.name.padEnd(28)} ${fmt(await m.rank(q))}`);
}
console.log(`\n${(performance.now() - t0).toFixed(0)} ms total (includes model load on first run)`);

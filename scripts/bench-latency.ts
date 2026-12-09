// Real per-message time for StickerRecall: embed the typed message + compare with every sticker phrase.
// (eval-offline caches embeddings across methods, so its latency column is mostly the matching step.)
// npm run bench
import { Embedder } from "../src/matching/embedder";
import { SemanticMatcher } from "../src/matching/semantic";
import { loadStickers } from "./lib";

const testset: { text: string }[] = (await import("../eval/testset.json", { with: { type: "json" } })).default;
const stickers = loadStickers();
const embedder = new Embedder();
const matcher = new SemanticMatcher(stickers, embedder, { useExpansions: true, useLexicon: true, useNegatives: true, threshold: 0.47 });

await matcher.rank("warm up"); // loads the model and embeds all sticker phrases once

const times: number[] = [];
for (const { text } of testset) {
  (embedder as unknown as { cache: Map<string, unknown> }).cache.clear(); // force a fresh embedding of the message
  await matcher.index();
  const t0 = performance.now();
  await matcher.rank(text);
  times.push(performance.now() - t0);
}
times.sort((a, b) => a - b);
const pct = (p: number) => times[Math.floor((times.length - 1) * p)].toFixed(1);
console.log(`${times.length} messages: median ${pct(0.5)} ms, 90th pct ${pct(0.9)} ms, max ${pct(1)} ms`);

// Exports everything the Android keyboard needs into android/app/src/main/assets/:
//   model.onnx      the same all-MiniLM-L6-v2 model the web app and eval use (fp32)
//   vocab.txt       the model's tokenizer vocabulary (one token per line, line number = id)
//   stickers.json   sticker ids, emoji, captions, labels, meanings, Claude variants, negatives (shown in My stickers)
//   lexicon.json    our hand-written slang dictionary (src/matching/lexicon.ts)
//   phrases.json    every sticker phrase (labels + meaning + Claude variants) and negative variants (negative: true)
//   phrases.bin     their embedding vectors (float32, little-endian, 384 per phrase)
//   selftest.json   a few messages with the vectors/results Node computes, to check the phone matches
//   stickers/*.png  the meme cutouts from public/stickers/
//
//   npm run export-android
import fs from "node:fs";
import path from "node:path";
import { Embedder } from "../src/matching/embedder";
import { SLANG, augmentWithSlang } from "../src/matching/lexicon";
import { SemanticMatcher } from "../src/matching/semantic";
import { loadStickers, ROOT } from "./lib";

const ASSETS = path.join(ROOT, "android", "app", "src", "main", "assets");
const MODEL_DIR = path.join(ROOT, "node_modules", "@huggingface", "transformers", ".cache", "Xenova", "all-MiniLM-L6-v2");
const THRESHOLD = 0.47; // same as the web app (src/main.ts)

fs.mkdirSync(path.join(ASSETS, "stickers"), { recursive: true });
const stickers = loadStickers();
const embedder = new Embedder();
const matcher = new SemanticMatcher(stickers, embedder, { useExpansions: true, useLexicon: true, useNegatives: true, threshold: THRESHOLD });

// model + vocab (load once so transformers.js downloads the files if they're missing)
await embedder.load();
fs.copyFileSync(path.join(MODEL_DIR, "onnx", "model.onnx"), path.join(ASSETS, "model.onnx"));
const tokenizer = JSON.parse(fs.readFileSync(path.join(MODEL_DIR, "tokenizer.json"), "utf8"));
const vocab: string[] = [];
for (const [token, id] of Object.entries(tokenizer.model.vocab as Record<string, number>)) vocab[id] = token;
fs.writeFileSync(path.join(ASSETS, "vocab.txt"), vocab.join("\n") + "\n");

// stickers + lexicon
fs.writeFileSync(
  path.join(ASSETS, "stickers.json"),
  JSON.stringify(stickers.map(({ id, emoji, caption, labels, meaning, expansions, negatives }) => ({ id, emoji, caption, labels, meaning, expansions, negatives: negatives ?? [] })), null, 1),
);
fs.writeFileSync(path.join(ASSETS, "lexicon.json"), JSON.stringify(SLANG, null, 1));

// sticker phrases + their vectors (same phrases and slang augmentation as the web matcher)
// "text" is shown in Match details; the vector is computed from the slang-augmented text
const phrases: { sticker: string; text: string; negative?: boolean }[] = stickers.flatMap((s) => [
  ...matcher.phrasesFor(s).map((text) => ({ sticker: s.id, text })),
  ...(s.negatives ?? []).map((text) => ({ sticker: s.id, text, negative: true })),
]);
const vecs = await embedder.embed(phrases.map((p) => augmentWithSlang(p.text)));
fs.writeFileSync(path.join(ASSETS, "phrases.json"), JSON.stringify(phrases));
const buf = Buffer.alloc(vecs.length * vecs[0].length * 4);
vecs.forEach((v, i) => v.forEach((x, d) => buf.writeFloatLE(x, (i * v.length + d) * 4)));
fs.writeFileSync(path.join(ASSETS, "phrases.bin"), buf);

// self-test: what Node computes for a few messages, so the phone can check it gets the same
const tests = ["it's over for you lmao", "my heart hurts for you", "bro you're cooked 😭", "LET'S GOOO", "send me the address please", "i cooked dinner for my family tonight"];
const selftest = [];
for (const text of tests) {
  const augmented = augmentWithSlang(text);
  const [vec] = await embedder.embed([augmented]);
  const top = await matcher.rank(text, 3);
  selftest.push({ text, augmented, vector: Array.from(vec), top: top.map((r) => ({ id: r.sticker.id, score: +r.score.toFixed(4) })) });
}
fs.writeFileSync(path.join(ASSETS, "selftest.json"), JSON.stringify(selftest));

// meme cutouts
let images = 0;
const imgDir = path.join(ROOT, "public", "stickers");
for (const s of stickers) {
  const src = path.join(imgDir, `${s.id}.png`);
  if (fs.existsSync(src)) fs.copyFileSync(src, path.join(ASSETS, "stickers", `${s.id}.png`)), images++;
}

console.log(`exported ${stickers.length} stickers (${images} with images), ${phrases.length} phrases, ${Object.keys(SLANG).length} slang terms, vocab ${vocab.length}`);
console.log(`-> ${path.relative(ROOT, ASSETS)}`);

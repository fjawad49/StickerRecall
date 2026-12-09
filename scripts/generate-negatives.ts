// Generates negative variants for every sticker in stickers.json (only once, not while typing):
// everyday messages that share the label's words but mean something else.
//   npm run negatives             (only stickers without negatives)
//   npm run negatives -- --force  (redo all)
// Needs ANTHROPIC_API_KEY in .env
import { loadEnv, loadStickers, saveStickers } from "./lib";

loadEnv();
const { negativeVariants, EXPANSION_MODEL } = await import("./expand-core"); // after env is loaded
const force = process.argv.includes("--force");

const stickers = loadStickers();
const todo = stickers.filter((s) => force || !s.negatives);
console.log(`Generating negatives for ${todo.length}/${stickers.length} stickers with ${EXPANSION_MODEL}...`);
let failures = 0;
for (const sticker of todo) {
  try {
    sticker.negatives = await negativeVariants(sticker.labels, sticker.meaning);
    console.log(`  ${sticker.emoji} ${sticker.id}: ${sticker.negatives.length}  e.g. "${sticker.negatives.slice(0, 2).join('", "')}"`);
    saveStickers(stickers); // save as we go
  } catch (err) {
    failures++;
    console.error(`  ${sticker.id}: ${(err as Error).message}`);
  }
}
console.log(failures ? `Done with ${failures} failure(s); rerun to retry them.` : "Done.");

// Generates slang variants for every sticker in stickers.json (only once, not while typing).
//   npm run expand             (only stickers without variants)
//   npm run expand -- --force  (redo all)
// Needs ANTHROPIC_API_KEY in .env
import Anthropic from "@anthropic-ai/sdk";
import { loadEnv, loadStickers, saveStickers } from "./lib";

loadEnv();
const { expandLabels, EXPANSION_MODEL } = await import("./expand-core"); // after env is loaded
const force = process.argv.includes("--force");

const stickers = loadStickers();
const todo = stickers.filter((s) => force || s.expansions.length === 0);
console.log(`Expanding ${todo.length}/${stickers.length} stickers with ${EXPANSION_MODEL}...`);

let failures = 0;
for (const sticker of todo) {
  try {
    sticker.expansions = await expandLabels(sticker.labels, sticker.meaning);
    console.log(`  ${sticker.emoji} ${sticker.id}: ${sticker.expansions.length} phrases  e.g. "${sticker.expansions.slice(0, 3).join('", "')}"`);
    saveStickers(stickers); // save as we go so a failure midway keeps earlier results
  } catch (err) {
    failures++;
    if (err instanceof Anthropic.AuthenticationError) {
      console.error("Invalid API key. Check ANTHROPIC_API_KEY in your .env file.");
      process.exit(1);
    } else if (err instanceof Anthropic.RateLimitError) {
      console.error(`  ${sticker.id}: rate limited; rerun later to finish the remaining stickers.`);
    } else if (err instanceof Anthropic.APIError) {
      console.error(`  ${sticker.id}: API error ${err.status}: ${err.message}`);
    } else {
      console.error(`  ${sticker.id}: ${(err as Error).message}`);
    }
  }
}
console.log(failures ? `Done with ${failures} failure(s); rerun to retry them.` : "Done.");

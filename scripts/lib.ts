// helpers for the scripts
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import dotenv from "dotenv";
import type { Sticker } from "../src/matching/types";

export const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
export const STICKERS_PATH = path.join(ROOT, "src", "data", "stickers.json");

// load the API key from .env (this folder or the folder above)
export function loadEnv(): void {
  for (const p of [path.join(ROOT, ".env"), path.join(ROOT, "..", ".env")]) {
    if (fs.existsSync(p)) {
      dotenv.config({ path: p, quiet: true } as dotenv.DotenvConfigOptions);
      return;
    }
  }
}

export function loadStickers(): Sticker[] {
  return JSON.parse(fs.readFileSync(STICKERS_PATH, "utf8"));
}

export function saveStickers(stickers: Sticker[]): void {
  // One sticker per line keeps git diffs readable.
  const body = stickers.map((s) => "  " + JSON.stringify(s)).join(",\n");
  fs.writeFileSync(STICKERS_PATH, `[\n${body}\n]\n`, "utf8");
}

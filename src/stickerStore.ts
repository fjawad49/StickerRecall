import defaults from "./data/stickers.json";
import type { Sticker } from "./matching/types";

const KEY = "stickerrecall.stickers";

// default stickers, or the edited version saved in the browser
export function loadStickers(): Sticker[] {
  const saved = localStorage.getItem(KEY);
  if (saved) {
    try {
      // stickers saved before negatives existed: take the negatives from the defaults
      const byId = new Map((defaults as Sticker[]).map((s) => [s.id, s]));
      return (JSON.parse(saved) as Sticker[]).map((s) => (s.negatives ? s : { ...s, negatives: byId.get(s.id)?.negatives ?? [] }));
    } catch {
      /* fall through to defaults */
    }
  }
  return structuredClone(defaults as Sticker[]);
}

// returns false if the browser storage is full (added images take up space)
export function saveStickers(stickers: Sticker[]): boolean {
  try {
    localStorage.setItem(KEY, JSON.stringify(stickers));
    return true;
  } catch {
    return false;
  }
}

// shrink an uploaded image to max 256px and turn it into a data URL we can save in the browser
export async function imageToDataUrl(file: File, maxSize = 256): Promise<string> {
  const bitmap = await createImageBitmap(file);
  const scale = Math.min(1, maxSize / Math.max(bitmap.width, bitmap.height));
  const canvas = document.createElement("canvas");
  canvas.width = Math.round(bitmap.width * scale);
  canvas.height = Math.round(bitmap.height * scale);
  canvas.getContext("2d")!.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
  return canvas.toDataURL("image/png"); // png keeps transparent backgrounds
}

export function resetStickers(): Sticker[] {
  localStorage.removeItem(KEY);
  return loadStickers();
}

// asks the dev server to get slang variants + negative variants from Claude (the API key stays on the server)
export async function requestExpansions(labels: string[], meaning: string): Promise<{ expansions: string[]; negatives: string[] }> {
  const res = await fetch("/api/expand", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ labels, meaning }),
  });
  const body = (await res.json()) as { expansions?: string[]; negatives?: string[]; error?: string };
  if (!res.ok || !body.expansions) throw new Error(body.error ?? `HTTP ${res.status}`);
  return { expansions: body.expansions, negatives: body.negatives ?? [] };
}

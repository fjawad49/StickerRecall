// lowercase, fix apostrophes, "gooo" -> "go", remove punctuation and extra spaces
export function normalize(text: string): string {
  return text
    .toLowerCase()
    .replace(/[‘’ʼ`]/g, "'")
    .replace(/([a-z])\1{2,}/g, "$1")
    .replace(/[^a-z0-9' ]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

// does the text contain the phrase as whole words?
export function containsPhrase(text: string, phrase: string): boolean {
  if (!phrase) return false;
  return ` ${text} `.includes(` ${phrase} `);
}

// vectors are already normalized, so the dot product = cosine similarity
export function cosine(a: ArrayLike<number>, b: ArrayLike<number>): number {
  let s = 0;
  for (let i = 0; i < a.length; i++) s += a[i] * b[i];
  return s;
}

// match on the whole message and also just the last part of it,
// since a sticker usually reacts to the last thing you said ("ok lol. that exam though, I'm cooked")
export function queryParts(text: string): string[] {
  const whole = text.trim();
  if (!whole) return [];
  const clauses = whole.split(/[.!?,;\n]+/).map((c) => c.trim()).filter(Boolean);
  const last = clauses[clauses.length - 1];
  return last && last !== whole ? [whole, last] : [whole];
}

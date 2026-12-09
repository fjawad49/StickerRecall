import { normalize } from "./text";

// Slang dictionary (slang -> plain meaning).
// The embedding model doesn't really know slang ("cooked" = doomed), so before embedding a message
// I add the plain meaning of any slang in it. This is a general list, not based on the test set.
export const SLANG: Record<string, string> = {
  "cooked": "doomed, in big trouble",
  "it's over": "hopeless, no chance",
  "bet": "okay, sounds good, agreed",
  "mid": "mediocre, average, not good",
  "no cap": "honestly, for real, not lying",
  "cap": "a lie",
  "fr": "for real, seriously",
  "frfr": "for real, seriously",
  "ong": "honestly, I swear",
  "deadass": "seriously, honestly",
  "on god": "honestly, I swear",
  "slay": "did amazing, looks great",
  "slayed": "did amazing",
  "ate": "did amazing, nailed it",
  "goat": "greatest of all time, the best",
  "goated": "the best, amazing",
  "fire": "amazing, really good",
  "bussin": "really good, delicious",
  "lit": "exciting, fun",
  "rn": "right now",
  "omw": "on my way",
  "otw": "on the way",
  "tbh": "to be honest",
  "ngl": "not gonna lie, honestly",
  "lowkey": "somewhat, secretly",
  "highkey": "very, openly",
  "ded": "laughing very hard",
  "lmao": "laughing very hard",
  "lmfao": "laughing very hard",
  "lol": "laughing, funny",
  "crying": "laughing very hard or very sad",
  "bruh": "disbelief, exasperation",
  "sus": "suspicious, shady",
  "salty": "bitter, upset",
  "ghosted": "ignored, stopped replying",
  "rizz": "charm, flirting skill",
  "delulu": "delusional",
  "touch grass": "go outside, you are too online",
  "chronically online": "spends too much time on the internet",
  "tea": "gossip",
  "spill": "tell me",
  "spill the tea": "tell me the gossip",
  "iykyk": "inside joke, if you know you know",
  "simp": "overly devoted to someone",
  "down bad": "desperate, in a bad state",
  "l": "a loss, failure",
  "took an l": "failed, lost",
  "w": "a win, success",
  "dub": "a win, success",
  "based": "admirably bold, agreeable opinion",
  "npc": "boring, unoriginal person",
  "finna": "going to",
  "periodt": "end of discussion, that's final",
  "hits different": "feels special, unusually good",
  "say less": "understood, I'm in",
  "vibe": "mood, feeling",
  "vibing": "relaxing, enjoying",
  "flex": "show off",
  "clout": "fame, attention",
  "yeet": "throw forcefully, excitement",
  "bffr": "be serious, be for real",
  "pressed": "upset, bothered",
  "shook": "shocked, surprised",
  "dead": "laughing very hard",
  "i'm weak": "laughing very hard",
  "sheesh": "impressive, wow",
  "big brain": "very smart, clever",
  "galaxy brain": "very smart idea, or overthinking",
  "red flag": "warning sign, bad news",
  "green flag": "good sign",
  "the ick": "sudden disgust, turned off",
  "main character": "acting like the center of attention",
  "clown": "fool, acting ridiculous",
  "copium": "denial, coping with a loss",
  "gg": "game over, it's finished",
  "rip": "it's dead, sympathy for a loss",
  "oop": "awkward surprise, oops",
  "we move": "moving on, not letting it stop us",
  "it's giving": "it resembles, it has the vibe of",
  "gyat": "wow, surprised",
  "mood": "relatable, same feeling",
  "same": "I relate, me too",
  "fomo": "fear of missing out",
  "wya": "where are you",
  "hmu": "contact me, reach out",
  "ty": "thank you",
  "tysm": "thank you so much",
  "ily": "I love you",
  "bestie": "best friend",
};

const ENTRIES = Object.entries(SLANG)
  .map(([term, meaning]) => [normalize(term), meaning] as const)
  .sort((a, b) => b[0].split(" ").length - a[0].split(" ").length); // multi-word first

// find slang in the text and return what it means (longer phrases checked first)
export function slangMeanings(text: string): string[] {
  let t = ` ${normalize(text)} `;
  const found: string[] = [];
  for (const [term, meaning] of ENTRIES) {
    const needle = ` ${term} `;
    if (t.includes(needle)) {
      found.push(meaning);
      t = t.split(needle).join(" "); // consume, so "no cap" doesn't also trigger "cap"
    }
  }
  return found;
}

// "you're cooked" -> "you're cooked (doomed, in big trouble)"
export function augmentWithSlang(text: string): string {
  const meanings = slangMeanings(text);
  return meanings.length ? `${text} (${meanings.join("; ")})` : text;
}

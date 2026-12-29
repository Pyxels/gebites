import { describe, expect, it } from "vitest";
import { readdirSync, readFileSync } from "node:fs";

// Copy rule (concept, Look): a text outside "How it works" stays within 120 characters, except the few listed here.
const MAX_CHARS = 120;

/** Texts that must stay long (consent and terms), by their start. */
const ALLOWED = ["Garmin's terms say the key is for your own use"];

/** The screens, and the modules whose functions word what the screens show. */
const SCREENS = new URL("./screens/", import.meta.url);
const FILES = [
  ...readdirSync(SCREENS)
    .filter((f) => f.endsWith(".tsx") && f !== "HowItWorks.tsx")
    .map((f) => new URL(f, SCREENS)),
  ...[
    "app.tsx",
    "components.tsx",
    "follow.tsx",
    "follows.ts",
    "format.ts",
    "reactions.ts",
    "recap.ts",
    "story.ts",
    "landmarks.ts",
    "onboarding.ts",
    "garmin.ts",
    "polar.ts",
    "push.ts",
    "visit.ts",
    "whatsNew.ts",
    "you.ts",
  ].map((f) => new URL(`./${f}`, import.meta.url)),
];

/** The prose of a source file: string literals with a space, and JSX text, whitespace joined; comments left out. */
function textsOf(source: string, jsx: boolean): string[] {
  const code = source.replace(/\/\*[\s\S]*?\*\//g, "").replace(/(^|\s)\/\/\s.*$/gm, "");
  const texts: string[] = [];
  for (const m of code.matchAll(/"((?:[^"\\\n]|\\.)*)"|`((?:[^`\\]|\\.)*)`/g)) {
    // A placeholder counts as a short number or name
    const text = (m[1] ?? m[2] ?? "").replace(/\$\{[^}]*\}/g, "0000");
    if (text.includes(" ")) texts.push(text);
  }
  if (jsx) {
    for (const m of code.matchAll(/>([^<>{}]+)</g)) {
      const text = m[1]!.split(/\s+/).filter(Boolean).join(" ");
      if (!/=|&&|\|\||;/.test(text)) texts.push(text);
    }
  }
  return texts;
}

describe("copy", () => {
  it("finds a long text in JSX and in a string", () => {
    const long = "word ".repeat(30).trim();
    expect(textsOf(`<p>\n  ${long}\n</p>`, true)).toContain(long);
    expect(textsOf(`const a = "${long}";`, false)).toContain(long);
    expect(textsOf(`// ${long}\nconst b = 1;`, false)).toEqual([]);
  });

  it("keeps every text outside How it works within 120 characters", () => {
    const long = FILES.flatMap((url) =>
      textsOf(readFileSync(url, "utf8"), url.pathname.endsWith(".tsx"))
        .filter((t) => t.length > MAX_CHARS && !ALLOWED.some((a) => t.startsWith(a)))
        .map((t) => `${url.pathname.split("/").pop()}: ${t}`),
    );
    expect(long).toEqual([]);
  });
});

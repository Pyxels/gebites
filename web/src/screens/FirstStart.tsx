import { useEffect, useState } from "preact/hooks";
import { api, ApiError } from "../api";
import { ColorChips } from "../components";
import { loadRegistration, saveAccount, saveRegistration } from "../storage";
import type { PlayerDto } from "../types";
import { uuid } from "../uuid";

const MAX_NAME_CHARS = 16;

type Field = "name" | "code" | "form";

interface FieldError {
  field: Field;
  text: string;
}

/** The app's First start texts (strings.xml), for the codes of `POST /api/v1/register`. */
export function registerError(e: unknown): FieldError {
  if (!(e instanceof ApiError) || e.network || e.status >= 500) {
    return { field: "form", text: "Can't reach the server. Check that you are online." };
  }
  switch (e.code) {
    case "bad_invite":
      return { field: "code", text: "This invite code isn't right. Check it with your host." };
    case "rate_limited":
      return { field: "code", text: "Too many wrong codes. Wait a minute, then try again." };
    case "name_taken":
      return { field: "name", text: "Someone has this name already. Pick another one." };
    case "bad_name":
      return { field: "name", text: "A name has 1 to 16 characters." };
    default:
      return { field: "form", text: "Joining didn't work. Try again." };
  }
}

/** The least used colour (the first of those on a tie). */
export function suggestColor(counts: number[]): number {
  let best = 0;
  for (let i = 0; i < 8; i++) if ((counts[i] ?? 0) < (counts[best] ?? 0)) best = i;
  return best;
}

/** Join: name, colour and the invite code. [signedOut] says the server forgot this device's account. */
export function FirstStart({ signedOut, onJoined }: { signedOut: boolean; onJoined: (p: PlayerDto) => void }) {
  const attempt = loadRegistration();
  const [name, setName] = useState(attempt?.name ?? "");
  const [color, setColor] = useState<number | null>(attempt?.colorIndex ?? null);
  const [code, setCode] = useState("");
  const [error, setError] = useState<FieldError | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (color !== null) return;
    api
      .colors()
      .then((c) => setColor((current) => current ?? suggestColor(c.counts)))
      .catch(() => setColor((current) => current ?? 0));
  }, []);

  const submit = async (e: Event) => {
    e.preventDefault();
    if (busy) return;
    const trimmed = name.normalize("NFKC").replace(/\s+/g, " ").trim();
    const length = [...trimmed].length;
    if (length < 1 || length > MAX_NAME_CHARS) {
      setError({ field: "name", text: "A name has 1 to 16 characters." });
      return;
    }
    const colorIndex = color ?? 0;
    // The same id for the same name and colour: a lost answer does not burn the name
    const last = loadRegistration();
    const id = last && last.name === trimmed && last.colorIndex === colorIndex ? last.id : uuid();
    saveRegistration({ id, name: trimmed, colorIndex });
    setBusy(true);
    setError(null);
    try {
      const res = await api.register({ name: trimmed, colorIndex, inviteCode: code.trim(), registrationId: id });
      saveAccount(res.token, res.player);
      onJoined(res.player);
    } catch (err) {
      // The id belongs to an earlier attempt the server took: the next try starts afresh
      if (err instanceof ApiError && err.code === "registration_conflict") saveRegistration(null);
      setError(registerError(err));
    } finally {
      setBusy(false);
    }
  };

  const fieldError = (f: Field) =>
    error?.field === f ? (
      <p class="field-error" role="alert">
        {error.text}
      </p>
    ) : null;

  return (
    <form class="page first-start" onSubmit={submit} noValidate>
      <h1>Join gebites</h1>
      {signedOut ? <p class="card notice">This device is no longer known to the server. Join again to play.</p> : null}
      <p class="secondary">Pick a name and a colour. Everybody on the server sees your land.</p>
      <label class="field">
        <span>Name</span>
        <input
          value={name}
          onInput={(e) => setName(e.currentTarget.value)}
          maxLength={64}
          autoComplete="nickname"
          autoCapitalize="words"
          enterKeyHint="next"
          aria-invalid={error?.field === "name"}
        />
        {fieldError("name")}
      </label>
      <div class="field">
        <span>Colour</span>
        <ColorChips selected={color ?? -1} onSelect={setColor} disabled={busy} />
      </div>
      <label class="field">
        <span>Invite code</span>
        <input
          value={code}
          onInput={(e) => setCode(e.currentTarget.value)}
          autoComplete="off"
          autoCapitalize="off"
          autoCorrect="off"
          spellcheck={false}
          enterKeyHint="go"
          aria-invalid={error?.field === "code"}
        />
        <small class="hint">The code from your host</small>
        {fieldError("code")}
      </label>
      {fieldError("form")}
      <button class="primary-button" type="submit" disabled={busy}>
        {busy ? "Joining…" : "Join"}
      </button>
    </form>
  );
}

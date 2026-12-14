import { useEffect, useState } from "preact/hooks";
import { api, ApiError } from "../api";
import { ColorChips } from "../components";
import { groupCode, normalizeCode, PAIRING_CODE_LENGTH, thisDeviceLabel } from "../device";
import { loadPairing, loadRegistration, saveAccount, savePairing, saveRegistration } from "../storage";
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

/** The texts for the codes of `POST /api/v1/pair`. */
export function pairError(e: unknown): FieldError {
  if (!(e instanceof ApiError) || e.network || e.status >= 500) {
    return { field: "form", text: "Can't reach the server. Check that you are online." };
  }
  switch (e.code) {
    case "bad_code":
      return {
        field: "code",
        text: "That code is wrong, used or older than 10 minutes. Ask your other device for a new one.",
      };
    case "rate_limited":
      return { field: "code", text: "Too many wrong codes. Wait a minute, then try again." };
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

interface FirstStartProps {
  /** The server forgot this device's account. */
  signedOut: boolean;
  /** The code of a pairing link the app was opened with: "I already play" shows with it filled in. */
  pairCode: string | null;
  onJoined: (p: PlayerDto) => void;
}

/** Join as a new player, or "I already play" with a code from another device of mine (concept rule 23). */
export function FirstStart({ signedOut, pairCode, onJoined }: FirstStartProps) {
  const [pairing, setPairing] = useState(pairCode !== null);
  return pairing ? (
    <PairForm
      signedOut={signedOut}
      initialCode={pairCode ?? loadPairing()?.code ?? ""}
      onJoined={onJoined}
      onNew={() => setPairing(false)}
    />
  ) : (
    <JoinForm signedOut={signedOut} onJoined={onJoined} onAlreadyPlay={() => setPairing(true)} />
  );
}

function fieldErrorOf(error: FieldError | null, f: Field) {
  return error?.field === f ? (
    <p class="field-error" role="alert">
      {error.text}
    </p>
  ) : null;
}

function SignedOutNotice({ shown }: { shown: boolean }) {
  return shown ? <p class="card notice">This device is no longer known to the server. Join again to play.</p> : null;
}

/** Join: name, colour and the invite code. */
function JoinForm({
  signedOut,
  onJoined,
  onAlreadyPlay,
}: {
  signedOut: boolean;
  onJoined: (p: PlayerDto) => void;
  onAlreadyPlay: () => void;
}) {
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
      const res = await api.register({
        name: trimmed,
        colorIndex,
        inviteCode: code.trim(),
        registrationId: id,
        deviceLabel: thisDeviceLabel(),
      });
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

  const fieldError = (f: Field) => fieldErrorOf(error, f);

  return (
    <form class="page first-start" onSubmit={submit} noValidate>
      <h1>Join gebites</h1>
      <SignedOutNotice shown={signedOut} />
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
      <div class="first-start-switch">
        <span class="secondary">Playing on another device already?</span>
        <button class="link" type="button" onClick={onAlreadyPlay} disabled={busy}>
          I already play
        </button>
      </div>
    </form>
  );
}

/** "I already play": the code another device of mine shows under Settings, Devices, Add a device. */
function PairForm({
  signedOut,
  initialCode,
  onJoined,
  onNew,
}: {
  signedOut: boolean;
  initialCode: string;
  onJoined: (p: PlayerDto) => void;
  onNew: () => void;
}) {
  const [code, setCode] = useState(() => groupCode(initialCode));
  const [error, setError] = useState<FieldError | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e: Event) => {
    e.preventDefault();
    if (busy) return;
    const normalized = normalizeCode(code);
    if (normalized.length !== PAIRING_CODE_LENGTH) {
      setError({ field: "code", text: "A code has 8 characters." });
      return;
    }
    // The same id for the same code: a lost answer does not burn the code
    const last = loadPairing();
    const id = last && last.code === normalized ? last.id : uuid();
    savePairing({ id, code: normalized });
    setBusy(true);
    setError(null);
    try {
      const res = await api.pair({ code: normalized, label: thisDeviceLabel(), pairingId: id });
      saveAccount(res.token, res.player);
      onJoined(res.player);
    } catch (err) {
      setError(pairError(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form class="page first-start" onSubmit={submit} noValidate>
      <h1>I already play</h1>
      <SignedOutNotice shown={signedOut} />
      <p class="secondary">
        On a device where you play gebites, open Settings and choose Add a device. Type the code it shows here, or scan
        its QR code with this device.
      </p>
      <label class="field">
        <span>Code</span>
        <input
          class="code-input"
          value={code}
          onInput={(e) => {
            // A pasted link of "Add a device" holds the code after "pair="
            const typed = e.currentTarget.value;
            const link = /[#?&]pair=([^&\s]*)/i.exec(typed);
            const grouped = groupCode(link ? link[1]! : typed);
            // Set on the field too: Preact skips the update when the grouped code stays the same
            e.currentTarget.value = grouped;
            setCode(grouped);
          }}
          autoComplete="one-time-code"
          autoCapitalize="off"
          autoCorrect="off"
          spellcheck={false}
          enterKeyHint="go"
          placeholder="abcd efgh"
          aria-invalid={error?.field === "code"}
        />
        <small class="hint">8 characters. A code works once, for 10 minutes.</small>
        {fieldErrorOf(error, "code")}
      </label>
      {fieldErrorOf(error, "form")}
      <button class="primary-button" type="submit" disabled={busy}>
        {busy ? "Joining…" : "Join"}
      </button>
      <div class="first-start-switch">
        <span class="secondary">New to gebites?</span>
        <button class="link" type="button" onClick={onNew} disabled={busy}>
          Join as a new player
        </button>
      </div>
    </form>
  );
}

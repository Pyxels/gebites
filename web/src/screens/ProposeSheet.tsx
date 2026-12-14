import { useRef, useState } from "preact/hooks";
import { api } from "../api";
import { LandmarkBadge } from "../components";
import { LANDMARK_ICON_NAMES } from "../icons.gen";
import { useEscape } from "../keys";
import { cleanLandmarkName, MAX_NAME_CHARS, proposeError } from "../landmarks";
import type { LonLat } from "../types";
import { uuid } from "../uuid";

/** The landmark icon names as the app labels them (strings.xml, landmark_icon_*). */
const ICON_LABELS: Record<string, string> = { cafe: "Café" };
const iconLabel = (name: string) => ICON_LABELS[name] ?? name[0]!.toUpperCase() + name.slice(1);

/**
 * "Place here": name and icon of a new landmark at [at]. Propose sends it at once; refused, the sheet stays with the
 * reason; without an answer it may have arrived, so name and icon lock and Retry sends the same proposal.
 */
export function ProposeSheet({
  at,
  onCancel,
  onProposed,
}: {
  at: LonLat;
  onCancel: () => void;
  onProposed: (name: string) => void;
}) {
  const [name, setName] = useState("");
  const [icon, setIcon] = useState(LANDMARK_ICON_NAMES[0]!);
  const [sending, setSending] = useState(false);
  const [locked, setLocked] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const id = useRef(uuid());
  const cancelled = useRef(false);

  const cancel = () => {
    cancelled.current = true;
    onCancel();
  };
  useEscape(cancel);

  const send = async () => {
    const clean = cleanLandmarkName(name);
    if (!clean) {
      setError(`1 to ${MAX_NAME_CHARS} characters`);
      return;
    }
    setSending(true);
    setError(null);
    try {
      const stored = await api.propose({ id: id.current, name: clean, icon, lon: at[0], lat: at[1] });
      if (!cancelled.current) onProposed(stored.name);
    } catch (e) {
      if (cancelled.current) return;
      const text = proposeError(e);
      if (text === null) {
        setLocked(true);
        setError("No answer from the server.");
      } else {
        setError(text);
      }
    } finally {
      setSending(false);
    }
  };

  return (
    <div class="sheet-backdrop">
      <div class="sheet" role="dialog" aria-label="Propose a landmark">
        <h2>Propose a landmark</h2>
        <label class="field">
          <span>Name</span>
          <input
            value={name}
            disabled={locked || sending}
            maxLength={80}
            onInput={(e) => setName(e.currentTarget.value)}
            enterKeyHint="done"
          />
          <small class="hint">1 to {MAX_NAME_CHARS} characters</small>
        </label>
        <div class="field">
          <span>Icon</span>
          <div class="icon-grid" role="radiogroup" aria-label="Icon">
            {LANDMARK_ICON_NAMES.map((n) => (
              <button
                key={n}
                type="button"
                role="radio"
                aria-checked={icon === n}
                aria-label={iconLabel(n)}
                disabled={locked || sending}
                class={`icon-choice${icon === n ? " icon-choice-selected" : ""}`}
                onClick={() => setIcon(n)}
              >
                <LandmarkBadge icon={n} size={36} />
              </button>
            ))}
          </div>
        </div>
        <p class="secondary">
          Two other players must approve it within 7 days. Then whoever's land is nearest, within 25 m, scores +20 ha.
        </p>
        {error ? (
          <p class="field-error" role="alert">
            {error}
          </p>
        ) : null}
        {locked ? (
          <p class="secondary">
            It may have arrived already, so the name and icon stay as sent: Retry sends the same proposal, it never
            counts twice.
          </p>
        ) : null}
        <div class="sheet-actions">
          <button class="secondary-button" onClick={cancel}>
            Cancel
          </button>
          <button class="primary-button" disabled={sending} onClick={() => void send()}>
            {sending ? "Proposing…" : locked ? "Retry" : "Propose"}
          </button>
        </div>
      </div>
    </div>
  );
}

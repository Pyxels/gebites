// The bell on a player's card, as the app's: following a player tells me when a run of theirs claims land (rule 45).
import { useEffect, useState } from "preact/hooks";
import { api } from "./api";
import { Icon } from "./components";
import { loadPushState, type PushState } from "./push";
import type { FollowsDto } from "./types";

const follows = (f: FollowsDto, id: string) => f.players.some((p) => p.playerId === id);

/** What to say after following [name]: with notifications off here ([push]) also where to turn them on. */
export function followingText(name: string, push: PushState): string {
  if (push === "on") return `You will hear when ${name} claims land`;
  // On another device of mine, or here once they are on
  return `Following ${name}. Notifications are off on this device.`;
}

/** The bell of player [id]; nothing until the server says whom I follow (an older one never does). */
export function FollowBell({ id, name, toast }: { id: string; name: string; toast: (text: string) => void }) {
  const [on, setOn] = useState<boolean | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let gone = false;
    api.follows().then(
      (f) => !gone && setOn(follows(f, id)),
      () => {},
    );
    return () => {
      gone = true;
    };
  }, [id]);

  if (on === null) return null;
  const toggle = async () => {
    if (busy) return;
    const next = !on;
    setBusy(true);
    setOn(next);
    try {
      setOn(follows(await api.setFollow(id, next), id));
    } catch {
      setOn(!next);
      toast("That did not work. Try again when online.");
      return;
    } finally {
      setBusy(false);
    }
    if (next) toast(followingText(name, await loadPushState().catch((): PushState => "failed")));
  };
  return (
    <button
      class="icon-button"
      aria-pressed={on}
      aria-label={`Notify me when ${name} claims land`}
      onClick={() => void toggle()}
    >
      <Icon name={on ? "bell_on" : "bell"} size={22} />
    </button>
  );
}

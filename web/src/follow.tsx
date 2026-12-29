// The bell on a player's card, as the app's: following a player tells me when a run of theirs claims land (rule 45).
import { Icon } from "./components";
import { useFollows } from "./follows";

/** The bell of player [id]; nothing until the server says whom I follow (an older one never does). */
export function FollowBell({ id, name }: { id: string; name: string }) {
  const { follows, set } = useFollows(id);
  if (!follows) return null;
  const on = follows.players.has(id);
  return (
    <button
      class="icon-button"
      aria-pressed={on}
      aria-label={`Notify me when ${name} claims land`}
      onClick={() => set({ kind: "player", id, on: !on })}
    >
      <Icon name={on ? "bell_on" : "bell"} size={22} />
    </button>
  );
}

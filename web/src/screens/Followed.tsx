// Whom I follow (rule 45), from the You screen: everyone at once, whoever joins, and each other player with the switch
// that is the bell on their card.
import { useRef } from "preact/hooks";
import { Icon, OwnerBadge, Screen } from "../components";
import { followsEveryone, otherPlayers, useFollows } from "../follows";
import type { Owners } from "../owners";
import type { Push } from "../push";
import { NotificationRow } from "./You";

export function Followed({ owners, push, onBack }: { owners: Owners; push: Push; onBack: () => void }) {
  const others = otherPlayers(owners);
  const { follows, set } = useFollows(others.length);
  return (
    <Screen title="Followed players" onBack={onBack}>
      <NotificationsOff push={push} />
      {follows && follows.newPlayers !== null ? (
        <section class="menu-group">
          {/* Nobody else plays yet: there is no everyone */}
          {others.length ? (
            <SwitchRow
              title="Everyone"
              text="Tells you when any of them claims land"
              on={followsEveryone(follows, others)}
              onSet={(on) => set({ kind: "everyone", on })}
            />
          ) : null}
          <SwitchRow
            title="New players"
            text="Follow whoever joins later"
            on={follows.newPlayers}
            onSet={(on) => set({ kind: "new", on })}
          />
        </section>
      ) : null}
      {follows && others.length ? (
        <section class="menu-group">
          {others.map((p) => {
            const on = follows.players.has(p.id);
            return (
              <label key={p.id} class="list-row">
                <OwnerBadge owner={owners.resolve(p.id)} size={32} />
                <strong class="grow player-name">{p.name}</strong>
                <input
                  type="checkbox"
                  role="switch"
                  class="switch-input"
                  aria-label={`Notify me when ${p.name} claims land`}
                  checked={on}
                  onChange={() => set({ kind: "player", id: p.id, on: !on })}
                />
              </label>
            );
          })}
        </section>
      ) : null}
    </Screen>
  );
}

function SwitchRow({
  title,
  text,
  on,
  onSet,
}: {
  title: string;
  text: string;
  on: boolean;
  onSet: (on: boolean) => void;
}) {
  return (
    <label class="list-row">
      <span class="grow">
        <strong>{title}</strong>
        <span class="secondary small">{text}</span>
      </span>
      <input type="checkbox" role="switch" class="switch-input" checked={on} onChange={() => onSet(!on)} />
    </label>
  );
}

/** Notifications are off on this device: said here, with the switch of the You screen where this browser has one. */
function NotificationsOff({ push }: { push: Push }) {
  // Turned on here, the switch stays while the page shows: nothing moves under the finger
  const wasOff = useRef(false);
  if (push.state === "loading") return null;
  if (push.state !== "on") wasOff.current = true;
  if (!wasOff.current) return null;
  return (
    <section class="menu-group">
      {push.state === "server_off" || push.state === "unsupported" ? (
        <div class="list-row">
          <Icon name="bell" size={22} />
          <span class="grow">
            <strong>Notifications</strong>
            <span class="secondary small">Not available on this device</span>
          </span>
        </div>
      ) : (
        <NotificationRow push={push} text={push.state === "on" ? "On for this device" : "Off on this device"} />
      )}
    </section>
  );
}

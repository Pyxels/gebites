import type { ComponentChildren } from "preact";
import { useContext, useEffect, useState } from "preact/hooks";
import { api, ApiError } from "../api";
import { ColorChips, Icon, LineIcon, Screen, YouBadge } from "../components";
import { followedLine, otherPlayers, useFollows } from "../follows";
import { useEscape } from "../keys";
import { PLAYER_COLORS, playerColor } from "../palette";
import { forgetPush, forgetPushOnServer, restorePushOnServer, type Push } from "../push";
import { clearAccount, savePlayer } from "../storage";
import type { DeviceDto, PlayerDto } from "../types";
import { ENTRIES, byVersion } from "../whatsNew";
import type { World } from "../world";
import { devicesLine, syncLine } from "../you";
import { FeedbackContext } from "./Feedback";
import { AddDeviceSheet, DevicesCard, SignOutDeviceSheet, type DevicesState } from "./Devices";

/**
 * What the badge on the map opens: my name and colour, whom I follow (for all my devices), this device (notifications, aging reminders, feedback mode, syncing, my devices),
 * help, and signing out.
 */
export function You({
  world,
  push,
  active = true,
  onBack,
  onDevices,
  onFollowed,
  onHowItWorks,
  onWhatsNew,
  onAbout,
  onPlayerChanged,
  onLeft,
  agingOn,
  onAgingOn,
}: {
  world: World;
  push: Push;
  /** The screen shows (not hidden under one opened from it): the devices are asked for again on coming back. */
  active?: boolean;
  onBack: () => void;
  onDevices: () => void;
  onFollowed: () => void;
  onHowItWorks: () => void;
  onWhatsNew: () => void;
  onAbout: () => void;
  onPlayerChanged: (p: PlayerDto) => void;
  onLeft: () => void;
  /** The map tells of my land about to age. */
  agingOn: boolean;
  onAgingOn: (on: boolean) => void;
}) {
  const me = world.owners.me!;
  const current = world.owners.resolve(me.id);
  const [color, setColor] = useState(current.colorIndex);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [devices, setDevices] = useState<DeviceDto[] | null>(null);
  const [leaving, setLeaving] = useState(false);
  const name = world.view?.players.find((p) => p.id === me.id)?.name ?? me.name;

  useEffect(() => {
    if (!active) return;
    let gone = false;
    api.devices().then(
      (list) => !gone && setDevices(list),
      () => undefined,
    );
    return () => {
      gone = true;
    };
  }, [active]);

  useEffect(() => setColor(current.colorIndex), [current.colorIndex]);

  // Who uses which colour, by name (me left out), for the initials on the chips
  const usedBy: string[][] = PLAYER_COLORS.map(() => []);
  for (const p of world.view?.players ?? []) {
    if (p.id !== me.id) usedBy[playerColor(p.colorIndex).index]!.push(p.name);
  }

  const change = async (index: number) => {
    if (index === color || busy) return;
    const before = color;
    setColor(index);
    setBusy(true);
    setError(null);
    try {
      const p = await api.changeColor(index);
      savePlayer(p);
      onPlayerChanged(p);
      void world.refresh();
    } catch {
      setColor(before);
      setError("Your colour could not be changed. Try again when online.");
    } finally {
      setBusy(false);
    }
  };

  const others = world.view ? otherPlayers(world.owners) : null;
  // Asked for again on coming back, as the devices are, and when somebody joined
  const { follows } = useFollows(`${active} ${others?.length}`);
  const newest = byVersion(ENTRIES)[0]?.version;
  return (
    <Screen title="You" onBack={onBack}>
      <div class="you-name">
        <YouBadge name={name} colorIndex={color} size={68} />
        <h2>{name}</h2>
      </div>
      <h2 class="section-heading">Colour</h2>
      <ColorChips selected={color} onSelect={(i) => void change(i)} usedBy={usedBy} disabled={busy} />
      {error ? (
        <p class="field-error" role="alert">
          {error}
        </p>
      ) : null}

      {follows ? (
        <section class="menu-group">
          <LinkRow
            icon={<Icon name="people" size={22} />}
            title="Followed players"
            text={followedLine(follows, others)}
            onClick={onFollowed}
          />
        </section>
      ) : null}

      <h2 class="section-heading">This device</h2>
      <section class="menu-group">
        <NotificationRow push={push} />
        <label class="list-row">
          <Icon name="hourglass" size={22} />
          <span class="grow">
            <strong>Aging reminders</strong>
            <span class="secondary small">3 days before land earns less</span>
          </span>
          <input
            type="checkbox"
            role="switch"
            class="switch-input"
            checked={agingOn}
            onChange={() => onAgingOn(!agingOn)}
          />
        </label>
        <FeedbackRow />
        <button class="list-row" onClick={() => void world.refresh()} disabled={world.syncing}>
          <Icon name="sync" size={22} />
          <span class="grow">
            <strong>Sync now</strong>
            <span class="secondary small" role="status">
              {syncLine(world)}
            </span>
          </span>
        </button>
        <LinkRow icon={<LineIcon name="phone" />} title="Devices" text={devicesLine(devices)} onClick={onDevices} />
      </section>

      <h2 class="section-heading">Help</h2>
      <section class="menu-group">
        <LinkRow icon={<Icon name="help" size={22} />} title="How it works" onClick={onHowItWorks} />
        <LinkRow
          icon={<LineIcon name="spark" />}
          title="What's new"
          text={newest ? `v${newest}` : undefined}
          onClick={onWhatsNew}
        />
        <LinkRow icon={<LineIcon name="info" />} title="About" text="Version, licences, map data" onClick={onAbout} />
      </section>

      <button class="text-button you-leave" onClick={() => setLeaving(true)}>
        Sign out this device
      </button>
      {leaving ? (
        <SignOutSheet
          onPushChanged={push.reload}
          devices={devices}
          onCancel={() => setLeaving(false)}
          onSignedOut={() => {
            // The browser drops the subscription too, so the next account here is not told things for this one
            void forgetPush();
            clearAccount(false);
            onLeft();
          }}
        />
      ) : null}
    </Screen>
  );
}

/** A row that opens a screen. */
function LinkRow({
  icon,
  title,
  text,
  onClick,
}: {
  icon: ComponentChildren;
  title: string;
  text?: string;
  onClick: () => void;
}) {
  return (
    <button class="list-row" onClick={onClick}>
      {icon}
      <span class="grow">
        <strong>{title}</strong>
        {text ? <span class="secondary small">{text}</span> : null}
      </span>
      <Icon name="chevron_end" size={20} />
    </button>
  );
}

/** Feedback mode on or off in this browser, with the reports still waiting to be sent. */
function FeedbackRow() {
  const { on, waiting, toggle } = useContext(FeedbackContext);
  return (
    <label class="list-row">
      <LineIcon name="talk" />
      <span class="grow">
        <strong>Feedback button</strong>
        <span class="secondary small">
          {waiting > 0 ? `${waiting} ${waiting === 1 ? "report" : "reports"} waiting to be sent` : "On every screen"}
        </span>
      </span>
      <input type="checkbox" role="switch" class="switch-input" checked={on} onChange={toggle} />
    </label>
  );
}

/**
 * Notifications with [text] (what they tell), and turning them on or off on this device; nothing when the server does
 * not push.
 */
export function NotificationRow({
  push,
  text = "Land taken, run requests, landmark votes, month results",
}: {
  push: Push;
  text?: string;
}) {
  const { state, busy, error } = push;
  if (state === "loading" || state === "server_off" || state === "unsupported") return null;
  const row = (line: string, end: ComponentChildren) => (
    <>
      <Icon name="bell" size={22} />
      <span class="grow">
        <strong>Notifications</strong>
        <span class="secondary small">{line}</span>
        {error ? (
          <span class="field-error small" role="alert">
            {error}
          </span>
        ) : null}
      </span>
      {end}
    </>
  );
  switch (state) {
    case "failed":
      return (
        <div class="list-row">
          {row(
            "Could not load the notification settings.",
            <button class="text-button" onClick={push.reload}>
              Retry
            </button>,
          )}
        </div>
      );
    case "install":
      return (
        <div class="list-row">
          {row("Add gebites to your home screen first: in Safari, Share, then Add to Home Screen.", null)}
        </div>
      );
    case "blocked":
      return (
        <div class="list-row">
          {row("Blocked. Allow notifications for gebites in the system settings, then come back.", null)}
        </div>
      );
    default: {
      const on = state === "on";
      return (
        <label class="list-row">
          {row(
            text,
            <input
              type="checkbox"
              role="switch"
              class="switch-input"
              checked={on}
              disabled={busy}
              onChange={() => void (on ? push.turnOff() : push.turnOn())}
            />,
          )}
        </label>
      );
    }
  }
}

/** My devices: the list, signing another one out, and adding one. */
export function Devices({ onBack }: { onBack: () => void }) {
  const [devices, setDevices] = useState<DevicesState>({ kind: "loading" });
  const [adding, setAdding] = useState(false);
  const [revoking, setRevoking] = useState<DeviceDto | null>(null);
  const loadDevices = () => {
    setDevices({ kind: "loading" });
    api
      .devices()
      .then((list) => setDevices({ kind: "loaded", devices: list }))
      .catch(() => setDevices({ kind: "failed" }));
  };
  useEffect(loadDevices, []);
  return (
    <Screen title="Devices" onBack={onBack}>
      <DevicesCard state={devices} onRetry={loadDevices} onSignOut={setRevoking} onAdd={() => setAdding(true)} />
      {adding ? (
        <AddDeviceSheet
          onClose={() => {
            setAdding(false);
            // A device may have joined with the code
            loadDevices();
          }}
        />
      ) : null}
      {revoking ? (
        <SignOutDeviceSheet
          device={revoking}
          onCancel={() => setRevoking(null)}
          onDone={(left) => {
            setRevoking(null);
            if (left) setDevices({ kind: "loaded", devices: left });
            else loadDevices();
          }}
        />
      ) : null}
    </Screen>
  );
}

/** The version, licences and map data. */
export function About({ onBack }: { onBack: () => void }) {
  const [version, setVersion] = useState<string | null>(null);
  useEffect(() => {
    api
      .version()
      .then((v) => setVersion(v.version))
      .catch(() => setVersion(null));
  }, []);
  return (
    <Screen title="About" onBack={onBack}>
      <section class="menu-group">
        <div class="list-row">
          <span class="grow">
            <strong>Version</strong>
            <span class="secondary small">{version ? `v${version}` : "…"}</span>
          </span>
        </div>
        <div class="list-row">
          <span class="grow">
            <strong>Licence</strong>
            <span class="secondary small">GPL-3.0-or-later</span>
          </span>
        </div>
        <div class="list-row">
          <span class="grow">
            <strong>Map data</strong>
            <span class="secondary small">
              ©{" "}
              <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">
                OpenStreetMap contributors
              </a>
              ,{" "}
              <a href="https://openfreemap.org" target="_blank" rel="noreferrer">
                OpenFreeMap
              </a>{" "}
              (© OpenMapTiles)
            </span>
          </span>
        </div>
        <div class="list-row">
          <span class="grow">
            <strong>Fonts</strong>
            <span class="secondary small">
              Nunito and Noto Sans, SIL Open Font License 1.1 (
              <a href="/licenses/nunito-OFL.txt" target="_blank">
                Nunito
              </a>
              ,{" "}
              <a href="/licenses/noto-OFL.txt" target="_blank">
                Noto Sans
              </a>
              ). Map: MapLibre GL JS, BSD 3-Clause License.
            </span>
          </span>
        </div>
      </section>
    </Screen>
  );
}

/**
 * "Sign out this device": the server forgets this device's token, then this device forgets the account. Without an
 * answer it asks whether to forget it anyway; the server then still knows the device until another one signs it out.
 */
function SignOutSheet({
  devices,
  onCancel,
  onSignedOut,
  onPushChanged,
}: {
  devices: DeviceDto[] | null;
  onCancel: () => void;
  onSignedOut: () => void;
  /** Signing out did not go through after the server forgot the subscription: the push state may have changed. */
  onPushChanged: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const [offline, setOffline] = useState(false);
  // The list as this sheet knows it: You's own, or asked for here, so "only device" is never missed
  const [known, setKnown] = useState(devices);
  useEffect(() => {
    if (known !== null) return;
    let gone = false;
    api.devices().then(
      (list) => !gone && setKnown(list),
      () => undefined,
    );
    return () => {
      gone = true;
    };
  }, [known]);
  // Once the request is out, it goes through: no cancelling half way
  useEscape(!busy && onCancel);
  const only = known !== null && known.length === 1;

  const signOut = async () => {
    setBusy(true);
    try {
      const list = known ?? (await api.devices());
      if (known === null && list.length === 1) {
        // Learned only now that this is the only device: say so before going on
        setKnown(list);
        setBusy(false);
        return;
      }
      const me = list.find((d) => d.current);
      // While the token still works: the server forgets this device's subscription (the browser keeps it until
      // signed out, see onSignedOut)
      const sub = await forgetPushOnServer();
      try {
        if (me) await api.revokeDevice(me.id);
      } catch (e) {
        // Still signed in: the server takes the subscription back
        if (!(e instanceof ApiError) || e.network || e.status >= 500) {
          await restorePushOnServer(sub);
          onPushChanged();
        }
        throw e;
      }
      onSignedOut();
    } catch (e) {
      if (!(e instanceof ApiError) || e.network || e.status >= 500) {
        setOffline(true);
        setBusy(false);
      } else {
        // The server does not know this device (any more): nothing left to sign out there
        onSignedOut();
      }
    }
  };

  if (offline) {
    return (
      <div class="sheet-backdrop">
        <div class="sheet" role="alertdialog" aria-label="Forget the account anyway?">
          <h2>Forget the account anyway?</h2>
          <p>
            No connection. This device can forget your account anyway; another of your devices can then sign it out
            under Devices.
          </p>
          <div class="sheet-actions">
            <button class="secondary-button" onClick={onCancel}>
              Cancel
            </button>
            <button class="danger-button" onClick={onSignedOut}>
              Forget it
            </button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div class="sheet-backdrop">
      <div class="sheet" role="alertdialog" aria-label="Sign out this device?">
        <h2>Sign out this device?</h2>
        <p>This device forgets your account. To play here again, add it from another of your devices.</p>
        {only ? (
          <p>
            <strong>This is your only device.</strong> There is no password or email: without another device only your
            host can get you back in.
          </p>
        ) : null}
        <div class="sheet-actions">
          <button class="secondary-button" disabled={busy} onClick={onCancel}>
            Cancel
          </button>
          <button class="danger-button" disabled={busy} onClick={() => void signOut()}>
            {busy ? "Signing out…" : "Sign out"}
          </button>
        </div>
      </div>
    </div>
  );
}

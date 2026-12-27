import { useContext, useEffect, useState } from "preact/hooks";
import { api, ApiError } from "../api";
import { ColorChips, Icon, Screen } from "../components";
import { useEscape } from "../keys";
import { PLAYER_COLORS, playerColor } from "../palette";
import { forgetPush, forgetPushOnServer, restorePushOnServer, type Push } from "../push";
import { clearAccount, savePlayer } from "../storage";
import type { DeviceDto, PlayerDto } from "../types";
import type { World } from "../world";
import { FeedbackContext } from "./Feedback";
import { AddDeviceSheet, DevicesCard, SignOutDeviceSheet, type DevicesState } from "./Devices";
import { GarminSettings, useGarmin } from "./Garmin";
import { PolarSettings, usePolar } from "./Polar";

/**
 * Your name and colour, your devices, notifications, Garmin and Polar on the server, How it works, feedback mode,
 * version and map data, and signing this device out.
 */
export function Settings({
  world,
  push,
  active = true,
  section,
  onBack,
  onHowItWorks,
  onWhatsNew,
  onMyRuns,
  onPlayerChanged,
  onLeft,
}: {
  world: World;
  push: Push;
  /** The screen shows (not hidden under one opened from it): the Garmin and Polar sections ask the server only then. */
  active?: boolean;
  /** The section to scroll to ("garmin", "polar"; from the Import screen), once it shows. */
  section?: string;
  onBack: () => void;
  onHowItWorks: () => void;
  onWhatsNew: () => void;
  onMyRuns: () => void;
  onPlayerChanged: (p: PlayerDto) => void;
  onLeft: () => void;
}) {
  const me = world.owners.me!;
  const current = world.owners.resolve(me.id);
  const [color, setColor] = useState(current.colorIndex);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [version, setVersion] = useState<string | null>(null);
  const [devices, setDevices] = useState<DevicesState>({ kind: "loading" });
  const [adding, setAdding] = useState(false);
  const [revoking, setRevoking] = useState<DeviceDto | null>(null);
  const [leaving, setLeaving] = useState(false);
  const garmin = useGarmin(active, world.changed);
  const polar = usePolar(active, world.changed);

  const loadDevices = () => {
    setDevices({ kind: "loading" });
    api
      .devices()
      .then((list) => setDevices({ kind: "loaded", devices: list }))
      .catch(() => setDevices({ kind: "failed" }));
  };

  useEffect(loadDevices, []);

  useEffect(() => {
    api
      .version()
      .then((v) => setVersion(v.version))
      .catch(() => setVersion(null));
  }, []);

  useEffect(() => setColor(current.colorIndex), [current.colorIndex]);

  // Opened at a section: scrolled to it once its state came in (before that it is empty)
  const [scrolled, setScrolled] = useState(false);
  const sectionReady = section === "garmin" ? !!garmin.state : section === "polar" ? !!polar.state : false;
  useEffect(() => {
    if (!section || scrolled || !sectionReady) return;
    document.getElementById(`settings-${section}`)?.scrollIntoView({ block: "start" });
    setScrolled(true);
  }, [section, sectionReady, scrolled]);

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

  return (
    <Screen title="Settings" onBack={onBack}>
      <section class="card">
        <p class="settings-name">{world.view?.players.find((p) => p.id === me.id)?.name ?? me.name}</p>
        <ColorChips selected={color} onSelect={(i) => void change(i)} usedBy={usedBy} disabled={busy} />
        {error ? (
          <p class="field-error" role="alert">
            {error}
          </p>
        ) : null}
      </section>

      <h2 class="section-heading">Devices</h2>
      <DevicesCard state={devices} onRetry={loadDevices} onSignOut={setRevoking} onAdd={() => setAdding(true)} />

      <NotificationSettings push={push} />

      <div id="settings-garmin" class="settings-group">
        <GarminSettings garmin={garmin} />
      </div>

      <div id="settings-polar" class="settings-group">
        <PolarSettings polar={polar} />
      </div>

      <section class="card list">
        <button class="list-row" onClick={onMyRuns}>
          <strong class="grow">My runs</strong>
          <Icon name="chevron_end" size={20} />
        </button>
        <button class="list-row" onClick={onHowItWorks}>
          <strong class="grow">How it works</strong>
          <Icon name="chevron_end" size={20} />
        </button>
      </section>

      <FeedbackRow />

      <h2 class="section-heading">About</h2>
      <section class="card list">
        <div class="list-row">
          <span class="grow">
            <strong>Version</strong>
            <span class="secondary small">{version ?? "…"}</span>
          </span>
        </div>
        <button class="list-row" onClick={onWhatsNew}>
          <strong class="grow">What's new</strong>
          <Icon name="chevron_end" size={20} />
        </button>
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

      <h2 class="section-heading">Account</h2>
      <section class="card">
        <button class="danger-button" onClick={() => setLeaving(true)}>
          Sign out this device
        </button>
      </section>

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
            // A phone signed out takes its Garmin key's place with it
            void garmin.load();
          }}
        />
      ) : null}
      {leaving ? (
        <SignOutSheet
          onPushChanged={push.reload}
          devices={devices.kind === "loaded" ? devices.devices : null}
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

/** Feedback mode on or off in this browser, with the reports still waiting to be sent. */
function FeedbackRow() {
  const { on, waiting, toggle } = useContext(FeedbackContext);
  return (
    <section class="card list">
      <label class="list-row">
        <span class="grow">
          <strong>Feedback button on every screen</strong>
          {waiting > 0 ? (
            <span class="secondary small">
              {waiting} {waiting === 1 ? "report" : "reports"} waiting to be sent
            </span>
          ) : null}
        </span>
        <input type="checkbox" role="switch" class="switch-input" checked={on} onChange={toggle} />
      </label>
    </section>
  );
}

/** What notifications tell, and turning them on or off on this device; nothing when the server does not push. */
function NotificationSettings({ push }: { push: Push }) {
  const { state, busy, error } = push;
  if (state === "loading" || state === "server_off" || state === "unsupported") return null;
  const errorLine = error ? (
    <p class="field-error" role="alert">
      {error}
    </p>
  ) : null;
  const what = <p class="secondary small">Land taken, run requests, landmark votes, month results.</p>;
  let body;
  switch (state) {
    case "failed":
      return (
        <>
          <h2 class="section-heading">Notifications</h2>
          <section class="card list">
            <div class="list-row">
              <span class="grow secondary">Could not load the notification settings.</span>
              <button class="text-button" onClick={push.reload}>
                Retry
              </button>
            </div>
          </section>
        </>
      );
    case "install":
      body = (
        <p class="notice-box">
          Add gebites to your home screen first: in Safari, Share, then Add to Home Screen. Notifications work from
          there.
        </p>
      );
      break;
    case "blocked":
      body = (
        <p class="notice-box">
          <span>
            <strong>Blocked.</strong> Allow notifications for gebites in the system settings, then come back.
          </span>
        </p>
      );
      break;
    default: {
      const on = state === "on";
      body = (
        <label class="list-row push-row">
          <strong class="grow">Notifications on this device</strong>
          <input
            type="checkbox"
            role="switch"
            class="switch-input"
            checked={on}
            disabled={busy}
            onChange={() => void (on ? push.turnOff() : push.turnOn())}
          />
        </label>
      );
    }
  }
  return (
    <>
      <h2 class="section-heading">Notifications</h2>
      <section class="card">
        {what}
        {body}
        {errorLine}
      </section>
    </>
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
  // The list as this sheet knows it: Settings' own, or asked for here, so "only device" is never missed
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

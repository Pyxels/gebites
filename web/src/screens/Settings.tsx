import { useEffect, useState } from "preact/hooks";
import { api } from "../api";
import { ColorChips, Screen } from "../components";
import { clearAccount, savePlayer } from "../storage";
import type { PlayerDto } from "../types";
import type { World } from "../world";

/** Your name and colour, How it works, version and map data, and Leave. */
export function Settings({
  world,
  onBack,
  onHowItWorks,
  onPlayerChanged,
  onLeft,
}: {
  world: World;
  onBack: () => void;
  onHowItWorks: () => void;
  onPlayerChanged: (p: PlayerDto) => void;
  onLeft: () => void;
}) {
  const me = world.owners.me!;
  const current = world.owners.resolve(me.id);
  const [color, setColor] = useState(current.colorIndex);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [version, setVersion] = useState<string | null>(null);
  const [leaving, setLeaving] = useState(false);

  useEffect(() => {
    api
      .version()
      .then((v) => setVersion(v.version))
      .catch(() => setVersion(null));
  }, []);

  useEffect(() => setColor(current.colorIndex), [current.colorIndex]);

  // Who uses which colour, by name (me left out), for the initials on the chips
  const usedBy: string[][] = Array.from({ length: 8 }, () => []);
  for (const p of world.view?.players ?? []) {
    if (p.id !== me.id) usedBy[((p.colorIndex % 8) + 8) % 8]!.push(p.name);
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
      <h2 class="section-heading">Your name and colour</h2>
      <section class="card">
        <p class="settings-name">{world.view?.players.find((p) => p.id === me.id)?.name ?? me.name}</p>
        <ColorChips selected={color} onSelect={(i) => void change(i)} usedBy={usedBy} disabled={busy} />
        {error ? (
          <p class="field-error" role="alert">
            {error}
          </p>
        ) : null}
      </section>

      <h2 class="section-heading">Help</h2>
      <section class="card list">
        <button class="list-row" onClick={onHowItWorks}>
          <span class="grow">
            <strong>How it works</strong>
            <span class="secondary small">Loops, points, running together and the map</span>
          </span>
        </button>
      </section>

      <h2 class="section-heading">About</h2>
      <section class="card list">
        <div class="list-row">
          <span class="grow">
            <strong>Version</strong>
            <span class="secondary small">{version ?? "…"}</span>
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

      <h2 class="section-heading">Account</h2>
      <section class="card">
        <p class="secondary small">Leaving forgets your account on this device.</p>
        <button class="danger-button" onClick={() => setLeaving(true)}>
          Leave
        </button>
      </section>

      {leaving ? (
        <div class="sheet-backdrop">
          <div class="sheet" role="alertdialog" aria-label="Leave gebites?">
            <h2>Leave gebites?</h2>
            <p>
              This device forgets your account. It can't be recovered: there is no password or email to get it back.
              Joining again makes a new player, and your land and points stay with the old one.
            </p>
            <div class="sheet-actions">
              <button class="secondary-button" onClick={() => setLeaving(false)}>
                Cancel
              </button>
              <button
                class="danger-button"
                onClick={() => {
                  clearAccount(false);
                  onLeft();
                }}
              >
                Leave
              </button>
            </div>
          </div>
        </div>
      ) : null}
    </Screen>
  );
}

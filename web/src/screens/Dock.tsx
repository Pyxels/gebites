// The dock at the bottom of the map (concept, Look > Dock): Landmarks, History and Standings in one row with the Run
// button, whose menu holds everything about runs.
import { useRef } from "preact/hooks";
import { paths } from "../api";
import { Icon, RunIcon } from "../components";
import { formatHa, formatRunTime, joinNames } from "../format";
import { garminConnectable, garminPlace, garminStatusText } from "../garmin";
import { useEscape } from "../keys";
import type { Owners } from "../owners";
import { polarConnectable, polarStatusText } from "../polar";
import { myRunRows, type MyRunRow } from "../runActions";
import { GarminPlace, type MyViewDto } from "../types";
import { useView } from "../view";
import { useGarmin } from "./Garmin";
import { usePolar } from "./Polar";

/**
 * Landmarks (its badge counting the proposals that need my vote), History (greyed out while there is no claim to look
 * back on), Standings and Run; "My location" ([onMyLocation], where the browser can locate) floats above. While the
 * standings are open as a panel ([standingsOpen]) Standings shows selected and a click closes them.
 */
export function Dock({
  onMyLocation,
  votes,
  historyEnabled,
  standingsOpen,
  onOpenLandmarks,
  onOpenHistory,
  onOpenLeaderboard,
  onOpenRunMenu,
}: {
  onMyLocation: (() => void) | null;
  votes: number;
  historyEnabled: boolean;
  standingsOpen: boolean;
  onOpenLandmarks: () => void;
  onOpenHistory: () => void;
  onOpenLeaderboard: () => void;
  onOpenRunMenu: () => void;
}) {
  const landmarksLabel =
    votes > 0 ? `Landmarks, ${votes} ${votes === 1 ? "proposal needs" : "proposals need"} your vote` : "Landmarks";
  return (
    <div class="dock-area">
      {onMyLocation ? (
        <button class="my-location-button" onClick={onMyLocation} aria-label="My location" title="My location">
          <Icon name="recenter" size={23} />
        </button>
      ) : null}
      <nav class="dock" aria-label="Map">
        <button class="dock-button" onClick={onOpenLandmarks} aria-label={landmarksLabel}>
          <span class="dock-icon">
            <Icon name="tower" size={24} />
            {votes > 0 ? <span class="count-badge">{votes > 9 ? "9+" : votes}</span> : null}
          </span>
          Landmarks
        </button>
        <button class="dock-button" disabled={!historyEnabled} onClick={onOpenHistory}>
          <span class="dock-icon">
            <Icon name="history" size={24} />
          </span>
          History
        </button>
        <button
          class={`dock-button${standingsOpen ? " dock-button-on" : ""}`}
          aria-pressed={standingsOpen}
          onClick={onOpenLeaderboard}
        >
          <span class="dock-icon">
            <Icon name="standings" size={24} />
          </span>
          Standings
        </button>
        <button class="dock-run" onClick={onOpenRunMenu} aria-haspopup="dialog">
          <RunIcon size={25} />
          Run
        </button>
      </nav>
      <a
        class="map-attribution"
        href="https://www.openstreetmap.org/copyright"
        target="_blank"
        rel="noreferrer"
        aria-label="Map data by OpenStreetMap contributors"
      >
        © OpenStreetMap
      </a>
    </div>
  );
}

/** My newest runs the menu shows before "All runs". */
const MENU_RUNS = 2;

/** The land of a run and what else its row says: "from Tom, with Lena", "No loop". */
function runLine(row: MyRunRow, owners: Owners): string {
  if (!row.claimed) return "No loop";
  const { takenFrom, sharedWith } = row.run;
  const names = (ids: string[]) => joinNames(ids.map((id) => owners.resolve(id).name));
  const taken = Object.entries(takenFrom)
    .sort((a, b) => b[1] - a[1])
    .map(([id]) => id);
  return (
    [taken.length ? `from ${names(taken)}` : null, sharedWith.length ? `with ${names(sharedWith)}` : null]
      .filter((x) => x != null)
      .join(", ") || "Land claimed"
  );
}

/**
 * What the Run button opens: my newest runs and all of them, where runs come in from (Garmin and Polar with how their
 * last check went, or to connect them), and "Choose a GPX file".
 */
export function RunMenu({
  owners,
  version,
  onClose,
  onFile,
  onOpenRun,
  onOpenMyRuns,
  onOpenImport,
  onOpenSettings,
  onChanged,
}: {
  owners: Owners;
  /** The map's last claim: my runs are asked for again when it changes. */
  version: unknown;
  onClose: () => void;
  onFile: (file: File) => void;
  onOpenRun: (runId: string) => void;
  onOpenMyRuns: () => void;
  /** The Import screen, which lists what Garmin and Polar fetched. */
  onOpenImport: () => void;
  onOpenSettings: (section: "garmin" | "polar") => void;
  /** Runs came in by Garmin or Polar meanwhile. */
  onChanged: () => void;
}) {
  useEscape(onClose);
  const input = useRef<HTMLInputElement>(null);
  const { data } = useView<MyViewDto>(paths.me(), version);
  const garmin = useGarmin(true, onChanged);
  const polar = usePolar(true, onChanged);
  const runs = myRunRows(data?.runs ?? [], data?.unclaimed);
  const garminOn = garmin.state && garminPlace(garmin.state) === GarminPlace.SERVER;
  const polarOn = polar.state?.connected;
  const connectGarmin = garminConnectable(garmin.state);
  const connectPolar = polarConnectable(polar.state);
  return (
    <div class="sheet-backdrop" onClick={(e) => e.target === e.currentTarget && onClose()}>
      <div class="sheet run-menu" role="dialog" aria-modal="true" aria-label="Runs">
        <div class="run-menu-head">
          <h2>Runs</h2>
          <button class="icon-button" onClick={onClose} aria-label="Close">
            <Icon name="close" size={22} />
          </button>
        </div>
        {runs.length ? (
          <div class="menu-group">
            {runs.slice(0, MENU_RUNS).map((row) => (
              <button key={row.run.runId} class="list-row" onClick={() => onOpenRun(row.run.runId)}>
                <span class="grow">
                  <strong>{formatRunTime(row.run.startedAtMs)}</strong>
                  <span class="secondary small">{runLine(row, owners)}</span>
                </span>
                {row.claimed ? (
                  <strong class="menu-amount">{formatHa(row.run.claimM2 + (row.run.closedM2 ?? 0))} ha</strong>
                ) : null}
              </button>
            ))}
            <button class="list-row" onClick={onOpenMyRuns}>
              <Icon name="list" size={22} />
              <strong class="grow">All runs</strong>
              <Icon name="chevron_end" size={20} />
            </button>
          </div>
        ) : null}
        {garminOn || polarOn || connectGarmin || connectPolar ? (
          <div class="menu-group">
            {garminOn ? (
              <SourceRow
                name="Garmin"
                status={garminStatusText(garmin.state!, garmin.nowMs)}
                onOpen={onOpenImport}
                onSettings={() => onOpenSettings("garmin")}
              />
            ) : null}
            {polarOn ? (
              <SourceRow
                name="Polar"
                status={polarStatusText(polar.state!, polar.nowMs)}
                onOpen={onOpenImport}
                onSettings={() => onOpenSettings("polar")}
              />
            ) : null}
            {connectGarmin ? <ConnectRow name="Garmin" onClick={() => onOpenSettings("garmin")} /> : null}
            {connectPolar ? <ConnectRow name="Polar" onClick={() => onOpenSettings("polar")} /> : null}
          </div>
        ) : null}
        <input
          ref={input}
          type="file"
          accept=".gpx,application/gpx+xml,application/octet-stream,*/*"
          class="hidden-input"
          onChange={(e) => {
            const file = e.currentTarget.files?.[0];
            e.currentTarget.value = "";
            if (file) onFile(file);
          }}
        />
        <button class="primary-button run-menu-file" onClick={() => input.current?.click()}>
          <Icon name="file" size={24} />
          Choose a GPX file
        </button>
      </div>
    </div>
  );
}

/** A connected source: what it fetched on a tap, its settings on the icon. */
function SourceRow({
  name,
  status,
  onOpen,
  onSettings,
}: {
  name: string;
  status: string;
  onOpen: () => void;
  onSettings: () => void;
}) {
  return (
    <div class="menu-source">
      <button class="list-row" onClick={onOpen}>
        <Icon name="import" size={22} />
        <span class="grow">
          <strong>{name}</strong>
          <span class="secondary small">{status}</span>
        </span>
      </button>
      <button class="icon-button" onClick={onSettings} aria-label={`${name} settings`}>
        <Icon name="settings" size={22} />
      </button>
    </div>
  );
}

function ConnectRow({ name, onClick }: { name: string; onClick: () => void }) {
  return (
    <button class="list-row" onClick={onClick}>
      <Icon name="import" size={22} />
      <strong class="grow">Connect {name}</strong>
      <Icon name="chevron_end" size={20} />
    </button>
  );
}

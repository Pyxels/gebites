// The world as the server works it out: the map view and this month's standings, polled while the page is visible.
import { useEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, ApiError, forgetViews } from "./api";
import { Owners } from "./owners";
import { Poller } from "./poller";
import type { JoinRequestDto, MapViewDto, PlayerDto, StandingsDto } from "./types";

export interface World {
  view: MapViewDto | null;
  standings: StandingsDto | null;
  /** The join requests I sent or got (open ones, and those decided lately). */
  joinRequests: JoinRequestDto[];
  owners: Owners;
  /** The last poll failed: the chip says "Sync failed · retrying". */
  failed: boolean;
  /** Polls now (the chip, after an import, a vote or a proposal). */
  refresh: () => Promise<void>;
  /**
   * Changes whenever the world may have changed (a new map view, or an action of mine): the story views follow it.
   * The map's last claim does not do: a deletion blanks claims in place, disputes and joins only add link events.
   */
  version: string;
  /** After an action that changes runs or links (delete, close, dispute, join): every story view is asked anew. */
  changed: () => void;
}

export function useWorld(me: PlayerDto): World {
  const [view, setView] = useState<MapViewDto | null>(null);
  const [standings, setStandings] = useState<StandingsDto | null>(null);
  const [joinRequests, setJoinRequests] = useState<JoinRequestDto[]>([]);
  const [failed, setFailed] = useState(false);
  const [mapTag, setMapTag] = useState<string | null>(null);
  const [actions, setActions] = useState(0);
  const etag = useRef<string | null>(null);
  const poller = useRef<Poller | null>(null);

  useEffect(() => {
    const p = new Poller({
      task: async () => {
        const [map, rows, joins] = await Promise.allSettled([
          api.mapView(etag.current),
          api.standings(),
          api.joinRequests(),
        ]);
        if (map.status === "fulfilled" && map.value.changed) {
          etag.current = map.value.etag;
          setView(map.value.value);
          setMapTag(map.value.etag ?? String(Date.now()));
        }
        if (rows.status === "fulfilled") setStandings(rows.value);
        if (joins.status === "fulfilled") setJoinRequests(joins.value);
        const failure = [map, rows, joins].find((r) => r.status === "rejected") as PromiseRejectedResult | undefined;
        if (failure) {
          // 401 is handled by the API (back to First start): no retrying then
          if (failure.reason instanceof ApiError && failure.reason.status === 401) return;
          throw failure.reason;
        }
      },
      onResult: (failures) => setFailed(failures > 0),
      isVisible: () => document.visibilityState === "visible",
    });
    poller.current = p;
    const onVisibility = () => p.visibilityChanged();
    document.addEventListener("visibilitychange", onVisibility);
    p.start();
    return () => {
      document.removeEventListener("visibilitychange", onVisibility);
      p.stop();
    };
  }, [me.id]);

  const owners = useMemo(() => new Owners(view?.players ?? [], me), [view, me]);
  const refresh = () => poller.current?.now() ?? Promise.resolve();
  return {
    view,
    standings,
    joinRequests,
    owners,
    failed,
    refresh,
    version: `${mapTag ?? ""}:${actions}`,
    changed: () => {
      forgetViews();
      setActions((n) => n + 1);
      void refresh();
    },
  };
}

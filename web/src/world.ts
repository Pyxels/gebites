// The world as the server works it out: the map view and this month's standings, polled while the page is visible.
import { useEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, ApiError } from "./api";
import { Owners } from "./owners";
import { Poller } from "./poller";
import type { MapViewDto, PlayerDto, StandingsDto } from "./types";

export interface World {
  view: MapViewDto | null;
  standings: StandingsDto | null;
  owners: Owners;
  /** The last poll failed: the chip says "Sync failed · retrying". */
  failed: boolean;
  /** Polls now (the chip, after an import, a vote or a proposal). */
  refresh: () => Promise<void>;
}

export function useWorld(me: PlayerDto): World {
  const [view, setView] = useState<MapViewDto | null>(null);
  const [standings, setStandings] = useState<StandingsDto | null>(null);
  const [failed, setFailed] = useState(false);
  const etag = useRef<string | null>(null);
  const poller = useRef<Poller | null>(null);

  useEffect(() => {
    const p = new Poller({
      task: async () => {
        const [map, rows] = await Promise.allSettled([api.mapView(etag.current), api.standings()]);
        if (map.status === "fulfilled" && map.value.changed) {
          etag.current = map.value.etag;
          setView(map.value.value);
        }
        if (rows.status === "fulfilled") setStandings(rows.value);
        const failure = [map, rows].find((r) => r.status === "rejected") as PromiseRejectedResult | undefined;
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
  return { view, standings, owners, failed, refresh: () => poller.current?.now() ?? Promise.resolve() };
}

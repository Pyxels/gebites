// The world as the server works it out: the map view and this month's standings, polled while the page is visible.
import { useEffect, useMemo, useRef, useState } from "preact/hooks";
import { api, ApiError, forgetViews } from "./api";
import { feedbackQueue, sendQueued, syncFailureName } from "./feedback";
import { Owners } from "./owners";
import { Poller } from "./poller";
import type { JoinRequestDto, MapViewDto, PlayerDto, StandingsDto } from "./types";

export interface World {
  view: MapViewDto | null;
  standings: StandingsDto | null;
  /** The join requests I sent or got (open ones, and those decided lately). */
  joinRequests: JoinRequestDto[];
  owners: Owners;
  /** The last poll failed: the sync button says "Sync failed". */
  failed: boolean;
  /** A poll is running: the sync button spins. */
  syncing: boolean;
  /** The poll in the feedback trail's words: ok, or failed with its class ("failed-network", ...). */
  sync: string;
  /** Since when polls fail, null while they work. */
  failedSinceMs: number | null;
  /** When a poll last worked. */
  lastOkMs: number | null;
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
  const [syncing, setSyncing] = useState(false);
  const [sync, setSync] = useState<{ state: string; failedSinceMs: number | null; lastOkMs: number | null }>({
    state: "ok",
    failedSinceMs: null,
    lastOkMs: null,
  });
  const lastError = useRef<unknown>(null);
  const [mapTag, setMapTag] = useState<string | null>(null);
  const [actions, setActions] = useState(0);
  const etag = useRef<string | null>(null);
  const poller = useRef<Poller | null>(null);

  useEffect(() => {
    const p = new Poller({
      task: async () => {
        setSyncing(true);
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
          lastError.current = failure.reason;
          throw failure.reason;
        }
        // Feedback reports waiting here go with the poll, as with the app's sync; their failures are their own
        await sendQueued(feedbackQueue, Date.now(), api.feedback).catch(() => {});
      },
      onResult: (failures) => {
        setSyncing(false);
        setFailed(failures > 0);
        const now = Date.now();
        setSync((s) =>
          failures > 0
            ? { ...s, state: syncFailureName(lastError.current), failedSinceMs: s.failedSinceMs ?? now }
            : { state: "ok", failedSinceMs: null, lastOkMs: now },
        );
      },
      isVisible: () => document.visibilityState === "visible",
    });
    poller.current = p;
    const onVisibility = () => p.visibilityChanged();
    document.addEventListener("visibilitychange", onVisibility);
    p.start();
    // A report saved goes at once, as the app asks for a sync
    const unsubscribe = feedbackQueue.subscribe((_count, added) => {
      if (added) void p.now();
    });
    return () => {
      unsubscribe();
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
    syncing,
    sync: sync.state,
    failedSinceMs: sync.failedSinceMs,
    lastOkMs: sync.lastOkMs,
    refresh,
    version: `${mapTag ?? ""}:${actions}`,
    changed: () => {
      forgetViews();
      setActions((n) => n + 1);
      void refresh();
    },
  };
}

// A story view of the server as a hook: shown at once from the last answer for its path, then asked again (with its
// ETag), and again on [reload] or when [version] changes (the map view changed: land, runs or links may have).
import { useEffect, useRef, useState } from "preact/hooks";
import { api, ApiError, cachedView } from "./api";

export interface ViewState<T> {
  /** undefined while nothing is known yet, null when the server has nothing there (204). */
  data: T | null | undefined;
  /** The last ask failed (the data, if any, is the one before). */
  error: ApiError | null;
  loading: boolean;
  /** The version the last answer was asked with; undefined before the first one for this path. */
  answered: unknown;
  reload: () => void;
}

export function useView<T>(path: string | null, version: unknown = null): ViewState<T> {
  const [data, setData] = useState<T | null | undefined>(() => (path ? cachedView<T>(path) : undefined));
  const [error, setError] = useState<ApiError | null>(null);
  const [loading, setLoading] = useState(path !== null);
  const [n, setN] = useState(0);
  const [answered, setAnswered] = useState<unknown>(undefined);
  const shown = useRef<string | null>(path);

  useEffect(() => {
    if (path === null) {
      shown.current = null;
      setData(undefined);
      setAnswered(undefined);
      setLoading(false);
      return;
    }
    // Another path: what is known of it at once, never the last path's answer
    if (shown.current !== path) {
      shown.current = path;
      setData(cachedView<T>(path));
      setAnswered(undefined);
      setError(null);
    }
    let gone = false;
    setLoading(true);
    api.view<T>(path).then(
      (value) => {
        if (gone) return;
        setData(value);
        setAnswered(version);
        setError(null);
        setLoading(false);
      },
      (e: unknown) => {
        if (gone) return;
        setError(e instanceof ApiError ? e : new ApiError(0, "network", String(e)));
        setLoading(false);
      },
    );
    return () => {
      gone = true;
    };
  }, [path, n, version]);

  return { data, error, loading, answered, reload: () => setN((x) => x + 1) };
}

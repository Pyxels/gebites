// The two layouts: on a phone the screens are full pages over the map; on a wide window (landscape, from 900 px) the
// map fills the window and the screens open as a panel beside it (concept, Web app). style.css uses the same query.
import { useEffect, useState } from "preact/hooks";

export const WIDE_QUERY = "(min-width: 900px) and (orientation: landscape)";

/** The panel's width on a wide window, as in style.css. */
export const PANEL_WIDTH = 400;

function matches(): boolean {
  return typeof window !== "undefined" && window.matchMedia?.(WIDE_QUERY).matches === true;
}

/** Whether the window is wide, following changes of its size. */
export function useWide(): boolean {
  const [wide, setWide] = useState(matches);
  useEffect(() => {
    const query = window.matchMedia?.(WIDE_QUERY);
    if (!query) return;
    const update = () => setWide(query.matches);
    update();
    query.addEventListener("change", update);
    return () => query.removeEventListener("change", update);
  }, []);
  return wide;
}

// Escape closes what is on top: the last opened sheet, card or panel. Each registers while it is open; the newest
// one gets the key.
import { useEffect, useRef } from "preact/hooks";

const handlers: (() => void)[] = [];

if (typeof document !== "undefined") {
  document.addEventListener("keydown", (e) => {
    if (e.key !== "Escape" || e.defaultPrevented || e.isComposing) return;
    const top = handlers[handlers.length - 1];
    if (!top) return;
    e.preventDefault();
    top();
  });
}

/** While [onEscape] is set, Escape calls it (unless something opened later is on top). */
export function useEscape(onEscape: (() => void) | null | false) {
  const latest = useRef(onEscape);
  latest.current = onEscape;
  const active = !!onEscape;
  useEffect(() => {
    if (!active) return;
    const handler = () => {
      if (latest.current) latest.current();
    };
    handlers.push(handler);
    return () => {
      const i = handlers.lastIndexOf(handler);
      if (i >= 0) handlers.splice(i, 1);
    };
  }, [active]);
}

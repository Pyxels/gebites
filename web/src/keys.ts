// Escape closes what is on top: the last opened sheet, card or panel. Each registers while it is open; the newest
// one gets the key. And the focus of what covers everything ([useModalFocus]).
import type { RefObject } from "preact";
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

/** Which of [count] buttons Tab ([back]: with Shift) goes to from number [from] (-1: none of them), round and round. */
export function tabTo(from: number, count: number, back: boolean): number {
  if (back) return from <= 0 ? count - 1 : from - 1;
  return (from + 1) % count;
}

/** While [open], [dialog] has the focus and Tab stays on its buttons; closed, the focus goes back to [opener]. */
export function useModalFocus(
  open: boolean,
  dialog: RefObject<HTMLElement | null>,
  opener: RefObject<HTMLElement | null>,
) {
  useEffect(() => {
    if (!open) return;
    dialog.current?.focus();
    const onTab = (e: KeyboardEvent) => {
      if (e.key !== "Tab" || e.defaultPrevented) return;
      e.preventDefault();
      const buttons = [...(dialog.current?.querySelectorAll<HTMLElement>("button:not(:disabled)") ?? [])];
      buttons[tabTo(buttons.indexOf(document.activeElement as HTMLElement), buttons.length, e.shiftKey)]?.focus();
    };
    document.addEventListener("keydown", onTab);
    return () => {
      document.removeEventListener("keydown", onTab);
      opener.current?.focus({ preventScroll: true });
    };
  }, [open]);
}

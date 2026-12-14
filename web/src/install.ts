// Whether the web app runs from the home screen. Added to the home screen, it keeps its own storage apart from
// Safari, so joining happens there (concept, Web app). Other browsers join right away.
import { isIosSafari } from "./device";

interface IosNavigator extends Navigator {
  standalone?: boolean;
}

export function isStandalone(): boolean {
  return (
    window.matchMedia?.("(display-mode: standalone)").matches === true ||
    (navigator as IosNavigator).standalone === true
  );
}

/** Safari on an iPhone or iPad, not from the home screen: the install page comes first. */
export function needsInstallPage(): boolean {
  return !isStandalone() && isIosSafari(navigator.userAgent, navigator.maxTouchPoints ?? 0);
}

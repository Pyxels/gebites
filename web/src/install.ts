// Whether the web app runs from the home screen. Added to the home screen, it keeps its own storage apart from
// Safari, so joining happens there (concept, Web app).

interface IosNavigator extends Navigator {
  standalone?: boolean;
}

export function isStandalone(): boolean {
  return (
    window.matchMedia?.("(display-mode: standalone)").matches === true ||
    (navigator as IosNavigator).standalone === true
  );
}

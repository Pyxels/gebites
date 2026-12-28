// Import settings: Garmin and Polar on the server, opened from the Run menu and the Import screen.
import { useEffect, useState } from "preact/hooks";
import { Screen } from "../components";
import { garminPlace } from "../garmin";
import { GarminPlace } from "../types";
import type { World } from "../world";
import { GarminSettings, useGarmin } from "./Garmin";
import { PolarSettings, usePolar } from "./Polar";

export function ImportSettings({
  world,
  active = true,
  section,
  onBack,
}: {
  world: World;
  /** The screen shows (not hidden under one opened from it): the server is asked only then. */
  active?: boolean;
  /** The section to scroll to, once it shows. */
  section?: string;
  onBack: () => void;
}) {
  const garmin = useGarmin(active, world.changed);
  const polar = usePolar(active, world.changed);

  // Scrolled to the section once its state came in (before that it is empty)
  const [scrolled, setScrolled] = useState(false);
  const sectionReady = section === "garmin" ? !!garmin.state : section === "polar" ? !!polar.state : false;
  useEffect(() => {
    if (!section || scrolled || !sectionReady) return;
    document.getElementById(`settings-${section}`)?.scrollIntoView({ block: "start" });
    setScrolled(true);
  }, [section, sectionReady, scrolled]);

  const nothing =
    garmin.state &&
    polar.state &&
    !garmin.state.offered &&
    garminPlace(garmin.state) !== GarminPlace.SERVER &&
    !polar.state.offered &&
    !polar.state.connected;
  return (
    <Screen title="Import settings" onBack={onBack} plain>
      <p class="secondary">
        {nothing
          ? "This server fetches no runs from Garmin or Polar."
          : "Runs, walks and hikes from your watch come in by themselves."}
      </p>
      <div id="settings-garmin" class="settings-group">
        <GarminSettings garmin={garmin} />
      </div>
      <div id="settings-polar" class="settings-group">
        <PolarSettings polar={polar} />
      </div>
    </Screen>
  );
}

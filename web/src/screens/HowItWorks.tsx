import type { ComponentChildren } from "preact";
import { useEffect, useRef } from "preact/hooks";
import { Icon, Screen } from "../components";
import { drawLegendSample, SAMPLE_HEIGHT, SAMPLE_WIDTH, type LegendKind } from "../map/legend";
import { YOU, type Owner } from "../owners";
import { playerColor } from "../palette";
import { AWARDS } from "../recap";

/** The aging steps of land (rule 30): what it earns, 30 days each, then the floor. */
const AGING_STEPS = [100, 75, 50, 25, 10];

/** The group bonus by runners (rule 31). */
const GROUP_BONUS = ["+5 % with 2", "+10 % with 3", "+15 % with 4", "+20 % with 5+"];

/**
 * The app's "How it works" (strings_help.xml) without what only the Android app does, plus the web app's notes: first
 * the rules in short, then each section folded, the map's legend drawn in [colorIndex]. Each section has an id, so an
 * (i) elsewhere opens just that one.
 */
const sections = (colorIndex: number): { id: string; title: string; body: ComponentChildren }[] => [
  {
    id: "loops",
    title: "Run loops, claim land",
    body: (
      <>
        <p>
          Run a route that comes back to itself. Each closed loop makes the land inside it yours where it is at least 20
          m wide, and one run can close several. Your land counts once the run is imported.
        </p>
        <p>
          Land stays yours until someone runs a loop around it. Where two runs overlap, the run uploaded later wins the
          overlap.
        </p>
      </>
    ),
  },
  {
    id: "points",
    title: "Points and seasons",
    body: (
      <>
        <p>Every hectare you hold scores 1 point per day, counted to the minute.</p>
        <p>
          Land earns less as it ages, in steps of 30 days. Run a loop around it again to make it fresh. The older the
          land, the lighter it is drawn.
        </p>
        <div
          class="aging-bar"
          role="img"
          aria-label="100 percent for 30 days, then 75, 50 and 25 percent for 30 days each, then 10 percent."
        >
          {AGING_STEPS.map((p, i) => (
            // Full points neutral (not aged yet); then amber, lighter at each step as aged land on the map
            <span
              key={p}
              class={i === 0 ? "aging-full" : undefined}
              style={
                i === 0
                  ? undefined
                  : { background: `color-mix(in srgb, var(--aging-tint) ${100 - i * 20}%, var(--surface))` }
              }
            >
              <strong>{p} %</strong>
              <span class="small">{i < AGING_STEPS.length - 1 ? "30 d" : "then"}</span>
            </span>
          ))}
        </div>
        <p>Shared land earns each runner a group bonus:</p>
        <div class="chip-row">
          {GROUP_BONUS.map((b) => (
            <span key={b} class="effect-chip effect-bonus">
              {b}
            </span>
          ))}
        </div>
        <p>
          Taking land from others pays a steal bonus once: 0.5 points per hectare. Tap a row in the standings to see
          where its points come from.
        </p>
        <p>
          Each month is a season: on the 1st everyone starts again at 0 points, and the land stays. For 48 hours after a
          month ends its standings are provisional: deleting a run or a dispute can still change them. Then they are
          final.
        </p>
      </>
    ),
  },
  {
    id: "awards",
    title: "Season awards",
    body: (
      <>
        <p>Once a month is final, its recap gives out seven awards. They are for the glory: no points.</p>
        <ul class="in-short">
          {Object.entries(AWARDS).map(([kind, award]) => (
            <li key={kind}>
              <Icon name={`award_${kind}`} size={22} />
              <span>
                <strong>{award.title}</strong>
                <br />
                {award.help}
              </span>
            </li>
          ))}
        </ul>
        <p>
          Land counts each time you run it. An award takes at least 1 ha, or one landmark day. Full circle takes 10 km
          of runs and averages them all, longer ones counting more. Equal values share an award.
        </p>
      </>
    ),
  },
  {
    id: "together",
    title: "Running together",
    body: (
      <>
        <p>
          Run with friends and the server notices by itself, also when you run the same course within 3 hours of each
          other. Where your loops overlap, the land is shared and each of you scores it in full. Shared land is striped
          in your colours.
        </p>
        <p>
          Not together after all? Open the run in My runs and tap "We didn't run together" within 24 hours. A run
          together that was missed: tap "Ran with someone?" there.
        </p>
      </>
    ),
  },
  {
    id: "map",
    title: "Reading the map",
    body: <Legend colorIndex={colorIndex} />,
  },
  {
    id: "history",
    title: "History",
    body: (
      <p>History on the map shows the land and standings at any time since the start. Drag the slider or press Play.</p>
    ),
  },
  {
    id: "landmarks",
    title: "Landmarks",
    body: (
      <p>
        A loop that passes within 10 m of a landmark takes it. Otherwise the nearest land within 25 m holds it. Holding
        it scores 20 extra hectares. Long-press the map (on a computer right-click it) to propose one. Two other players
        must approve it within 7 days; two rejections end it. While you hold one, you can add a photo of it, from its
        card or your run; it shows until someone else takes the landmark.
      </p>
    ),
  },
  {
    id: "delete",
    title: "Deleting a run",
    body: (
      <p>
        Imported a bike ride by mistake? Open it in My runs and tap Delete, within 7 days of the import and until its
        month is final. Its land goes back as if it never happened.
      </p>
    ),
  },
  {
    id: "close",
    title: "Closing a loop by hand",
    body: (
      <p>
        Watch started late and the run ended away from its start? Open it in My runs and tap Close the loop: it counts
        as if you ran straight back, claimed as of now. Works for 7 days like deleting, and everyone sees it. Only for
        runs that really came back.
      </p>
    ),
  },
  {
    id: "import",
    title: "Importing runs",
    body: (
      <>
        <p>
          This web app records nothing itself: on the iPhone it gets no location once the screen is off. Export a GPX
          from your watch or running app and tap Run on the map, or drop the file on the window.
        </p>
        <p>With Garmin or Polar connected under Run, runs come in by themselves.</p>
        <p>A run claims land when you import it, so it has to have ended less than 7 days ago.</p>
      </>
    ),
  },
  {
    id: "devices",
    title: "Several devices",
    body: (
      <p>
        Play on your phone and your computer as the same player: tap your badge on the map, then Devices, Add a device
        for a code. On the other device choose I already play and type it, or scan its QR code. Any of your devices can
        sign out another one.
      </p>
    ),
  },
  {
    id: "notifications",
    title: "Notifications",
    body: (
      <p>
        Tap your badge on the map to turn them on: land taken, run requests, landmark votes and month results come as
        notifications on this device.
      </p>
    ),
  },
];

/** The rules in four lines, before the folded sections. */
const IN_SHORT: [string, string][] = [
  ["Run a closed loop: the land inside is yours.", "check"],
  ["1 ha scores 1 point per day.", "standings"],
  ["A loop around land takes it.", "history"],
  ["Each month starts at 0 points; land stays.", "clock"],
];

/** The legend's entries: a sample drawn as the map draws it, then its words. */
const LEGEND: [LegendKind, string][] = [
  ["land", 'Your land is pastel in your colour and says "You". Others show their name.'],
  ["shared", "Shared land is striped in the owners' colours."],
  ["selected", "Tap land for its story: who holds it, since when, and the run that took it."],
];

/** What the map draws, in my colour [colorIndex] and another player's in the next one. */
function Legend({ colorIndex }: { colorIndex: number }) {
  return (
    <ul class="legend">
      {LEGEND.map(([kind, text]) => (
        <li key={kind}>
          <LegendSample kind={kind} colorIndex={colorIndex} />
          <span>{text}</span>
        </li>
      ))}
    </ul>
  );
}

function LegendSample({ kind, colorIndex }: { kind: LegendKind; colorIndex: number }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    if (!canvas.current) return;
    const me: Owner = { id: "me", name: YOU, colorIndex, isMe: true, color: playerColor(colorIndex) };
    const otherIndex = colorIndex + 1;
    const other: Owner = {
      id: "ann",
      name: "Ann",
      colorIndex: otherIndex,
      isMe: false,
      color: playerColor(otherIndex),
    };
    drawLegendSample(canvas.current, kind, me, other);
  }, [kind, colorIndex]);
  return (
    <canvas
      ref={canvas}
      class="legend-sample"
      style={{ width: `${SAMPLE_WIDTH}px`, height: `${SAMPLE_HEIGHT}px` }}
      aria-hidden
    />
  );
}

export function HowItWorks({
  onBack,
  section,
  colorIndex,
}: {
  onBack: () => void;
  section?: string;
  /** My colour, for the map's legend. */
  colorIndex: number;
}) {
  const opened = useRef<HTMLDetailsElement>(null);
  useEffect(() => {
    opened.current?.scrollIntoView?.({ block: "start" });
  }, [section]);
  return (
    <Screen title="How it works" onBack={onBack}>
      <section class="help">
        <h2 class="section-heading">In short</h2>
        <ul class="in-short rules">
          {IN_SHORT.map(([text, icon]) => (
            <li key={text}>
              <span class="rule-icon">
                <Icon name={icon} size={22} />
              </span>
              <span>{text}</span>
            </li>
          ))}
        </ul>
      </section>
      <h2 class="section-heading">In detail</h2>
      <div class="menu-group">
        {sections(colorIndex).map(({ id, title, body }) => (
          <details
            key={id}
            id={`help-${id}`}
            class="help help-section"
            open={id === section}
            ref={id === section ? opened : undefined}
          >
            <summary>
              <h3>{title}</h3>
              <Icon name="chevron_down" size={22} />
            </summary>
            {body}
          </details>
        ))}
      </div>
    </Screen>
  );
}

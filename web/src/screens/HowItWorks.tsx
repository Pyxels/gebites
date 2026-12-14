import { Screen } from "../components";

/** The app's "How it works" (strings_help.xml) without what only the Android app does, plus the web app's notes. */
const SECTIONS: [string, string[]][] = [
  [
    "Run loops, claim land",
    [
      "Run a route that comes back to itself. Each closed loop makes the land inside it yours, and one run can close several. Your land counts once the run is imported.",
      "Land stays yours until someone runs a loop around it. Where two runs overlap, the run uploaded later wins the overlap.",
    ],
  ],
  [
    "Points and seasons",
    [
      "Every hectare you hold scores 1 point per day, counted to the minute.",
      "Each month is a season. On the 1st everyone starts again at 0 points and the land stays as it is. For 48 hours after a month ends, deleting a run or settling a run together can still change its standings. Then they are final.",
    ],
  ],
  [
    "Running together",
    [
      "Run with friends and the server notices by itself, also when you run the same course within 3 hours of each other. Where your loops overlap, the land is shared and each of you scores it in full. Shared land is striped in your colours.",
    ],
  ],
  [
    "Reading the map",
    [
      'Your land is pastel in your colour with a "You" badge. Others show their initial.',
      "Shared land is striped in the owners' colours.",
      "Tap land to see who holds it. The thin lines in your colour are the runs you imported.",
    ],
  ],
  [
    "Landmarks",
    [
      "Landmarks are spots on the map with a name and an icon. Whoever's land is nearest to one, within 25 m, scores 20 extra hectares while it stays nearest (land around it counts as 0 m; on a tie the newer land wins). To add one, long-press the map (on a computer also right-click it), or tap Propose under Landmarks, and pick the spot. Two other players must approve it within 7 days; Landmarks on the map shows what waits for your vote.",
    ],
  ],
  [
    "Importing runs",
    [
      "This web app records nothing itself: a web app on the iPhone gets no location once the screen is off. Record your run with a watch or another running app, export it as a GPX file and tap Import on the map. On a computer you can also drop the file on the window.",
      "An import claims land when you import it, so the run has to have ended less than 24 hours ago. The server reads the file just as the Android app does, so it counts the same.",
    ],
  ],
  [
    "Several devices",
    [
      "Play on your phone and your computer as the same player: under Settings, Devices, Add a device shows a code. On the other device choose I already play and type it, or scan its QR code. The code works once, for 10 minutes.",
      "Your land, points and landmarks are the same on every device. Any of your devices can sign out another one.",
    ],
  ],
  [
    "No notifications",
    [
      "The web app sends no notifications. The map shows what happened when you open it, and it keeps up to date while it is open.",
    ],
  ],
];

export function HowItWorks({ onBack }: { onBack: () => void }) {
  return (
    <Screen title="How it works" onBack={onBack}>
      {SECTIONS.map(([title, texts]) => (
        <section key={title} class="card help">
          <h2>{title}</h2>
          {texts.map((t) => (
            <p key={t}>{t}</p>
          ))}
        </section>
      ))}
    </Screen>
  );
}

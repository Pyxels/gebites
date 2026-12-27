// What's new (rule 46): the card on the map after an update, and the list it and the settings open.
import { Fragment } from "preact";
import { Icon, Screen } from "../components";
import { formatShortDay } from "../format";
import { byVersion, entryMs, helpSection, whatsNewLine, type WhatsNewEntry, type WhatsNewTarget } from "../whatsNew";

/** The first of [entries] by name and how many more, with Show and an X. */
export function WhatsNewCard({
  entries,
  onShow,
  onDone,
}: {
  entries: WhatsNewEntry[];
  onShow: () => void;
  onDone: () => void;
}) {
  return (
    <div class="card notice-card month-card whats-new-card" role="group" aria-label="What's new">
      <div class="fact-row">
        <span class="grow">
          <strong class="month-card-title">What's new</strong>
          <span class="secondary">{whatsNewLine(entries)}</span>
        </span>
        <button class="icon-button" onClick={onDone} aria-label="Close">
          <Icon name="close" size={22} />
        </button>
      </div>
      <div class="card-actions">
        <button class="text-button" onClick={onShow}>
          Show
        </button>
      </div>
    </div>
  );
}

/** A card per entry; under a heading per version with [versions] (the settings' list of all). */
export function WhatsNew({
  entries,
  versions,
  onBack,
  onTry,
}: {
  entries: WhatsNewEntry[];
  versions: boolean;
  onBack: () => void;
  onTry: (target: WhatsNewTarget) => void;
}) {
  const cards = (list: WhatsNewEntry[]) => list.map((e) => <EntryCard key={e.id} entry={e} onTry={onTry} />);
  return (
    <Screen title="What's new" onBack={onBack}>
      {versions
        ? byVersion(entries).map((g) => (
            <Fragment key={g.version}>
              <h2 class="section-heading">Version {g.version}</h2>
              {cards(g.entries)}
            </Fragment>
          ))
        : cards(entries)}
    </Screen>
  );
}

/** What changed and, where there is something to see, a button to it. */
function EntryCard({ entry: e, onTry }: { entry: WhatsNewEntry; onTry: (target: WhatsNewTarget) => void }) {
  return (
    <section class="card whats-new-entry">
      <Icon name={e.icon} size={24} />
      <div class="grow">
        <strong>{e.title}</strong>
        <p>{e.text}</p>
        <div class="chip-row">
          {e.rule ? <span class="info-chip">Rule change</span> : null}
          <span class="secondary small">{formatShortDay(entryMs(e.date))}</span>
        </div>
        {e.open ? (
          <div class="card-actions">
            <button class="text-button" onClick={() => onTry(e.open!)}>
              {helpSection(e.open) ? "How it works" : "Try it"}
            </button>
          </div>
        ) : null}
      </div>
    </section>
  );
}

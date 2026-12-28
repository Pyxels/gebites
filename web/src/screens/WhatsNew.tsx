// What's new (rule 46): the card on the map after an update, and the list it and the settings open.
import { Fragment } from "preact";
import { Icon, Screen } from "../components";
import { formatShortDay } from "../format";
import {
  byVersion,
  entryMs,
  helpSection,
  shortVersion,
  whatsNewMore,
  whatsNewTitle,
  type WhatsNewEntry,
  type WhatsNewTarget,
} from "../whatsNew";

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
  const more = whatsNewMore(entries);
  const title = whatsNewTitle(entries);
  return (
    <div class="card notice-card news-card" role="group" aria-label={title}>
      <div class="news-top">
        <span class="grow">
          <span class="secondary">{title}</span>
          <strong class="news-title">{entries[0]?.title}</strong>
        </span>
        <button class="icon-button" onClick={onDone} aria-label="Close">
          <Icon name="close" size={21} />
        </button>
      </div>
      <div class="news-line">
        <span class="secondary grow">{more}</span>
        <button class="show-button" onClick={onShow}>
          Show
        </button>
      </div>
    </div>
  );
}

/** A row per entry, under a heading per version. */
export function WhatsNew({
  entries,
  onBack,
  onTry,
}: {
  entries: WhatsNewEntry[];
  onBack: () => void;
  onTry: (target: WhatsNewTarget) => void;
}) {
  const rows = (list: WhatsNewEntry[]) => (
    <div class="whats-new-list">
      {list.map((e) => (
        <EntryRow key={e.id} entry={e} onTry={onTry} />
      ))}
    </div>
  );
  return (
    <Screen title="What's new" onBack={onBack} plain>
      {byVersion(entries).map((g) => (
        <Fragment key={g.version}>
          <h2 class="section-heading">Version {shortVersion(g.version)}</h2>
          {rows(g.entries)}
        </Fragment>
      ))}
    </Screen>
  );
}

/** What changed and, where there is something to see, a link to it. */
function EntryRow({ entry: e, onTry }: { entry: WhatsNewEntry; onTry: (target: WhatsNewTarget) => void }) {
  return (
    <section class="whats-new-entry">
      <span class="whats-new-icon">
        <Icon name={e.icon} size={24} />
      </span>
      <div class="grow">
        <strong>{e.title}</strong>
        <p>{e.text}</p>
        <div class="whats-new-facts">
          {e.rule ? <strong>Rule change</strong> : null}
          <span>{formatShortDay(entryMs(e.date))}</span>
        </div>
        {e.open ? (
          <button class="link whats-new-link" onClick={() => onTry(e.open!)}>
            {helpSection(e.open) ? "How it works" : "Try it"}
            <Icon name="chevron_end" size={17} />
          </button>
        ) : null}
      </div>
    </section>
  );
}

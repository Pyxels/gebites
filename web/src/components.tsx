// Small pieces the screens share: icons, the header of a full screen, colour chips, rank circles, landmark icons.
import type { ComponentChildren, Ref } from "preact";
import { useRef } from "preact/hooks";
import { useEscape } from "./keys";
import { LANDMARK_ICONS, UI_ICONS, type IconPath } from "./icons.gen";
import { chipInitials, initialOf, type Effect } from "./format";
import { PLAYER_COLORS, playerColor, UNHELD_LANDMARK_FILL } from "./palette";
import type { Owner } from "./owners";
import { FeedbackIconButton } from "./screens/Feedback";

function Paths({ paths, color }: { paths: IconPath[]; color: string }) {
  return (
    <>
      {paths.map((p, i) => (
        <path
          key={i}
          d={p.d}
          fill={p.fill ? color : "none"}
          stroke={p.stroke ? color : undefined}
          stroke-width={p.stroke}
          stroke-linecap={p.cap as "round" | "butt" | "square" | undefined}
          stroke-linejoin={p.join as "round" | "miter" | "bevel" | undefined}
        />
      ))}
    </>
  );
}

/** A button icon from the app's drawables, [size] px, in the text colour. */
export function Icon({ name, size = 20, color = "currentColor" }: { name: string; size?: number; color?: string }) {
  const paths = UI_ICONS[name] ?? LANDMARK_ICONS[name] ?? [];
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true" class="icon">
      <Paths paths={paths} color={color} />
    </svg>
  );
}

/** Line icons only the web app has (24 x 24, 2 wide). */
const LINE_ICONS = {
  camera: "M4 8h3.500l1.500-2.500h6L16.500 8H20v11H4zM12 10a3.200 3.200 0 1 0 0 6.400a3.200 3.200 0 1 0 0-6.400",
  bin: "M4 7h16M9 7V4h6v3M6.500 7l1 13h9l1-13M10 11v5M14 11v5",
  talk: "M20 15a3 3 0 0 1-3 3h-6l-5 3.5V18a3 3 0 0 1-2-3V7a3 3 0 0 1 3-3h10a3 3 0 0 1 3 3zM8 9.5h8M8 13h5",
  phone:
    "M9.5 3h5A2.5 2.5 0 0 1 17 5.5v13a2.5 2.5 0 0 1-2.5 2.5h-5A2.5 2.5 0 0 1 7 18.5v-13A2.5 2.5 0 0 1 9.5 3zM11 18h2",
  spark: "M12 4l2.2 5.3L20 11.5l-5.8 2.2L12 19l-2.2-5.3L4 11.5l5.8-2.2z",
  info: "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0zM12 11v5M12 7.8v.2",
};

export function LineIcon({ name, size = 22 }: { name: keyof typeof LINE_ICONS; size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      aria-hidden="true"
      class="icon"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path d={LINE_ICONS[name]} />
    </svg>
  );
}

/** Someone running, for the Run button. */
export function RunIcon({ size = 24 }: { size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      aria-hidden="true"
      class="icon"
      fill="none"
      stroke="currentColor"
      stroke-width="2.2"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <circle cx="14.5" cy="4.5" r="1.9" fill="currentColor" />
      <path d="M8 9l4-2 3 3.5 3.5 1M12 7.5l-1.5 6 4 2.5-.5 5M10.5 13.5L9 17l-4.5.5" />
    </svg>
  );
}

/** A landmark icon on a round marker: filled in the holder's colours (pie slices), grey for nobody, hollow pending. */
export function LandmarkBadge({
  icon,
  holders = [],
  pending = false,
  size = 40,
}: {
  icon: string;
  holders?: Owner[];
  pending?: boolean;
  size?: number;
}) {
  const paths = LANDMARK_ICONS[icon] ?? LANDMARK_ICONS.unknown!;
  const fills = pending ? ["#FFFFFF"] : holders.length ? holders.map((h) => h.color.base) : [UNHELD_LANDMARK_FILL];
  const inks = [...new Set(holders.map((h) => h.color.badgeText))];
  const ink = pending ? UNHELD_LANDMARK_FILL : inks.length === 1 ? inks[0]! : "#FFFFFF";
  const r = 12;
  const slice = (i: number) => {
    const a0 = -Math.PI / 2 + (i * 2 * Math.PI) / fills.length;
    const a1 = a0 + (2 * Math.PI) / fills.length;
    const p = (a: number) => `${12 + r * Math.cos(a)},${12 + r * Math.sin(a)}`;
    return `M12,12 L${p(a0)} A${r},${r} 0 ${a1 - a0 > Math.PI ? 1 : 0},1 ${p(a1)} Z`;
  };
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true" class="landmark-badge">
      {pending ? <circle cx="12" cy="12" r="11.2" fill="#FFFFFF" stroke={ink} stroke-width="1.6" /> : null}
      {!pending && fills.length === 1 ? <circle cx="12" cy="12" r={r} fill={fills[0]} /> : null}
      {!pending && fills.length > 1 ? fills.map((f, i) => <path key={i} d={slice(i)} fill={f} />) : null}
      <g transform="translate(5.5 5.5) scale(0.54)">
        <Paths paths={paths} color={ink} />
      </g>
    </svg>
  );
}

/** A full screen with a Back button and a title, its content scrolling below; Feedback (feedback mode) right in the header. */
export function Screen({
  title,
  onBack,
  action,
  floating = false,
  lightTitle = !floating,
  children,
}: {
  title: string;
  onBack: () => void;
  /** A screen of cards: they and its round buttons float on a pale ground instead of the white one. */
  floating?: boolean;
  /** The large light title; the standings leave that to their month. */
  lightTitle?: boolean;
  action?: ComponentChildren;
  children: ComponentChildren;
}) {
  return (
    <div class={`screen ${floating ? "screen-floating" : "screen-plain"}`}>
      <header class="screen-header">
        <button class="icon-button" onClick={onBack} aria-label="Back">
          <Icon name="back" size={24} />
        </button>
        <h1 class={lightTitle ? "light-title" : undefined}>{title}</h1>
        <FeedbackIconButton />
        <div class="screen-action">{action}</div>
      </header>
      <main class="screen-body">{children}</main>
    </div>
  );
}

/** How a rank circle shows a change from [from] to [to]: a better rank slides up, a worse one down, else at once. */
export function rankSlide(from: number | string, to: number | string): "rank-up" | "rank-down" | null {
  const a = Number(from);
  const b = Number(to);
  if (!Number.isFinite(a) || !Number.isFinite(b) || a === b) return null;
  return b < a ? "rank-up" : "rank-down";
}

/**
 * A rank in a circle of the player's colour; with [slides] (live standings, not history) a new rank slides into place
 * (Look > Motion).
 */
export function RankCircle({ rank, owner, slides = false }: { rank: number | string; owner: Owner; slides?: boolean }) {
  const last = useRef<{ rank: number | string; slide: string | null }>({ rank, slide: null });
  if (last.current.rank !== rank) last.current = { rank, slide: slides ? rankSlide(last.current.rank, rank) : null };
  return (
    <span class="rank" style={{ background: owner.color.base, color: owner.color.badgeText }}>
      <span key={String(rank)} class={last.current.slide ?? undefined}>
        {rank}
      </span>
    </span>
  );
}

/**
 * The colour chips: one per palette colour, [selected] ringed; [usedBy] (names per colour) shows who uses which by
 * initials, as the Android app's settings do.
 */
export function ColorChips({
  selected,
  onSelect,
  usedBy,
  disabled = false,
}: {
  selected: number;
  onSelect: (index: number) => void;
  usedBy?: string[][];
  disabled?: boolean;
}) {
  return (
    <div class="chips" role="radiogroup" aria-label="Colour">
      {PLAYER_COLORS.map((c) => {
        const names = usedBy?.[c.index] ?? [];
        const label = names.length ? `${c.name}, used by ${names.join(", ")}` : c.name;
        return (
          <button
            key={c.index}
            type="button"
            role="radio"
            aria-checked={selected === c.index}
            aria-label={label}
            disabled={disabled}
            class={`chip${selected === c.index ? " chip-selected" : ""}`}
            style={{ background: c.base, color: playerColor(c.index).badgeText }}
            onClick={() => onSelect(c.index)}
          >
            {selected === c.index ? <Icon name="check" size={20} /> : chipInitials(names)}
          </button>
        );
      })}
    </div>
  );
}

/** A short message over the screen, gone after a few seconds. */
/** Toasts that say something went through: they show a check mark. */
const DONE_TOASTS: ReadonlySet<string> = new Set(["Run deleted"]);

export function Toast({ text }: { text: string | null }) {
  if (!text) return null;
  return (
    <div class="toast" role="status">
      {DONE_TOASTS.has(text) ? <Icon name="check" size={18} /> : null}
      {text}
    </div>
  );
}

/** A player's round badge in their colour: "You" or their initial. */
export function OwnerBadge({
  owner,
  size = 30,
  label = true,
}: {
  owner: Owner;
  size?: number;
  /** Whether my badge says "You"; not where my name stands right by it. */
  label?: boolean;
}) {
  return (
    <span
      class={`owner-badge${owner.isMe ? " owner-badge-you" : ""}`}
      style={{ background: owner.color.base, color: owner.color.badgeText, width: `${size}px`, height: `${size}px` }}
      aria-hidden="true"
    >
      {owner.isMe ? (label ? "You" : null) : initialOf(owner.name)}
    </span>
  );
}

/** Me on the map and on the You screen: my initial in my colour, with a white rim and a soft ring. */
export function YouBadge({ name, colorIndex, size }: { name: string; colorIndex: number; size: number }) {
  const color = playerColor(colorIndex);
  const rim = size > 40 ? 4 : 2;
  return (
    <span
      class="you-badge"
      style={{
        background: color.base,
        color: color.badgeText,
        width: `${size}px`,
        height: `${size}px`,
        fontSize: `${Math.round(size * 0.47)}px`,
        boxShadow: `0 0 0 ${rim}px var(--surface), 0 0 0 ${2 * rim}px ${color.pastel}`,
      }}
      aria-hidden="true"
    >
      {initialOf(name)}
    </span>
  );
}

/** [owners]' badges side by side, overlapping, the first on top. */
export function OverlappingBadges({ owners, size }: { owners: Owner[]; size?: number }) {
  return (
    <span class="badges-row">
      {owners.map((o, i) => (
        <span key={o.id} style={{ zIndex: owners.length - i }}>
          <OwnerBadge owner={o} size={size} />
        </span>
      ))}
    </span>
  );
}

/** A small grey pill with [text], such as a run's source. */
export function RunPill({ text }: { text: string }) {
  return <span class="tag">{text}</span>;
}

/**
 * An effect (Look, "Effects"): a small rounded chip, a bonus in green ("+10 % group") and aging in amber ("−25 % aged"),
 * with its detail in small grey text after it ("3 runners").
 */
export function EffectChip({ effect }: { effect: Effect }) {
  return (
    <span class="effect">
      {effect.text ? <span class={`effect-chip effect-${effect.kind}`}>{effect.text}</span> : null}
      {effect.detail ? <span class="effect-detail">{effect.detail}</span> : null}
    </span>
  );
}

/** [effects] in one wrapping row of chips; nothing when there are none. */
export function EffectChips({ effects }: { effects: (Effect | null)[] }) {
  const shown = effects.filter((e): e is Effect => e != null);
  if (!shown.length) return null;
  return (
    <div class="effects">
      {shown.map((e) => (
        <EffectChip key={`${e.kind}-${e.text ?? ""}-${e.detail ?? ""}`} effect={e} />
      ))}
    </div>
  );
}

/** A question before something that cannot be undone or that asks the server: Cancel and [confirm]. */
export function ConfirmSheet({
  title,
  confirm,
  danger = false,
  busy = false,
  onConfirm,
  onCancel,
  children,
}: {
  title: string;
  confirm: string;
  danger?: boolean;
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
  children?: ComponentChildren;
}) {
  // While busy, Escape does nothing (rather than letting the screen behind go back)
  useEscape(busy ? () => {} : onCancel);
  return (
    <div class="sheet-backdrop" onClick={(e) => e.target === e.currentTarget && !busy && onCancel()}>
      <div class="sheet" role="alertdialog" aria-label={title}>
        <h2>{title}</h2>
        {children}
        <div class="sheet-actions">
          <button class="secondary-button" disabled={busy} onClick={onCancel}>
            Cancel
          </button>
          <button class={danger ? "danger-button" : "primary-button"} disabled={busy} onClick={onConfirm}>
            {confirm}
          </button>
        </div>
      </div>
    </div>
  );
}

/** Whose data the map shows. */
export function MapAttribution() {
  return (
    <a
      class="map-attribution"
      href="https://www.openstreetmap.org/copyright"
      target="_blank"
      rel="noreferrer"
      aria-label="Map data by OpenStreetMap contributors"
    >
      © OpenStreetMap
    </a>
  );
}

/** A number over what it counts. */
export function FigureText({ figure }: { figure: { value: string; label: string } }) {
  return (
    <span class="figure">
      <strong>{figure.value}</strong> <span>{figure.label}</span>
    </span>
  );
}

/** [owner] as a big face on their card: the initial of [name] in their colour. */
export function Face({ owner, name, size }: { owner: Owner; name: string; size: number }) {
  return (
    <span
      class="face"
      style={{
        background: owner.color.base,
        color: owner.color.badgeText,
        width: `${size}px`,
        height: `${size}px`,
        fontSize: `${Math.round(size * 0.47)}px`,
      }}
      aria-hidden="true"
    >
      {initialOf(name)}
    </span>
  );
}

/**
 * A card over the map: at the bottom on a phone, in the column beside the map on a wide window. What it is shows at a
 * glance (concept, Look > Dock): a [kind] "person" or "land" has its [art] (a face, the land's shape) breaking out of
 * the top, next to its [head], with [under] in the coloured top of a person; a "run" is a sheet of its own with Back
 * ([onBack]), [tools] and its X above it.
 */
export function MapPanel({
  wide,
  label,
  kind = "plain",
  art,
  head,
  under,
  tint,
  tools,
  onClose,
  onBack,
  cardRef,
  children,
}: {
  wide: boolean;
  label: string;
  kind?: "plain" | "run" | "person" | "land" | "landmark";
  art?: ComponentChildren;
  head?: ComponentChildren;
  under?: ComponentChildren;
  /** The background of the top. */
  tint?: string;
  tools?: ComponentChildren;
  onClose: () => void;
  onBack?: () => void;
  cardRef?: Ref<HTMLDivElement>;
  children: ComponentChildren;
}) {
  const close = (
    <button class="icon-button" onClick={onClose} aria-label="Close">
      <Icon name="close" size={22} />
    </button>
  );
  const bar =
    kind === "run" ? (
      <div class="card-tools">
        {onBack ? (
          <button class="icon-button" onClick={onBack} aria-label="Back">
            <Icon name="back" size={24} />
          </button>
        ) : null}
        <span class="grow" />
        {tools}
        {close}
      </div>
    ) : null;
  return (
    <>
      {wide ? null : bar}
      <div class={wide ? "map-panel" : `card-area card-area-${kind}`} ref={cardRef}>
        <div class={`card map-card card-${kind}`} role="region" aria-label={label}>
          {wide ? bar : null}
          {kind === "run" ? (
            head
          ) : (
            <div class="card-top" style={tint ? { background: tint } : undefined}>
              {art}
              <div class={`card-head${art ? " beside-art" : ""}`}>
                <div class="panel-head">{head}</div>
                {close}
              </div>
              {under}
            </div>
          )}
          {/* A run's card scrolls whole, a person's in its list; of the others what is below the top, its X in sight */}
          {kind === "run" || kind === "person" ? children : <div class="card-body">{children}</div>}
        </div>
        {wide || kind === "run" ? null : <MapAttribution />}
      </div>
    </>
  );
}

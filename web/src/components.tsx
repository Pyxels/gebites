// Small pieces the screens share: icons, the header of a full screen, colour chips, rank circles, landmark icons.
import type { ComponentChildren } from "preact";
import { LANDMARK_ICONS, UI_ICONS, type IconPath } from "./icons.gen";
import { chipInitials } from "./format";
import { PLAYER_COLORS, playerColor, UNHELD_LANDMARK_FILL } from "./palette";
import type { Owner } from "./owners";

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

/** A full screen with a Back button and a title, its content scrolling below. */
export function Screen({
  title,
  onBack,
  action,
  children,
}: {
  title: string;
  onBack: () => void;
  action?: ComponentChildren;
  children: ComponentChildren;
}) {
  return (
    <div class="screen">
      <header class="screen-header">
        <button class="icon-button" onClick={onBack} aria-label="Back">
          <Icon name="back" size={24} />
        </button>
        <h1>{title}</h1>
        <div class="screen-action">{action}</div>
      </header>
      <main class="screen-body">{children}</main>
    </div>
  );
}

/** A rank in a circle of the player's colour. */
export function RankCircle({ rank, owner }: { rank: number; owner: Owner }) {
  return (
    <span class="rank" style={{ background: owner.color.base, color: owner.color.badgeText }}>
      {rank}
    </span>
  );
}

/**
 * The colour chips: one per palette colour, [selected] ringed; [usedBy] (names per colour) shows who uses which by
 * initials, as the app's settings do.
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
export function Toast({ text }: { text: string | null }) {
  if (!text) return null;
  return (
    <div class="toast" role="status">
      {text}
    </div>
  );
}

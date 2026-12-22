// The map's images, drawn on a canvas as the app draws its bitmaps (app/.../ui/map/BadgeIcons.kt, StripePatterns.kt
// and LandmarkMarkers.kt): sizes in CSS pixels, drawn at the device pixel ratio.
import { LANDMARK_ICONS, UI_ICONS, type IconPath } from "../icons.gen";
import { INK, lighten, UNHELD_LANDMARK_FILL } from "../palette";
import { groupSegments, YOU, type Owner, type OwnerGroup } from "../owners";
import { initialOf } from "../format";

/** rgba(27, 36, 64, 0.15): the flat badge shadow of the Board look. */
const SHADOW = "rgba(27, 36, 64, 0.15)";
const WHITE = "#FFFFFF";
const FONT = "Nunito, sans-serif";

export interface MapImage {
  data: ImageData;
  pixelRatio: number;
}

function canvas(width: number, height: number): [CanvasRenderingContext2D, number, HTMLCanvasElement] {
  const ratio = Math.max(1, Math.min(3, window.devicePixelRatio || 1));
  const c = document.createElement("canvas");
  c.width = Math.ceil(width * ratio);
  c.height = Math.ceil(height * ratio);
  const ctx = c.getContext("2d")!;
  ctx.scale(ratio, ratio);
  return [ctx, ratio, c];
}

function image(ctx: CanvasRenderingContext2D, ratio: number, c: HTMLCanvasElement): MapImage {
  return { data: ctx.getImageData(0, 0, c.width, c.height), pixelRatio: ratio };
}

function roundRect(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number) {
  ctx.beginPath();
  ctx.roundRect(x, y, w, h, r);
}

/** Text centred at (x, mid) vertically by its glyph box, as the app centres on ascent and descent. */
function centredText(ctx: CanvasRenderingContext2D, text: string, x: number, mid: number) {
  ctx.textAlign = "center";
  ctx.textBaseline = "alphabetic";
  const m = ctx.measureText(text);
  const ascent = m.fontBoundingBoxAscent ?? m.actualBoundingBoxAscent;
  const descent = m.fontBoundingBoxDescent ?? m.actualBoundingBoxDescent;
  ctx.fillText(text, x, mid + (ascent - descent) / 2);
}

/** A solo badge: a "You" pill for me, a circle with the initial for others; white border, flat shadow below. */
export function soloBadge(owner: Owner): MapImage {
  const text = owner.isMe ? YOU : initialOf(owner.name);
  const font = owner.isMe ? `800 14px ${FONT}` : `900 15px ${FONT}`;
  const height = owner.isMe ? 34 : 38;
  const [probe] = canvas(1, 1);
  probe.font = font;
  const width = owner.isMe ? probe.measureText(text).width + 28 : height;
  const shadow = 3;
  const border = 3;
  const r = height / 2;
  const [ctx, ratio, c] = canvas(width, height + shadow);
  ctx.fillStyle = SHADOW;
  roundRect(ctx, 0, shadow, width, height, r);
  ctx.fill();
  ctx.fillStyle = WHITE;
  roundRect(ctx, 0, 0, width, height, r);
  ctx.fill();
  ctx.fillStyle = owner.color.base;
  roundRect(ctx, border, border, width - 2 * border, height - 2 * border, r - border);
  ctx.fill();
  ctx.font = font;
  ctx.fillStyle = owner.color.badgeText;
  centredText(ctx, text, width / 2, height / 2);
  return image(ctx, ratio, c);
}

/** A co-owner badge: a pill with a segment per member in its colour and a "+" on the white seams ("You+T"). */
export function groupBadge(group: OwnerGroup): MapImage {
  if (group.members.length === 1) return soloBadge(group.members[0]!);
  const texts = groupSegments(group.members);
  const first = group.members[0]!;
  const colors: [string, string][] =
    texts.length < group.members.length
      ? [
          [first.color.base, first.color.badgeText],
          [WHITE, INK],
        ]
      : group.members.map((m) => [m.color.base, m.color.badgeText]);
  const font = `900 14px ${FONT}`;
  const plusFont = `900 11px ${FONT}`;
  const height = 34;
  const border = 3;
  const seam = 10;
  const pad = 9;
  const inner = height - 2 * border;
  const [probe] = canvas(1, 1);
  probe.font = font;
  const widths = texts.map((t) => Math.max(probe.measureText(t).width + 2 * pad, inner));
  const width = 2 * border + widths.reduce((a, b) => a + b, 0) + seam * (texts.length - 1);
  const shadow = 3;
  const r = height / 2;
  const [ctx, ratio, c] = canvas(width, height + shadow);
  ctx.fillStyle = SHADOW;
  roundRect(ctx, 0, shadow, width, height, r);
  ctx.fill();
  ctx.fillStyle = WHITE;
  roundRect(ctx, 0, 0, width, height, r);
  ctx.fill();
  ctx.save();
  roundRect(ctx, border, border, width - 2 * border, height - 2 * border, r - border);
  ctx.clip();
  let x = border;
  texts.forEach((text, k) => {
    const [base, ink] = colors[k]!;
    const w = widths[k]!;
    ctx.fillStyle = base;
    ctx.fillRect(x, border, w, height - 2 * border);
    ctx.font = font;
    ctx.fillStyle = ink;
    centredText(ctx, text, x + w / 2, height / 2);
    x += w;
    if (k < texts.length - 1) {
      ctx.font = plusFont;
      ctx.fillStyle = INK;
      centredText(ctx, "+", x + seam / 2, height / 2);
      x += seam;
    }
  });
  ctx.restore();
  return image(ctx, ratio, c);
}

/** The width of one owner's stripe. */
const BAND = 8;

/** 45 degree stripes in the members' pastel colours, one band each, in a seamless square tile. */
export function stripes(group: OwnerGroup, white = 0): MapImage {
  const colors = group.members.map((m) => lighten(m.color.pastel, white));
  const side = BAND * colors.length;
  const [ctx, ratio, c] = canvas(side, side);
  let k = 0;
  for (let at = 0; at < 2 * side; at += BAND, k++) {
    ctx.fillStyle = colors[k % colors.length]!;
    ctx.beginPath();
    ctx.moveTo(at, 0);
    ctx.lineTo(at + BAND, 0);
    ctx.lineTo(at + BAND - side, side);
    ctx.lineTo(at - side, side);
    ctx.closePath();
    ctx.fill();
  }
  return image(ctx, ratio, c);
}

/** The look of a landmark marker; see app/.../ui/LandmarkView.kt. */
export interface Marker {
  icon: string;
  /** One pie slice each, clockwise from the top. */
  fills: string[];
  ink: string;
  halo: boolean;
  /** A pending proposal: hollow, a ring in [ink]. */
  pending: boolean;
  /** Its holding has a photo (rule 38): a camera dot on the rim. */
  photo: boolean;
}

/** The marker of a landmark held by [holders] (none: nobody, grey), with the camera dot when it has a [photo]. */
export function markerOf(icon: string, holders: Owner[], photo = false): Marker {
  const known = icon in LANDMARK_ICONS ? icon : "unknown";
  if (holders.length === 0)
    return { icon: known, fills: [UNHELD_LANDMARK_FILL], ink: WHITE, halo: false, pending: false, photo };
  const inks = [...new Set(holders.map((h) => h.color.badgeText))];
  return {
    icon: known,
    fills: holders.map((h) => h.color.base),
    ink: inks.length === 1 ? inks[0]! : WHITE,
    halo: inks.length > 1,
    pending: false,
    photo,
  };
}

export function pendingMarkerOf(icon: string): Marker {
  const known = icon in LANDMARK_ICONS ? icon : "unknown";
  return { icon: known, fills: [WHITE], ink: UNHELD_LANDMARK_FILL, halo: false, pending: true, photo: false };
}

/** The image name of a marker look: each look is drawn once. */
export function markerImageId(m: Marker): string {
  return [
    "landmark",
    m.icon,
    ...m.fills,
    m.ink,
    m.halo ? "halo" : "",
    m.pending ? "pending" : "",
    m.photo ? "photo" : "",
  ].join("-");
}

/** Draws [paths] (a 24 x 24 icon) at (x, y) [size] wide in [color]. */
export function drawIcon(
  ctx: CanvasRenderingContext2D,
  paths: IconPath[],
  x: number,
  y: number,
  size: number,
  color: string,
) {
  ctx.save();
  ctx.translate(x, y);
  ctx.scale(size / 24, size / 24);
  for (const p of paths) {
    const path = new Path2D(p.d);
    if (p.fill) {
      ctx.fillStyle = color;
      ctx.fill(path);
    }
    if (p.stroke) {
      ctx.strokeStyle = color;
      ctx.lineWidth = p.stroke;
      ctx.lineCap = p.cap as CanvasLineCap;
      ctx.lineJoin = p.join as CanvasLineJoin;
      ctx.stroke(path);
    }
  }
  ctx.restore();
}

const HALO_OFFSETS = [-1, 0, 1].flatMap((dx) => [-1, 0, 1].map((dy) => [dx, dy])).filter(([x, y]) => x || y);

/** The photo dot on a marker's rim: its radius and its camera's size. */
const PHOTO_DOT_RADIUS = 7;
const PHOTO_DOT_ICON = 9.5;
/** The room the photo dot needs past the marker's square: it reaches 18 × (√½ - 1) + 7, about 1.7, past it. */
const PHOTO_DOT_PAD = 2;

/**
 * A landmark marker: a circle in the holder's colour (co-owners in pie slices), white border, icon in the middle; for
 * a photo a white camera on a dark dot centred on the rim at the top right (45°), so it covers little of the icon,
 * with room around the marker the same on every side so its centre (the anchor) stays.
 */
export function marker(m: Marker): MapImage {
  const size = 36;
  const border = 3;
  const shadow = 3;
  const icon = 20;
  const pad = m.photo ? PHOTO_DOT_PAD : 0;
  const [ctx, ratio, c] = canvas(size + 2 * pad, size + shadow + 2 * pad);
  ctx.translate(pad, pad);
  const r = size / 2;
  ctx.fillStyle = SHADOW;
  ctx.beginPath();
  ctx.arc(r, r + shadow, r, 0, 2 * Math.PI);
  ctx.fill();
  ctx.fillStyle = m.pending ? m.ink : WHITE;
  ctx.beginPath();
  ctx.arc(r, r, r, 0, 2 * Math.PI);
  ctx.fill();
  const sweep = (2 * Math.PI) / m.fills.length;
  m.fills.forEach((fill, i) => {
    ctx.fillStyle = fill;
    ctx.beginPath();
    if (m.fills.length === 1) {
      ctx.arc(r, r, r - border, 0, 2 * Math.PI);
    } else {
      const from = -Math.PI / 2 + i * sweep;
      ctx.moveTo(r, r);
      ctx.arc(r, r, r - border, from, from + sweep);
      ctx.closePath();
    }
    ctx.fill();
  });
  const paths = LANDMARK_ICONS[m.icon] ?? LANDMARK_ICONS.unknown!;
  const inset = (size - icon) / 2;
  if (m.halo) for (const [dx, dy] of HALO_OFFSETS) drawIcon(ctx, paths, inset + dx!, inset + dy!, icon, INK);
  drawIcon(ctx, paths, inset, inset, icon, m.ink);
  if (m.photo) {
    const cx = r + r * Math.SQRT1_2;
    const cy = r - r * Math.SQRT1_2;
    ctx.fillStyle = WHITE;
    ctx.beginPath();
    ctx.arc(cx, cy, PHOTO_DOT_RADIUS, 0, 2 * Math.PI);
    ctx.fill();
    ctx.fillStyle = INK;
    ctx.beginPath();
    ctx.arc(cx, cy, PHOTO_DOT_RADIUS - 1.5, 0, 2 * Math.PI);
    ctx.fill();
    const half = PHOTO_DOT_ICON / 2;
    drawIcon(ctx, UI_ICONS.photo ?? [], cx - half, cy - half, PHOTO_DOT_ICON, WHITE);
  }
  return image(ctx, ratio, c);
}

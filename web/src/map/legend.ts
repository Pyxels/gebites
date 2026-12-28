// The samples of "How it works"'s map legend (app/.../ui/HowItWorksScreen.kt's Legend): a little piece of map each,
// drawn with the map's own names and stripes and its line widths.
import { GLOW_OPACITY, GLOW_WIDTH, MAP_GROUND } from "../palette";
import { groupKey, type Owner, type OwnerGroup } from "../owners";
import { landName, stripes, type MapImage } from "./images";

/** What a sample shows: my land, land shared with another player, another's land tapped. */
export type LegendKind = "land" | "shared" | "selected";

export const SAMPLE_WIDTH = 116;
export const SAMPLE_HEIGHT = 80;

/** As the map's territory layers: the fill's opacity, the owner's edge, the tapped land's outline. */
const LAND_OPACITY = 0.88;
const EDGE_WIDTH = 2;
const SELECTED_WIDTH = 4;
const STREET_WIDTH = 4;
const WHITE = "#FFFFFF";

/** A piece of land: a five-corner shape, in parts of the sample's size. */
const CORNERS: [number, number][] = [
  [0.12, 0.3],
  [0.5, 0.1],
  [0.9, 0.24],
  [0.86, 0.86],
  [0.18, 0.88],
];

/** [image] (made at its pixel ratio) as a canvas to draw from. */
function source(image: MapImage): HTMLCanvasElement | null {
  const c = document.createElement("canvas");
  c.width = image.data.width;
  c.height = image.data.height;
  const ctx = c.getContext("2d");
  if (!ctx) return null;
  ctx.putImageData(image.data, 0, 0);
  return c;
}

function landPath(ctx: CanvasRenderingContext2D) {
  ctx.beginPath();
  CORNERS.forEach(([x, y], i) => {
    if (i === 0) ctx.moveTo(x * SAMPLE_WIDTH, y * SAMPLE_HEIGHT);
    else ctx.lineTo(x * SAMPLE_WIDTH, y * SAMPLE_HEIGHT);
  });
  ctx.closePath();
}

function stroke(ctx: CanvasRenderingContext2D, color: string, width: number) {
  landPath(ctx);
  ctx.strokeStyle = color;
  ctx.lineWidth = width;
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  ctx.stroke();
}

/** The name in the middle of the land, a little low as on the map. */
function name(ctx: CanvasRenderingContext2D, image: MapImage) {
  const c = source(image);
  if (!c) return;
  const w = c.width / image.pixelRatio;
  const h = c.height / image.pixelRatio;
  ctx.drawImage(c, (SAMPLE_WIDTH - w) / 2, (SAMPLE_HEIGHT - h) / 2 + 2, w, h);
}

/**
 * Draws the sample of [kind] on [canvas] for [me] and [other] (another player in another colour): the ground with a
 * street, the land filled (pastel or striped) with its glow and owner's edge, the tapped outline, the name.
 */
export function drawLegendSample(canvas: HTMLCanvasElement, kind: LegendKind, me: Owner, other: Owner) {
  const ctx = canvas.getContext("2d");
  if (!ctx) return;
  const ratio = Math.max(1, Math.min(3, window.devicePixelRatio || 1));
  canvas.width = Math.ceil(SAMPLE_WIDTH * ratio);
  canvas.height = Math.ceil(SAMPLE_HEIGHT * ratio);
  ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
  ctx.fillStyle = MAP_GROUND;
  ctx.fillRect(0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT);
  // A street under the land, as on the map
  ctx.beginPath();
  ctx.moveTo(0, SAMPLE_HEIGHT * 0.92);
  ctx.lineTo(SAMPLE_WIDTH, SAMPLE_HEIGHT * 0.18);
  ctx.strokeStyle = WHITE;
  ctx.lineWidth = STREET_WIDTH;
  ctx.lineCap = "round";
  ctx.stroke();

  const group: OwnerGroup = { key: groupKey([me.id, other.id]), members: [me, other] };
  const owner = kind === "land" ? me : other;
  ctx.globalAlpha = LAND_OPACITY;
  landPath(ctx);
  if (kind === "shared") {
    const tile = stripes(group);
    const c = source(tile);
    const pattern = c ? ctx.createPattern(c, "repeat") : null;
    pattern?.setTransform(new DOMMatrix().scale(1 / tile.pixelRatio));
    ctx.fillStyle = pattern ?? me.color.pastel;
  } else {
    ctx.fillStyle = owner.color.pastel;
  }
  ctx.fill();
  ctx.globalAlpha = 1;
  ctx.globalAlpha = GLOW_OPACITY;
  stroke(ctx, kind === "shared" ? me.color.base : owner.color.base, GLOW_WIDTH);
  ctx.globalAlpha = 1;
  // The edge is in the first owner's colour, as the map's territory-edge
  stroke(ctx, kind === "shared" ? me.color.base : owner.color.base, EDGE_WIDTH);
  if (kind === "selected") stroke(ctx, owner.color.base, SELECTED_WIDTH);
  name(ctx, kind === "shared" ? landName(group) : landName({ key: owner.id, members: [owner] }));
}

// What the recap's story draws: the month's land, a picture per award and the confetti, each as of a time [t] (ms after
// its page opened), so a page that is told, or reduced motion, just draws its last picture. The app draws the same
// (app ui/RecapDrawing.kt).
import type { Owner } from "./owners";
import { easeOut, overshoot, progress, REVEAL_MS, STILL_MS } from "./story";
import type { SketchDto } from "./types";

/** What the winner's colours are before the reveal. */
const HIDDEN = "#CBD5E1";
const HIDDEN_DARK = "#7B8499";
const WHITE = "#FFFFFF";
const INK = "#1B2440";
const STEM = "#166534";

/** What a picture is drawn with: [winners] (all of a tie, both of a team), whom a thief took [from] and the [sketch]. */
export interface AwardScene {
  kind: string;
  winners: Owner[];
  from: Owner | null;
  sketch: SketchDto | null;
}

type Ctx = CanvasRenderingContext2D;
type Point = [number, number];

/** A steady made-up number (0 to 1) for piece [i]: the same in every frame. */
export function scatter(i: number, salt: number): number {
  const x = Math.sin(i * 127.1 + salt * 311.7) * 43758.5453;
  return x - Math.floor(x);
}

function circle(c: Ctx, x: number, y: number, r: number, fill: string) {
  c.beginPath();
  c.arc(x, y, Math.max(0, r), 0, 2 * Math.PI);
  c.fillStyle = fill;
  c.fill();
}

/** A ring growing out of [x], [y] and fading, [f] of the way. */
function pulse(c: Ctx, x: number, y: number, reach: number, f: number, color: string) {
  if (f <= 0 || f >= 1) return;
  c.globalAlpha = 1 - f;
  c.beginPath();
  c.arc(x, y, reach * easeOut(f), 0, 2 * Math.PI);
  c.lineWidth = 5 * (1 - f) + 1;
  c.strokeStyle = color;
  c.stroke();
  c.globalAlpha = 1;
}

function ringsPath(rings: number[][]): Path2D {
  const path = new Path2D();
  for (const ring of rings) {
    for (let i = 0; i + 1 < ring.length; i += 2) {
      if (i === 0) path.moveTo(ring[0]!, ring[1]!);
      else path.lineTo(ring[i]!, ring[i + 1]!);
    }
    path.closePath();
  }
  return path;
}

/** Where a sketch goes in a picture of [w] x [h] with [room] around it. */
export function fit(sketch: SketchDto, w: number, h: number, room: number): { scale: number; x: number; y: number } {
  const scale = Math.min((w - 2 * room) / sketch.width, (h - 2 * room) / sketch.height);
  return { scale, x: (w - sketch.width * scale) / 2, y: (h - sketch.height * scale) / 2 };
}

/** The month's land and when its claims stamp in, one after the other whatever their number. */
export const OPENING_START_MS = 300;
export const OPENING_SPREAD_MS = 1900;
const STAMP_MS = 300;

const sketchPaths = new WeakMap<SketchDto, { path: Path2D; x: number; y: number }[]>();

function pathsOf(sketch: SketchDto) {
  let paths = sketchPaths.get(sketch);
  if (!paths) {
    paths = sketch.shapes.map((s) => {
      const outer = s.rings[0] ?? [];
      const xs = outer.filter((_, i) => i % 2 === 0);
      const ys = outer.filter((_, i) => i % 2 === 1);
      const middle = (v: number[]) => (Math.min(...v) + Math.max(...v)) / 2;
      return { path: ringsPath(s.rings), x: middle(xs), y: middle(ys) };
    });
    sketchPaths.set(sketch, paths);
  }
  return paths;
}

export function drawOpening(
  c: Ctx,
  w: number,
  h: number,
  t: number,
  sketch: SketchDto,
  ownerOf: (id: string) => Owner,
) {
  const { scale, x, y } = fit(sketch, w, h, 0);
  c.save();
  c.translate(x, y);
  c.scale(scale, scale);
  const step = OPENING_SPREAD_MS / Math.max(1, sketch.shapes.length);
  pathsOf(sketch).forEach((p, i) => {
    const f = progress(t, OPENING_START_MS + i * step, STAMP_MS);
    if (f <= 0) return;
    const color = ownerOf(sketch.shapes[i]!.playerId).color;
    const size = 1 + 0.35 * (1 - easeOut(f));
    c.save();
    c.globalAlpha = f;
    c.translate(p.x, p.y);
    c.scale(size, size);
    c.translate(-p.x, -p.y);
    c.fillStyle = color.pastel;
    c.fill(p.path, "evenodd");
    // A white rim, then the edge land has on the map
    c.lineJoin = "round";
    c.lineWidth = 5 / scale;
    c.strokeStyle = WHITE;
    c.stroke(p.path);
    c.lineWidth = 1.75 / scale;
    c.strokeStyle = color.base;
    c.stroke(p.path);
    c.restore();
  });
  c.restore();
}

/** The picture of an award, as of [t]. */
export function drawAward(c: Ctx, w: number, h: number, t: number, scene: AwardScene) {
  c.save();
  switch (scene.kind) {
    case "bite":
      drawBite(c, w, h, t, scene);
      break;
    case "thief":
      drawThief(c, w, h, t, scene);
      break;
    case "explorer":
      drawExplorer(c, w, h, t, scene);
      break;
    case "gardener":
      drawGardener(c, w, h, t, scene);
      break;
    case "landmarks":
      drawLandmarks(c, w, h, t, scene);
      break;
    case "circle":
      drawCircle(c, w, h, t, scene);
      break;
    case "team":
      drawTeam(c, w, h, t, scene);
      break;
  }
  c.restore();
}

/** A round loop for a bite whose land is not known (an older server). */
const ROUND: SketchDto = {
  width: 1000,
  height: 1000,
  shapes: [
    {
      playerId: "",
      rings: [
        Array.from({ length: 48 }, (_, i) => {
          const a = (i * Math.PI) / 24;
          const r = 400 + 50 * Math.sin(3 * a);
          return [Math.round(500 + r * Math.cos(a)), Math.round(500 + r * Math.sin(a))];
        }).flat(),
      ],
    },
  ],
};

/** Whose land [sketch] is: of a tie it draws one winner's. */
function runnerOf(scene: AwardScene, sketch: SketchDto): Owner {
  return scene.winners.find((o) => o.id === sketch.shapes[0]!.playerId) ?? scene.winners[0]!;
}

/** Biggest bite: the loop is run once around, then its land falls in. */
function drawBite(c: Ctx, w: number, h: number, t: number, scene: AwardScene) {
  const sketch = scene.sketch?.shapes.length ? scene.sketch : ROUND;
  const winner = runnerOf(scene, sketch);
  const { scale, x, y } = fit(sketch, w, h, 6);
  const rings = sketch.shapes[0]!.rings;
  const land = progress(t, REVEAL_MS, 450);
  const size = land > 0 ? scale * (1 + 0.18 * (1 - overshoot(land))) : scale;
  const at = (px: number, py: number): Point => [
    w / 2 + (px * scale + x - w / 2) * (size / scale),
    h / 2 + (py * scale + y - h / 2) * (size / scale),
  ];
  if (land > 0) {
    c.save();
    c.globalAlpha = Math.min(1, land * 2);
    c.translate(...at(0, 0));
    c.scale(size, size);
    const path = ringsPath(rings);
    c.fillStyle = winner.color.base;
    c.fill(path, "evenodd");
    c.lineWidth = 4 / size;
    c.lineJoin = "round";
    c.strokeStyle = WHITE;
    c.stroke(path);
    c.restore();
    pulse(c, w / 2, h / 2, Math.max(w, h) * 0.6, progress(t, REVEAL_MS, 700), winner.color.base);
    return;
  }
  // The longest ring, as far as it has been run
  const ring = rings.reduce((a, b) => (b.length > a.length ? b : a));
  const points: Point[] = [];
  for (let i = 0; i + 1 < ring.length; i += 2) points.push(at(ring[i]!, ring[i + 1]!));
  points.push(points[0]!);
  drawRunner(c, along(points, easeOut(progress(t, 250, REVEAL_MS - 350))));
}

/** The way run so far, its runner at the end. */
function drawRunner(c: Ctx, run: Point[]) {
  c.beginPath();
  run.forEach(([px, py], i) => (i ? c.lineTo(px, py) : c.moveTo(px, py)));
  c.lineWidth = 5;
  c.lineCap = "round";
  c.lineJoin = "round";
  c.strokeStyle = HIDDEN_DARK;
  c.stroke();
  const [hx, hy] = run[run.length - 1]!;
  circle(c, hx, hy, 9, WHITE);
  circle(c, hx, hy, 6, INK);
}

/** A round loop in the circle of its distance, for a run whose land is not known. */
const ROUND_IN_CIRCLE: SketchDto = { ...ROUND, circle: { x: 500, y: 500, r: 480 } };

/** Full circle: the circle of the run's distance is run once around, then the land the run got comes down inside it. */
function drawCircle(c: Ctx, w: number, h: number, t: number, scene: AwardScene) {
  const sketch = scene.sketch?.shapes.length && scene.sketch.circle ? scene.sketch : ROUND_IN_CIRCLE;
  const color = runnerOf(scene, sketch).color.base;
  const { scale, x, y } = fit(sketch, w, h, 6);
  const [mx, my, r] = [x + sketch.circle!.x * scale, y + sketch.circle!.y * scale, sketch.circle!.r * scale];
  const land = progress(t, REVEAL_MS, 450);
  if (land <= 0) {
    const f = easeOut(progress(t, 250, REVEAL_MS - 350));
    const steps = Math.max(1, Math.ceil(f * 72));
    drawRunner(
      c,
      Array.from({ length: steps + 1 }, (_, i): Point => {
        const a = (f * i * 2 * Math.PI) / steps - Math.PI / 2;
        return [mx + r * Math.cos(a), my + r * Math.sin(a)];
      }),
    );
    return;
  }
  c.save();
  c.globalAlpha = 0.6 * land;
  circle(c, mx, my, r, WHITE);
  c.globalAlpha = 1;
  c.beginPath();
  c.arc(mx, my, r, 0, 2 * Math.PI);
  c.setLineDash([9, 7]);
  c.lineWidth = 3.5;
  c.strokeStyle = HIDDEN_DARK;
  c.stroke();
  c.restore();
  c.save();
  c.globalAlpha = Math.min(1, land * 2);
  const size = scale * (1 + 0.18 * (1 - overshoot(land)));
  c.translate(mx, my);
  c.scale(size, size);
  c.translate(-sketch.circle!.x, -sketch.circle!.y);
  c.fillStyle = color;
  c.strokeStyle = WHITE;
  c.lineWidth = 3 / size;
  c.lineJoin = "round";
  for (const p of pathsOf(sketch)) {
    c.fill(p.path, "evenodd");
    c.stroke(p.path);
  }
  c.restore();
  pulse(c, mx, my, Math.max(w, h) * 0.6, progress(t, REVEAL_MS, 700), color);
}

/** The start of the line through [points], [f] of its length. */
export function along(points: Point[], f: number): Point[] {
  const lengths = points.slice(1).map((p, i) => Math.hypot(p[0] - points[i]![0], p[1] - points[i]![1]));
  let left = lengths.reduce((a, b) => a + b, 0) * f;
  const out: Point[] = [points[0]!];
  for (let i = 0; i < lengths.length && left > 0; i++) {
    const a = points[i]!;
    const b = points[i + 1]!;
    const k = Math.min(1, left / (lengths[i] || 1));
    out.push([a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k]);
    left -= lengths[i]!;
  }
  return out;
}

/** Land thief: tiles of others' land tremble, then flip to the thief's colour in a wave. */
function drawThief(c: Ctx, w: number, h: number, t: number, scene: AwardScene) {
  const cols = 8;
  const rows = 4;
  const size = Math.min(w / cols, h / rows);
  const left = (w - size * cols) / 2;
  const top = (h - size * rows) / 2;
  const fear = progress(t, 700, REVEAL_MS - 700) * (t < REVEAL_MS ? 1 : 0);
  for (let r = 0; r < rows; r++) {
    for (let k = 0; k < cols; k++) {
      const i = r * cols + k;
      const winner = scene.winners[i % scene.winners.length]!;
      const pop = overshoot(progress(t, 100 + scatter(i, 1) * 400, 300));
      const flip = progress(t, REVEAL_MS + (k + r) * 55, 320);
      const turn = Math.abs(Math.cos(flip * Math.PI));
      const shake = fear * 2.5;
      const x = left + (k + 0.5) * size + Math.sin(t / 22 + i * 2) * shake;
      const y = top + (r + 0.5) * size + Math.cos(t / 19 + i * 3) * shake;
      const side = size * 0.88 * Math.max(0, pop);
      c.fillStyle = flip >= 0.5 ? winner.color.base : (scene.from?.color.pastel ?? HIDDEN);
      c.beginPath();
      c.roundRect(x - (side * turn) / 2, y - side / 2, side * turn, side, Math.min(side * 0.22, (side * turn) / 2));
      c.fill();
      if (flip >= 0.5 && scatter(i, 2) > 0.55) circle(c, x, y, size * 0.12 * turn, winner.color.pastel);
    }
  }
}

/** Explorer: a compass looks for its way through the fog, then the fog lifts from new land. */
function drawExplorer(c: Ctx, w: number, h: number, t: number, scene: AwardScene) {
  const winner = scene.winners[0]!;
  const lift = progress(t, REVEAL_MS, 900);
  const [mx, my] = [w / 2, h / 2];
  const reach = Math.hypot(w, h) / 2;
  if (lift > 0) {
    c.save();
    c.beginPath();
    c.roundRect(0, 0, w, h, 20);
    c.clip();
    c.globalAlpha = 0.55;
    circle(c, mx, my, reach * easeOut(lift), WHITE);
    c.restore();
    for (let i = 0; i < 3; i++) pulse(c, mx, my, reach, progress(t, REVEAL_MS + i * 180, 900), winner.color.base);
  }
  const gap = 26;
  for (let r = 0; r * gap < h; r++) {
    for (let k = 0; k * gap < w; k++) {
      const x = (k + 0.5) * gap;
      const y = (r + 0.5) * gap;
      const away = Math.hypot(x - mx, y - my) / reach;
      const gone = progress(lift, away * 0.7, 0.3);
      const come = progress(t, 100 + away * 400, 300);
      const drift = 1 + 0.12 * Math.sin(t / 260 + r + k * 1.7);
      c.globalAlpha = 0.75 * come * (1 - gone);
      if (c.globalAlpha > 0) circle(c, x, y, gap * 0.62 * drift, HIDDEN);
    }
  }
  c.globalAlpha = 1;
  // The compass: spins slower and slower until it points the way
  const size = Math.min(w, h) * 0.3 * overshoot(progress(t, 150, 400));
  const turn = (1 - easeOut(progress(t, 200, REVEAL_MS - 200))) * 14 + Math.PI / 5;
  circle(c, mx, my, size, WHITE);
  c.beginPath();
  c.arc(mx, my, Math.max(0, size), 0, 2 * Math.PI);
  c.lineWidth = 6;
  c.strokeStyle = lift > 0 ? winner.color.base : HIDDEN_DARK;
  c.stroke();
  c.translate(mx, my);
  c.rotate(turn);
  const needle = (dir: number, fill: string) => {
    c.beginPath();
    c.moveTo(0, -size * 0.9 * dir);
    c.lineTo(size * 0.2, 0);
    c.lineTo(-size * 0.2, 0);
    c.closePath();
    c.fillStyle = fill;
    c.fill();
  };
  needle(-1, HIDDEN);
  needle(1, INK);
}

/** Gardener: a row of seedlings comes up, then flowers around the winner's colour. */
function drawGardener(c: Ctx, w: number, h: number, t: number, scene: AwardScene) {
  const n = 7;
  const ground = h * 0.88;
  c.lineCap = "round";
  for (let i = 0; i < n; i++) {
    const x = (w * (i + 0.5)) / n;
    const tall = h * (0.42 + 0.26 * scatter(i, 3));
    const up = easeOut(progress(t, 200 + i * 130, 700)) * (0.6 + 0.4 * easeOut(progress(t, REVEAL_MS, 400)));
    const sway = Math.sin(t / 420 + i) * 5 * up * (1 - progress(t, STILL_MS - 900, 900));
    const topX = x + sway;
    const topY = ground - tall * up;
    if (up > 0) {
      c.beginPath();
      c.moveTo(x, ground);
      c.quadraticCurveTo(x, (ground + topY) / 2, topX, topY);
      c.lineWidth = 5;
      c.strokeStyle = STEM;
      c.stroke();
      const leaf = 15 * up;
      for (const side of [-1, 1]) {
        c.beginPath();
        c.ellipse(x + side * leaf * 0.8, ground - tall * up * 0.45, leaf, leaf * 0.45, side * -0.6, 0, 2 * Math.PI);
        c.fillStyle = "#4ADE80";
        c.fill();
      }
    }
    const bloom = overshoot(progress(t, REVEAL_MS + Math.abs(i - 3) * 90, 450));
    if (t > REVEAL_MS) {
      const r = Math.min(w / n, h * 0.3) * 0.24 * bloom;
      for (let k = 0; k < 6; k++) {
        const a = (k * Math.PI) / 3 + (1 - bloom) * 2;
        circle(c, topX + Math.cos(a) * r, topY + Math.sin(a) * r, r * 0.72, WHITE);
      }
      // A tie flowers in all its winners' colours
      circle(c, topX, topY, r * 0.62, scene.winners[i % scene.winners.length]!.color.base);
    } else if (up > 0) {
      circle(c, topX, topY, 6 * up, HIDDEN_DARK);
    }
  }
  c.beginPath();
  c.moveTo(w * 0.03, ground);
  c.lineTo(w * 0.97, ground);
  c.lineWidth = 7;
  c.strokeStyle = "#D6B08C";
  c.stroke();
}

/** Where the pins stand, as shares of the picture; the middle one is the tallest. */
const PINS: Point[] = [
  [0.12, 0.72],
  [0.88, 0.7],
  [0.31, 0.88],
  [0.7, 0.9],
  [0.5, 0.78],
];

/** Landmark keeper: pins drop onto the map one after the other, then light up. */
function drawLandmarks(c: Ctx, w: number, h: number, t: number, scene: AwardScene) {
  PINS.forEach(([px, py], i) => {
    const winner = scene.winners[i % scene.winners.length]!;
    const start = 150 + i * 260;
    const f = progress(t, start, 420);
    if (f <= 0) return;
    const tall = h * (i === PINS.length - 1 ? 0.62 : 0.4);
    const x = w * px;
    const y = h * py - (1 - bounce(f)) * h;
    const lit = t >= REVEAL_MS + i * 70;
    const hop = Math.sin(progress(t, REVEAL_MS + i * 70, 380) * Math.PI) * h * 0.1;
    pulse(c, x, h * py, w * 0.12, progress(t, start + 170, 450), HIDDEN_DARK);
    if (lit) pulse(c, x, h * py, w * 0.2, progress(t, REVEAL_MS + i * 70, 900), winner.color.base);
    const r = tall * 0.32;
    const headY = y - hop - tall + r;
    c.beginPath();
    c.arc(x, headY, r, Math.PI * 0.85, Math.PI * 0.15);
    c.quadraticCurveTo(x + r * 0.55, headY + r * 1.1, x, y - hop);
    c.quadraticCurveTo(
      x - r * 0.55,
      headY + r * 1.1,
      x + r * Math.cos(Math.PI * 0.85),
      headY + r * Math.sin(Math.PI * 0.85),
    );
    c.closePath();
    c.fillStyle = lit ? winner.color.base : HIDDEN_DARK;
    c.fill();
    circle(c, x, headY, r * 0.45, WHITE);
  });
}

/** Falls and bounces twice. */
export function bounce(f: number): number {
  if (f < 0.55) return (f / 0.55) ** 2;
  if (f < 0.82) return 1 - 0.16 * (1 - ((f - 0.685) / 0.135) ** 2);
  return 1 - 0.04 * (1 - ((f - 0.91) / 0.09) ** 2);
}

/** Dream team: two runners come from either side, meet in the middle, and are one team. */
function drawTeam(c: Ctx, w: number, h: number, t: number, scene: AwardScene) {
  const two = [scene.winners[0]!, scene.winners[1] ?? scene.winners[0]!];
  const run = progress(t, 200, REVEAL_MS - 200);
  const met = t >= REVEAL_MS;
  const size = Math.min(w * 0.16, h * 0.3);
  const path = (side: number, f: number): Point => [
    w / 2 + side * (w * 0.46 * (1 - f) + size * 0.9),
    h / 2 + side * Math.sin(f * Math.PI * 2) * h * 0.3,
  ];
  if (met) {
    for (let i = 0; i < 3; i++) {
      const color = two[i % 2]!.color.base;
      pulse(c, w / 2, h / 2, w * 0.5, progress(t, REVEAL_MS + i * 160, 850), color);
    }
  }
  const trail = 1 - progress(t, REVEAL_MS, 400);
  [-1, 1].forEach((side, i) => {
    c.globalAlpha = trail;
    for (let k = 1; k < 22; k++) {
      const f = k / 22;
      if (f >= run) break;
      circle(c, ...path(side, f), 3.5, HIDDEN_DARK);
    }
    c.globalAlpha = 1;
    const bump = Math.sin(progress(t, REVEAL_MS, 350) * Math.PI) * size * 0.35;
    const [x, y] = met ? [w / 2 + side * (size * 0.9 - bump), h / 2] : path(side, run);
    const r = met ? size * (0.55 + 0.45 * overshoot(progress(t, REVEAL_MS, 450))) : size * 0.55;
    circle(c, x, y, r + 4, WHITE);
    circle(c, x, y, r, met ? two[i]!.color.base : HIDDEN_DARK);
    c.fillStyle = met ? two[i]!.color.badgeText : WHITE;
    c.font = `900 ${Math.round(r * (met && two[i]!.isMe ? 0.62 : 0.95))}px Nunito, sans-serif`;
    c.textAlign = "center";
    c.textBaseline = "middle";
    c.fillText(met ? (two[i]!.isMe ? two[i]!.name : ([...two[i]!.name][0] ?? "").toUpperCase()) : "?", x, y + r * 0.06);
  });
}

/** Confetti in [colors] from the reveal on: thrown up from both lower corners, falling over the page. */
export function drawConfetti(c: Ctx, w: number, h: number, t: number, colors: string[], count: number) {
  const s = (t - REVEAL_MS) / 1000;
  const whole = (STILL_MS - REVEAL_MS) / 1000;
  if (s <= 0 || s >= whole) return;
  c.save();
  c.globalAlpha = 1 - progress(s, whole - 0.6, 0.6);
  for (let i = 0; i < count; i++) {
    const left = i % 2 === 0;
    const speed = 0.75 + 0.65 * scatter(i, 4);
    const x = (left ? 0 : w) + (left ? 1 : -1) * w * (0.1 + 0.75 * scatter(i, 5)) * easeOut(Math.min(1, s / 1.6));
    const y = h * (0.75 - 1.15 * speed * s + 0.62 * s * s) + Math.sin(s * 5 + i) * 6;
    c.save();
    c.translate(x, y);
    c.rotate(scatter(i, 6) * 6 + s * (scatter(i, 7) - 0.5) * 16);
    c.scale(1, Math.cos(s * 7 + i));
    c.fillStyle = colors[i % colors.length]!;
    c.fillRect(-5, -3.5, 10, 7);
    c.restore();
  }
  c.restore();
}

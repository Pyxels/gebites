// The new look of the map (concept, Look > Dock), laid over the board style the web app shares with the Android app
// (board-style.json): paler ground, thinner streets, and land with a soft glow in its owner's colour in place of the
// white border. It moves into the shared style when the app follows.
import type { StyleSpecification } from "maplibre-gl";
import { AGING_EDGE, GLOW_OPACITY, GLOW_WIDTH, MAP_GROUND } from "../palette";

/** Paint properties per layer, set over what the shared style says. */
const PAINT: Record<string, Record<string, unknown>> = {
  background: { "background-color": MAP_GROUND },
  "landcover-green": { "fill-color": "#E0F1DD" },
  "landuse-green": { "fill-color": "#E0F1DD" },
  park: { "fill-color": "#E0F1DD" },
  water: { "fill-color": "#D3E9FB" },
  waterway: { "line-color": "#D3E9FB" },
  "road-path": { "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 13, 0.4, 15, 1.4, 18, 5] },
  "road-minor": { "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 12, 0.5, 15, 3.5, 18, 14] },
  "road-major": { "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 8, 1, 12, 2.4, 15, 7, 18, 22] },
  // The white border: now a glow in the owner's colour
  "territory-line": {
    "line-color": ["get", "base"],
    "line-width": GLOW_WIDTH,
    "line-opacity": GLOW_OPACITY,
    "line-blur": 3,
  },
  // New land's border comes down as the glow it ends as
  "stamp-casing": {
    "line-color": ["get", "base"],
    "line-opacity": ["*", GLOW_OPACITY, ["to-number", ["get", "lo"], 0]],
    "line-blur": 3,
  },
};

/** [style] with the new look's paint; a layer the style does not have is left out. */
export function withLook(style: StyleSpecification): StyleSpecification {
  return {
    ...style,
    layers: style.layers.map((layer) =>
      PAINT[layer.id]
        ? ({ ...layer, paint: { ...("paint" in layer ? layer.paint : {}), ...PAINT[layer.id] } } as typeof layer)
        : layer,
    ),
  };
}

/**
 * [style] with the edge of my land about to age: dashed amber on white, over the land and what a story shows of it,
 * under the tracks and badges.
 */
export function withDueEdge(style: StyleSpecification): StyleSpecification {
  const layout = { "line-cap": "round", "line-join": "round" } as const;
  const edge: StyleSpecification["layers"] = [
    { id: "due-casing", type: "line", source: "due", layout, paint: { "line-color": "#FFFFFF", "line-width": 6 } },
    {
      id: "due-line",
      type: "line",
      source: "due",
      layout,
      paint: { "line-color": AGING_EDGE, "line-width": 3.4, "line-dasharray": [2, 2] },
    },
  ];
  const at = style.layers.findIndex((l) => l.id === "player-track-casing");
  const before = at < 0 ? style.layers.length : at;
  return {
    ...style,
    sources: { ...style.sources, due: { type: "geojson", data: { type: "FeatureCollection", features: [] } } },
    layers: [...style.layers.slice(0, before), ...edge, ...style.layers.slice(before)],
  };
}

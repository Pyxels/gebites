import { describe, expect, it } from "vitest";
import { nextAfterPreview } from "./gpxImport";
import type { GpxPreviewDto } from "./types";

const preview = (more: Partial<GpxPreviewDto> = {}): GpxPreviewDto => ({
  run: { id: "gpx", startedAtMs: 0, endedAtMs: 1_000, points: [], imported: true },
  ...more,
});

describe("what follows from a GPX preview", () => {
  it("uploads a run with nothing to ask", () => {
    expect(nextAfterPreview(preview(), {})).toEqual({ kind: "upload" });
  });

  it("asks once about a ride or a run at the same time", () => {
    for (const p of [preview({ rideKmh: 27 }), preview({ overlapsRunId: "phone" })]) {
      expect(nextAfterPreview(p, {})).toEqual({ kind: "ask" });
      expect(nextAfterPreview(p, { confirmed: true })).toEqual({ kind: "upload" });
    }
  });

  it("opens the same activity imported another way, without a question", () => {
    const p = preview({ sameRunId: "garmin", overlapsRunId: "garmin", rideKmh: 27 });
    expect(nextAfterPreview(p, {})).toEqual({ kind: "open", runId: "garmin" });
  });

  it("opens the same activity that came in while the question was open", () => {
    expect(nextAfterPreview(preview({ overlapsRunId: "phone" }), {})).toEqual({ kind: "ask" });
    const later = preview({ overlapsRunId: "phone", sameRunId: "garmin" });
    expect(nextAfterPreview(later, { confirmed: true })).toEqual({ kind: "open", runId: "garmin" });
  });

  it("asks before importing a deleted run again, then asks the rest", () => {
    expect(nextAfterPreview({ deletedBefore: true }, {})).toEqual({ kind: "askAgain" });
    // Deleted while "Import anyway?" was open: that is another question
    expect(nextAfterPreview({ deletedBefore: true }, { confirmed: true })).toEqual({ kind: "askAgain" });
    const again = preview({ deletedBefore: true, overlapsRunId: "phone" });
    expect(nextAfterPreview(again, { again: true })).toEqual({ kind: "ask" });
    expect(nextAfterPreview(again, { again: true, confirmed: true })).toEqual({ kind: "upload" });
  });

  it("sends the file's own run again for its summary", () => {
    const p = preview({ alreadyImported: true, sameRunId: "garmin", rideKmh: 27 });
    expect(nextAfterPreview(p, {})).toEqual({ kind: "upload" });
  });

  it("refuses a file without a run", () => {
    expect(nextAfterPreview({ refusal: "no_track" }, { confirmed: true })).toEqual({ kind: "refused" });
  });
});

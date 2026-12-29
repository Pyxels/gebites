import type { GpxPreviewDto } from "./types";

/** What I said to importing a file so far. */
export interface GpxAnswers {
  /** Import it again, though I deleted its run before: the server then reads it as a new run. */
  again?: boolean;
  /** "Import anyway?" was answered with Import: it is not asked again. */
  confirmed?: boolean;
}

/** What follows from the preview of a file. */
export type GpxNext =
  /** I deleted its run before: ask whether to import it again. */
  | { kind: "askAgain" }
  /** The file cannot be imported. */
  | { kind: "refused" }
  /** The same activity came in another way (from Garmin, say): open that run, not a second copy. */
  | { kind: "open"; runId: string }
  /** It looks like a ride or like a run I have: "Import anyway?" */
  | { kind: "ask" }
  | { kind: "upload" };

/**
 * What to do with the file of [preview] after my [answers]. The file is read anew after each answer, since the same
 * activity may have come in while a question was open.
 */
export function nextAfterPreview(preview: GpxPreviewDto, { again, confirmed }: GpxAnswers): GpxNext {
  if (preview.deletedBefore && !again) return { kind: "askAgain" };
  if (!preview.run) return { kind: "refused" };
  // On the server already: sending it again is harmless and brings its summary back
  if (preview.alreadyImported) return { kind: "upload" };
  if (preview.sameRunId) return { kind: "open", runId: preview.sameRunId };
  if (!confirmed && (preview.rideKmh != null || preview.overlapsRunId)) return { kind: "ask" };
  return { kind: "upload" };
}

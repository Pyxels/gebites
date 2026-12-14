// Polls while the page is visible: every minute, after failures twice as long each time up to five minutes (as the
// app syncs on screen), and at once when the page comes back into view or [Poller.now] is called.

export const POLL_MS = 60_000;
export const MAX_BACKOFF_MS = 5 * 60_000;

/** The wait after [failures] failures in a row. */
export function pollDelay(failures: number): number {
  if (failures <= 0) return POLL_MS;
  return Math.min(MAX_BACKOFF_MS, POLL_MS * 2 ** failures);
}

export interface PollerOptions {
  /** One poll; throws when it failed. */
  task: () => Promise<void>;
  /** Called with the number of failures in a row after each poll. */
  onResult?: (failures: number) => void;
  isVisible?: () => boolean;
}

export class Poller {
  private timer: ReturnType<typeof setTimeout> | null = null;
  private running = false;
  private again = false;
  private stopped = true;
  failures = 0;

  constructor(private readonly opts: PollerOptions) {}

  private visible(): boolean {
    return this.opts.isVisible ? this.opts.isVisible() : true;
  }

  /** Starts polling: a poll now, then on schedule. */
  start() {
    this.stopped = false;
    void this.now();
  }

  stop() {
    this.stopped = true;
    this.clear();
  }

  /** Polls at once (a running poll is followed by one more). */
  async now(): Promise<void> {
    if (this.stopped) return;
    if (this.running) {
      this.again = true;
      return;
    }
    this.clear();
    this.running = true;
    try {
      await this.opts.task();
      this.failures = 0;
    } catch {
      this.failures++;
    } finally {
      this.running = false;
    }
    this.opts.onResult?.(this.failures);
    if (this.again) {
      this.again = false;
      return this.now();
    }
    this.schedule();
  }

  /** The page came into view or went out of it. */
  visibilityChanged() {
    if (this.stopped) return;
    if (this.visible()) void this.now();
    else this.clear();
  }

  private schedule() {
    this.clear();
    if (this.stopped || !this.visible()) return;
    this.timer = setTimeout(() => void this.now(), pollDelay(this.failures));
  }

  private clear() {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
  }
}

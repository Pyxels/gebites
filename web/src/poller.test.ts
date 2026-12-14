import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Poller, pollDelay } from "./poller";

describe("pollDelay", () => {
  it("backs off up to five minutes", () => {
    expect(pollDelay(0)).toBe(60_000);
    expect(pollDelay(1)).toBe(120_000);
    expect(pollDelay(2)).toBe(240_000);
    expect(pollDelay(3)).toBe(300_000);
    expect(pollDelay(10)).toBe(300_000);
  });
});

describe("Poller", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it("polls every minute while visible and backs off on failures", async () => {
    let fail = false;
    const task = vi.fn(async () => {
      if (fail) throw new Error("down");
    });
    const results: number[] = [];
    const p = new Poller({ task, onResult: (f) => results.push(f) });
    p.start();
    await vi.advanceTimersByTimeAsync(0);
    expect(task).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(task).toHaveBeenCalledTimes(2);
    fail = true;
    await vi.advanceTimersByTimeAsync(60_000);
    expect(task).toHaveBeenCalledTimes(3);
    // One failure: two minutes until the next
    await vi.advanceTimersByTimeAsync(60_000);
    expect(task).toHaveBeenCalledTimes(3);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(task).toHaveBeenCalledTimes(4);
    expect(results).toEqual([0, 0, 1, 2]);
    p.stop();
  });

  it("stops while hidden and polls at once when visible again", async () => {
    let visible = true;
    const task = vi.fn(async () => {});
    const p = new Poller({ task, isVisible: () => visible });
    p.start();
    await vi.advanceTimersByTimeAsync(0);
    visible = false;
    p.visibilityChanged();
    await vi.advanceTimersByTimeAsync(10 * 60_000);
    expect(task).toHaveBeenCalledTimes(1);
    visible = true;
    p.visibilityChanged();
    await vi.advanceTimersByTimeAsync(0);
    expect(task).toHaveBeenCalledTimes(2);
    p.stop();
  });
});

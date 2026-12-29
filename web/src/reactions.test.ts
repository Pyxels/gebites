import { describe, expect, it } from "vitest";
import { ApiError, type Fresh } from "./api";
import { Owners } from "./owners";
import { chipLabel, chipsOf, REACTIONS, reactedNames, ReactionStore, type ReactionApi } from "./reactions";
import type { PhotoReactionsDto } from "./types";

const P = (id: string, name: string) => ({ id, name, colorIndex: 0 });
const me = P("a", "Ann");
const owners = new Owners([me, P("b", "Bob"), P("c", "Cleo")], me);

/** A server with one picture, whose answers to a tap wait until [answer] lets them go. */
class Server implements ReactionApi {
  reacted = new Map<string, string | undefined>([["b", "heart"]]);
  version = 1;
  old = false;
  /** Holds back the next list until called. */
  holdList: Promise<void> | null = null;
  sent: (string | null)[] = [];
  private waiting: ((error?: ApiError, answer?: PhotoReactionsDto) => void)[] = [];

  private dto = (): PhotoReactionsDto => ({
    pictureId: "p",
    reactions: [...this.reacted].map(([playerId, emoji], id) => ({ id, playerId, emoji })),
  });

  reactions = async (etag: string | null): Promise<Fresh<PhotoReactionsDto[]>> => {
    if (this.old) throw new ApiError(404, "http_404", "");
    if (etag === String(this.version)) return { changed: false };
    const list = { changed: true as const, value: [this.dto()], etag: String(this.version) };
    await this.holdList;
    return list;
  };

  react = (_: string, emoji: string | null) => {
    this.sent.push(emoji);
    return new Promise<PhotoReactionsDto>((resolve, reject) => {
      this.waiting.push((error, answer) => {
        if (error) return reject(error);
        if (answer) return resolve(answer);
        this.reacted.delete("a");
        if (emoji) this.reacted.set("a", emoji);
        this.version++;
        resolve(this.dto());
      });
    });
  };

  async answer(error?: ApiError) {
    this.waiting.shift()!(error);
    await new Promise((r) => setTimeout(r));
  }

  /** The answer to a tap, worked out before what the server has now. */
  async answerWith(answer: PhotoReactionsDto) {
    this.waiting.shift()!(undefined, answer);
    await new Promise((r) => setTimeout(r));
  }
}

async function start() {
  const server = new Server();
  const failed: unknown[] = [];
  const store = new ReactionStore(server, "a", (e) => failed.push(e));
  await store.load();
  return { server, store, failed, shown: () => Object.fromEntries(store.of("p") ?? []) };
}

const offline = new ApiError(0, "network", "");

describe("reactions to a photo", () => {
  it("show at once, change and go again with the same emoji", async () => {
    const { server, store, shown, failed } = await start();
    void store.tap("p", "fire");
    expect(shown()).toEqual({ a: "fire", b: "heart" });
    await server.answer();
    expect(shown()).toEqual({ a: "fire", b: "heart" });
    void store.tap("p", "clap");
    expect(shown()).toEqual({ a: "clap", b: "heart" });
    await server.answer();
    void store.tap("p", "clap");
    expect(shown()).toEqual({ b: "heart" });
    await server.answer();
    expect(server.sent).toEqual(["fire", "clap", null]);
    expect(server.reacted.has("a")).toBe(false);
    expect(failed).toEqual([]);
  });

  it("end up at the last of quick taps, one request at a time", async () => {
    const { server, store, shown } = await start();
    void store.tap("p", "fire");
    void store.tap("p", "wow");
    void store.tap("p", "heart");
    expect(server.sent).toEqual(["fire"]);
    await server.answer();
    // The answer to the first tap must not show
    expect(shown()).toEqual({ a: "heart", b: "heart" });
    expect(server.sent).toEqual(["fire", "heart"]);
    await server.answer();
    expect(server.reacted.get("a")).toBe("heart");
    expect(shown()).toEqual({ a: "heart", b: "heart" });
  });

  it("turn back with a notice when the server does not take them", async () => {
    const { server, store, shown, failed } = await start();
    void store.tap("p", "fire");
    await server.answer(offline);
    expect(shown()).toEqual({ b: "heart" });
    expect(failed).toEqual([offline]);
    // The next tap goes out again
    void store.tap("p", "wow");
    await server.answer();
    expect(shown()).toEqual({ a: "wow", b: "heart" });
  });

  it("say nothing of a failure that changes nothing on screen", async () => {
    const { server, store, failed } = await start();
    void store.tap("p", "fire");
    void store.tap("p", "fire");
    await server.answer(offline);
    expect(failed).toEqual([]);
  });

  it("are not put back by a list asked for before the tap was answered", async () => {
    const { server, store, shown } = await start();
    server.version++;
    let release = () => {};
    server.holdList = new Promise((r) => (release = r));
    const load = store.load();
    void store.tap("p", "fire");
    await server.answer();
    release();
    await load;
    expect(shown()).toEqual({ a: "fire", b: "heart" });
    server.reacted.set("c", "wow");
    server.version++;
    await store.load();
    expect(shown()).toEqual({ a: "fire", b: "heart", c: "wow" });
  });

  it("of others come back after an answer older than the list before it", async () => {
    const { server, store, shown } = await start();
    void store.tap("p", "fire");
    // The server took it and then Cleo's; the list with both is here before the answer
    const answer = {
      pictureId: "p",
      reactions: [
        { id: 0, playerId: "b", emoji: "heart" },
        { id: 1, playerId: "a", emoji: "fire" },
      ],
    };
    server.reacted.set("a", "fire").set("c", "wow");
    server.version++;
    await store.load();
    expect(shown()).toEqual({ a: "fire", b: "heart", c: "wow" });
    await server.answerWith(answer);
    await store.load();
    expect(shown()).toEqual({ a: "fire", b: "heart", c: "wow" });
  });

  it("show nowhere on an older server, and nothing without a tap answered", async () => {
    const { server, store } = await start();
    expect(store.of("other")?.size).toBe(0);
    server.old = true;
    await store.load();
    expect(store.of("p")).toBeNull();
    await store.tap("p", "fire");
    expect(server.sent).toEqual([]);
  });

  it("stop with the account", async () => {
    const { server, store, failed } = await start();
    void store.tap("p", "fire");
    void store.tap("p", "wow");
    store.close();
    await server.answer(offline);
    expect(server.sent).toEqual(["fire"]);
    expect(failed).toEqual([]);
  });
});

describe("a photo's chips", () => {
  it("stand in the emojis' order, without those taken back or unknown", async () => {
    const { server, store } = await start();
    server.reacted = new Map([
      ["c", "clap"],
      ["b", "heart"],
      ["a", "clap"],
      ["d", undefined],
      ["e", "rocket"],
    ]);
    server.version++;
    await store.load();
    const chips = chipsOf(store.of("p")!, "a");
    expect(chips.map((c) => [c.key, c.players.length, c.mine])).toEqual([
      ["heart", 1, false],
      ["clap", 2, true],
    ]);
    expect(chips.map(chipLabel)).toEqual(["Heart, 1 reaction", "Applause, 2 reactions, one is yours"]);
    expect(chips.map((c) => reactedNames(c, owners))).toEqual(["Bob", "You and Cleo"]);
    expect(chipLabel({ ...chips[1]!, players: ["a"] })).toBe("Applause, your reaction");
  });

  it("have a name for every emoji", () => {
    expect(REACTIONS.map((r) => r.emoji).join(" ")).toBe("❤️ 😂 🔥 😮 👏 💪");
    expect(new Set(REACTIONS.map((r) => r.name)).size).toBe(6);
  });
});

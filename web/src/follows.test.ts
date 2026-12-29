import { describe, expect, it } from "vitest";
import {
  followedLine,
  followingText,
  followsEveryone,
  FollowStore,
  otherPlayers,
  type FollowApi,
  type FollowTap,
} from "./follows";
import { Owners } from "./owners";
import type { FollowsDto } from "./types";

const P = (id: string, name: string) => ({ id, name, colorIndex: 0 });
const me = P("a", "Ann");
const players = [P("d", "Dan"), P("c", "Cleo"), me, P("b", "bob")];
const others = ["b", "c", "d"];

const dto = (ids: string[], newPlayers?: boolean): FollowsDto => ({
  players: ids.map((playerId) => ({ playerId, sinceMs: 1 })),
  newPlayers,
});

/** A server whose answers wait until [answer] lets them go. */
class Server implements FollowApi {
  ids = ["c"];
  newPlayers: boolean | undefined = false;
  sent: string[] = [];
  private waiting: ((ok: boolean) => void)[] = [];

  follows = () => Promise.resolve(dto(this.ids, this.newPlayers));

  private change(what: string, take: () => void): Promise<FollowsDto> {
    this.sent.push(what);
    return new Promise((resolve, reject) => {
      this.waiting.push((ok) => {
        if (!ok) return reject(new Error("offline"));
        take();
        resolve(dto(this.ids, this.newPlayers));
      });
    });
  }

  setFollow = (id: string, on: boolean) =>
    this.change(`${id} ${on}`, () => {
      this.ids = this.ids.filter((x) => x !== id).concat(on ? [id] : []);
    });
  followEveryone = (on: boolean) => this.change(`everyone ${on}`, () => (this.ids = on ? others : []));
  followNewPlayers = (on: boolean) => this.change(`new ${on}`, () => (this.newPlayers = on));

  async answer(ok = true) {
    this.waiting.shift()!(ok);
    for (let i = 0; i < 10; i++) await Promise.resolve();
  }
}

async function start(server = new Server()) {
  const said: (FollowTap | "failed")[] = [];
  const store = new FollowStore(server, {
    others: () => others,
    onFollowing: (tap) => said.push(tap),
    onFailed: () => said.push("failed"),
  });
  await store.load();
  return { server, store, said, ids: () => [...store.shown!.players].sort() };
}

describe("whom I follow", () => {
  it("turns at once and says so once the server took it", async () => {
    const { server, store, said, ids } = await start();
    void store.set({ kind: "player", id: "b", on: true });
    expect(ids()).toEqual(["b", "c"]);
    expect(said).toEqual([]);
    await server.answer();
    expect(ids()).toEqual(["b", "c"]);
    expect(said).toEqual([{ kind: "player", id: "b", on: true }]);
  });

  it("keeps quick taps in their order", async () => {
    const { server, store, said, ids } = await start();
    void store.set({ kind: "everyone", on: true });
    void store.set({ kind: "player", id: "b", on: false });
    void store.set({ kind: "new", on: true });
    expect(server.sent).toEqual(["everyone true"]);
    for (let i = 0; i < 3; i++) {
      expect(ids()).toEqual(["c", "d"]);
      expect(store.shown!.newPlayers).toBe(true);
      await server.answer();
    }
    expect(server.sent).toEqual(["everyone true", "b false", "new true"]);
    expect(server.ids).toEqual(["c", "d"]);
    // Everyone did not hold: nothing to say of it
    expect(said).toEqual([{ kind: "new", on: true }]);
    void store.set({ kind: "everyone", on: false });
    expect(ids()).toEqual([]);
    expect(store.shown!.newPlayers).toBe(true);
  });

  it("turns back what the server did not take, with all that waits", async () => {
    const { server, store, said, ids } = await start();
    void store.set({ kind: "everyone", on: true });
    void store.set({ kind: "player", id: "c", on: false });
    await server.answer(false);
    expect(ids()).toEqual(["c"]);
    expect(said).toEqual(["failed"]);
    expect(server.sent).toHaveLength(1);
    // Tapped back meanwhile: nothing to say
    void store.set({ kind: "player", id: "b", on: true });
    void store.set({ kind: "player", id: "b", on: false });
    await server.answer(false);
    expect(said).toEqual(["failed"]);
  });

  it("drops a list asked for before a change", async () => {
    const { server, store, ids } = await start();
    let late: (f: FollowsDto) => void = () => {};
    server.follows = () => new Promise((resolve) => (late = resolve));
    const loading = store.load();
    void store.set({ kind: "everyone", on: true });
    await server.answer();
    late(dto(["c"], false));
    await loading;
    expect(ids()).toEqual(others);
  });

  it("sends nothing more once the account is left", async () => {
    const { server, store, said } = await start();
    void store.set({ kind: "everyone", on: true });
    void store.set({ kind: "player", id: "c", on: false });
    store.close();
    await server.answer();
    expect(server.sent).toEqual(["everyone true"]);
    expect(said).toEqual([]);
  });

  it("knows an older server", async () => {
    const older = new Server();
    older.newPlayers = undefined;
    expect((await start(older)).store.shown!.newPlayers).toBeNull();
    const oldest = new Server();
    oldest.follows = () => Promise.reject(new Error("404"));
    const { store } = await start(oldest);
    expect(store.shown).toBeNull();
    await store.set({ kind: "player", id: "b", on: true });
    expect(oldest.sent).toEqual([]);
  });

  it("lists the others by name and says the state in a few words", () => {
    const list = otherPlayers(new Owners(players, me));
    expect(list.map((p) => p.id)).toEqual(others);
    const of = (...ids: string[]) => ({ players: new Set(ids), newPlayers: false });
    expect(followedLine(of(), list)).toBe("Nobody");
    expect(followedLine(of("b"), list)).toBe("1 player");
    expect(followedLine(of("b", "c"), list)).toBe("2 players");
    expect(followedLine(of(...others), list)).toBe("Everyone");
    // The players are not loaded yet: how many, never "Nobody"
    expect(followedLine(of("b", "c"), null)).toBe("2 players");
    expect(followedLine(of(), null)).toBe("Nobody");
    expect(followsEveryone(of("b", "c"), list)).toBe(false);
    expect(followsEveryone(of(...others), list)).toBe(true);
    // Alone: there is no everyone
    expect(followsEveryone(of(), [])).toBe(false);
    expect(followedLine(of(), [])).toBe("Nobody");
    expect(followingText("Bob", "on")).toBe("You will hear when Bob claims land");
    expect(followingText(null, "off")).toBe("Following everyone. Notifications are off on this device.");
  });
});

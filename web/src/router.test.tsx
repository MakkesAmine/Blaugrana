import { describe, expect, it } from "vitest";
import { matchRoute } from "./router";

describe("matchRoute", () => {
  it("recognises the pages and the match number", () => {
    expect(matchRoute("/").name).toBe("matches");
    expect(matchRoute("/matches/12")).toEqual({ name: "match", params: { id: "12" } });
    expect(matchRoute("/login?next=/tickets").name).toBe("login");
    expect(matchRoute("/tickets/").name).toBe("tickets");
  });
  it("does not accept a match number that is not a number", () => {
    expect(matchRoute("/matches/abc").name).toBe("notfound");
    expect(matchRoute("/matches/1/../2").name).toBe("notfound");
  });
});

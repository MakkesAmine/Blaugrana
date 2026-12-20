import { describe, expect, it, vi } from "vitest";
import { ApiClient, ApiError } from "./client";

const json = (status: number, body: unknown, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", ...headers } });

const session = { accessToken: "token-2", expiresInSeconds: 900, userId: "u1", email: "a@example.com" };

describe("ApiClient", () => {
  it("renews the access token once on a 401 and replays the call", async () => {
    const calls: string[] = [];
    const fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
      calls.push(`${init?.method} ${url} ${(init?.headers as Record<string, string>)?.Authorization ?? "-"}`);
      if (url === "/api/auth/refresh") return json(200, session);
      return calls.filter((c) => c.includes("/api/me/tickets")).length === 1 ? json(401, {}) : json(200, ["ok"]);
    });
    const api = new ApiClient(fetchMock as unknown as typeof fetch);
    expect(await api.get<string[]>("/api/me/tickets")).toEqual(["ok"]);
    expect(calls).toEqual(["GET /api/me/tickets -", "POST /api/auth/refresh -", "GET /api/me/tickets Bearer token-2"]);
  });

  it("shares one refresh between simultaneous calls", async () => {
    let refreshes = 0;
    const fetchMock = vi.fn(async (url: string) => {
      if (url === "/api/auth/refresh") {
        refreshes++;
        return json(200, session);
      }
      return json(200, {});
    });
    const api = new ApiClient(fetchMock as unknown as typeof fetch);
    await Promise.all([api.refresh(), api.refresh(), api.refresh()]);
    expect(refreshes).toBe(1);
  });

  it("gives up when the refresh fails and reports the original 401", async () => {
    const fetchMock = vi.fn(async (url: string) => (url === "/api/auth/refresh" ? json(401, {}) : json(401, { error: "X" })));
    const api = new ApiClient(fetchMock as unknown as typeof fetch);
    const seen: unknown[] = [];
    api.onSession((s) => seen.push(s));
    await expect(api.get("/api/orders/1")).rejects.toMatchObject({ status: 401 });
    expect(seen).toEqual([null]);
  });

  it("turns an error answer into an ApiError with the server's code and Retry-After", async () => {
    const fetchMock = vi.fn(async () => json(429, { error: "TOO_MANY_REQUESTS" }, { "Retry-After": "12" }));
    const err = (await new ApiClient(fetchMock as unknown as typeof fetch).get("/x").catch((e) => e)) as ApiError;
    expect(err).toBeInstanceOf(ApiError);
    expect([err.status, err.code, err.retryAfter]).toEqual([429, "TOO_MANY_REQUESTS", 12]);
  });

  it("keeps the access token in memory only", async () => {
    const fetchMock = vi.fn(async () => json(200, session));
    const api = new ApiClient(fetchMock as unknown as typeof fetch);
    await api.login("a@example.com", "x");
    expect(JSON.stringify({ ...localStorage })).not.toContain("token-2");
    expect(JSON.stringify({ ...sessionStorage })).not.toContain("token-2");
  });
});

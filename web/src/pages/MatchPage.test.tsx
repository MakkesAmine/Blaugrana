import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AuthProvider } from "../auth/AuthContext";
import { Router } from "../router";
import { seatId, seatIndex } from "../stadium";
import { MatchPage } from "./MatchPage";

class FakeEventSource {
  static last: FakeEventSource | null = null;
  listeners = new Map<string, (e: MessageEvent) => void>();
  onerror: (() => void) | null = null;
  onopen: (() => void) | null = null;
  constructor(public url: string) {
    FakeEventSource.last = this;
  }
  addEventListener(type: string, fn: (e: MessageEvent) => void) {
    this.listeners.set(type, fn);
  }
  close() {}
  emit(type: string, data: unknown) {
    this.listeners.get(type)?.({ data: JSON.stringify(data) } as MessageEvent);
  }
}

const session = { accessToken: "t", expiresInSeconds: 900, userId: "u1", email: "a@example.com" };
const detail = { id: 1, home: "Blaugrana", away: "Ebro CF", kickoff: "2027-01-10T20:00:00Z", status: "ON_SALE", demandClass: "STANDARD",
  prices: [{ zone: "LOWER_TRIBUNA", tier: "LOWER", sideGroup: "TRIBUNA", premium: false, amountCents: 34700 }] };
const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const firstSeat = () => seatId(seatIndex().rows("LOWER", "TRIBUNA", 1)[0]![0]!);

function routes(overrides: Record<string, () => Response> = {}) {
  const table: Record<string, () => Response> = {
    "POST /api/auth/refresh": () => json(200, session),
    "GET /api/matches/1": () => json(200, detail),
    "POST /api/matches/1/holds": () => json(201, { holdId: "h1", expiresAt: new Date(Date.now() + 480_000).toISOString() }),
    "POST /api/orders": () => json(201, { id: "o1", matchId: 1, status: "PAID", totalCents: 34700, items: [] }),
    "DELETE /api/matches/1/holds/h1": () => new Response(null, { status: 204 }),
    ...overrides,
  };
  vi.spyOn(globalThis, "fetch").mockImplementation(async (url, init) => {
    const key = `${init?.method ?? "GET"} ${url}`;
    const handler = table[key];
    if (!handler) throw new Error(`unexpected request ${key}`);
    return handler();
  });
}

function open() {
  return render(<Router><AuthProvider><MatchPage id={1} /></AuthProvider></Router>);
}

beforeEach(() => {
  vi.stubGlobal("EventSource", FakeEventSource);
  vi.stubGlobal("requestAnimationFrame", (fn: FrameRequestCallback) => setTimeout(() => fn(0), 0));
  sessionStorage.clear();
  window.history.pushState({}, "", "/matches/1");
});
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const seatButton = (n: number) => screen.findByRole("button", { name: new RegExp(`^Row 1, seat ${n},`) });

describe("MatchPage", () => {
  it("chooses a seat, reserves it, pays and lands on the tickets page", async () => {
    routes();
    open();
    await userEvent.click(await seatButton(1));
    expect(screen.getAllByText("€347", { selector: "strong" }).length).toBeGreaterThan(0);
    await userEvent.click(screen.getByRole("button", { name: "Reserve these seats" }));
    expect(await screen.findByRole("heading", { name: "Your reservation" })).toBeTruthy();
    expect(screen.getByRole("timer").textContent).toMatch(/^[78]:\d\d$/);
    await userEvent.click(screen.getByRole("button", { name: /^Pay/ }));
    await userEvent.click(screen.getByRole("button", { name: "Tap to pay (simulated)" }));
    expect(await screen.findByText("Approved")).toBeTruthy();
    expect(screen.getByLabelText("Receipt").textContent).toContain("€347");
    await userEvent.click(screen.getByRole("button", { name: "See my tickets" }));
    await waitFor(() => expect(window.location.pathname).toBe("/tickets"));
    expect(sessionStorage.getItem("hold:1")).toBeNull(); // nothing is left behind to show as "held for you" later
  });

  it("without WebGL, says so and offers the complete seat list", async () => {
    routes();
    open();
    expect(await screen.findByText(/cannot draw the 3D stadium/)).toBeTruthy();
    expect(await seatButton(1)).toBeTruthy();
  });

  it("shows a seat taken by someone else, live, as unavailable", async () => {
    routes();
    open();
    const seat = await seatButton(1);
    expect(seat.getAttribute("aria-disabled")).toBe("false");
    act(() => FakeEventSource.last!.emit("delta", { s: firstSeat(), v: 1 }));
    await waitFor(async () => expect((await seatButton(1)).getAttribute("aria-label")).toMatch(/held by someone else$/));
    expect((await seatButton(1)).getAttribute("aria-disabled")).toBe("true");
  });

  it("when a seat was just taken, says so and keeps the others selected", async () => {
    routes({ "POST /api/matches/1/holds": () => json(409, { error: "SEATS_UNAVAILABLE", seats: [firstSeat()] }) });
    open();
    await userEvent.click(await seatButton(1));
    await userEvent.click(await seatButton(2));
    await userEvent.click(screen.getByRole("button", { name: "Reserve these seats" }));
    expect((await screen.findByRole("alert")).textContent).toContain("just taken by someone else");
    expect((await seatButton(1)).getAttribute("aria-pressed")).toBe("false");
    expect((await seatButton(2)).getAttribute("aria-pressed")).toBe("true");
  });

  it("explains a failed payment and releases the reservation", async () => {
    routes({ "POST /api/orders": () => json(201, { id: "o1", matchId: 1, status: "FAILED", totalCents: 34700, items: [] }) });
    open();
    await userEvent.click(await seatButton(1));
    await userEvent.click(screen.getByRole("button", { name: "Reserve these seats" }));
    await userEvent.click(await screen.findByRole("button", { name: /^Pay/ }));
    await userEvent.click(screen.getByRole("button", { name: "Tap to pay (simulated)" }));
    expect(await screen.findByText("Refused")).toBeTruthy();
    expect(screen.getByRole("alert").textContent).toContain("not accepted");
    expect(screen.queryByLabelText("Receipt")).toBeNull();
    expect(screen.queryByRole("timer")).toBeNull();
  });

  it("never shows a success when the bank does not answer", async () => {
    routes({ "POST /api/orders": () => json(201, { id: "o1", matchId: 1, status: "EXPIRED", totalCents: 34700, items: [] }) });
    open();
    await userEvent.click(await seatButton(1));
    await userEvent.click(screen.getByRole("button", { name: "Reserve these seats" }));
    await userEvent.click(await screen.findByRole("button", { name: /^Pay/ }));
    await userEvent.click(screen.getByRole("button", { name: "Tap to pay (simulated)" }));
    expect(await screen.findByText("No answer")).toBeTruthy();
    expect(screen.queryByText("Approved")).toBeNull();
    await userEvent.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("asks a visitor who is not logged in to log in before reserving", async () => {
    routes({ "POST /api/auth/refresh": () => json(401, {}) });
    open();
    await userEvent.click(await seatButton(1));
    await userEvent.click(await screen.findByRole("button", { name: "Log in to reserve" }));
    expect(window.location.pathname + window.location.search).toBe("/login?next=/matches/1");
  });

  it("tells the user the service is busy when the server answers 503, and reserves nothing", async () => {
    routes({ "POST /api/matches/1/holds": () => json(503, { error: "TEMPORARILY_UNAVAILABLE" }) });
    open();
    await userEvent.click(await seatButton(1));
    await userEvent.click(screen.getByRole("button", { name: "Reserve these seats" }));
    expect((await screen.findByRole("alert")).textContent).toContain("Nothing was reserved");
    expect(screen.queryByRole("timer")).toBeNull();
  });
});

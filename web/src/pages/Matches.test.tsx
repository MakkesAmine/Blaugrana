import { render, screen, waitFor } from "@testing-library/react";
import axe from "axe-core";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Router } from "../router";
import { Matches } from "./Matches";

const matches = [
  { id: 1, home: "Blaugrana", away: "Ebro CF", kickoff: "2027-01-10T20:00:00Z", status: "ON_SALE", demandClass: "BIG", fromCents: 20400 },
  { id: 6, home: "Blaugrana", away: "Capital Royals", kickoff: "2027-02-14T20:00:00Z", status: "ON_SALE", demandClass: "CLASICO", fromCents: 48200 },
];

afterEach(() => vi.restoreAllMocks());

describe("Matches", () => {
  it("lists the matches with their date, starting price and a link to each", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify(matches), { status: 200 }));
    const { container } = render(<Router><Matches /></Router>);
    const link = await screen.findByRole("link", { name: "Blaugrana vs Ebro CF" });
    expect(link.getAttribute("href")).toBe("/matches/1");
    expect(screen.getByText("€204")).toBeTruthy();
    expect(screen.getByText("High demand")).toBeTruthy();
    const result = await axe.run(container, { rules: { "color-contrast": { enabled: false } } });
    expect(result.violations.map((v) => v.id)).toEqual([]);
  });

  it("says so when the list cannot be loaded", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new Error("down"));
    render(<Router><Matches /></Router>);
    await waitFor(() => expect(screen.getByRole("alert").textContent).toContain("could not be loaded"));
  });
});

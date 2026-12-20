import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import axe from "axe-core";
import { beforeAll, describe, expect, it, vi } from "vitest";
import { buildIndex, seatId, type SeatIndex } from "../stadium";
import { emptyStates, HELD, SOLD } from "../seats/seatState";
import { MAX_SEATS, SeatPicker } from "./SeatPicker";

let index: SeatIndex;
beforeAll(() => {
  index = buildIndex();
});

function setup(over: Partial<React.ComponentProps<typeof SeatPicker>> = {}) {
  const onToggle = vi.fn();
  const states = emptyStates(index.seats.length);
  const prices = new Map([["LOWER_TRIBUNA", 34700]]);
  const utils = render(<SeatPicker index={index} states={states} version={0} selected={[]} held={[]} prices={prices} onToggle={onToggle} {...over} />);
  return { onToggle, states, ...utils };
}

const firstRow = () => index.rows("LOWER", "TRIBUNA", 1)[0]!;

describe("SeatPicker", () => {
  it("describes each seat in words: row, seat, price and state", () => {
    setup();
    expect(screen.getAllByRole("button", { name: /^Row 1, seat \d+.*€347, available$/ }).length).toBeGreaterThan(10);
  });

  it("shows sold seats and seats held by someone else as unavailable, with a word and not only a colour", () => {
    const states = emptyStates(index.seats.length);
    states[seatId(firstRow()[5]!)] = SOLD;
    states[seatId(firstRow()[6]!)] = HELD;
    setup({ states });
    const sold = screen.getByRole("button", { name: /^Row 1, seat 6,.*sold$/ });
    const held = screen.getByRole("button", { name: /^Row 1, seat 7,.*held by someone else$/ });
    expect(sold.getAttribute("aria-disabled")).toBe("true");
    expect(held.getAttribute("aria-disabled")).toBe("true");
    expect(sold.textContent).toContain("✕");
  });

  it("toggles an available seat and ignores a sold one", async () => {
    const states = emptyStates(index.seats.length);
    states[seatId(firstRow()[1]!)] = SOLD;
    const { onToggle } = setup({ states });
    await userEvent.click(screen.getByRole("button", { name: /^Row 1, seat 1,/ }));
    expect(onToggle).toHaveBeenCalledWith(seatId(firstRow()[0]!));
    await userEvent.click(screen.getByRole("button", { name: /^Row 1, seat 2,/ }));
    expect(onToggle).toHaveBeenCalledTimes(1);
  });

  it(`stops at ${MAX_SEATS} seats and tells the user`, async () => {
    const six = firstRow().slice(0, MAX_SEATS).map(seatId);
    const { onToggle } = setup({ selected: six });
    await userEvent.click(screen.getByRole("button", { name: /^Row 1, seat 9,/ }));
    expect(onToggle).not.toHaveBeenCalled();
    expect(screen.getAllByText(`You can choose up to ${MAX_SEATS} seats.`).length).toBeGreaterThan(0);
  });

  it("lets a selected seat be unselected even when six are chosen", async () => {
    const six = firstRow().slice(0, MAX_SEATS).map(seatId);
    const { onToggle } = setup({ selected: six });
    await userEvent.click(screen.getByRole("button", { name: /^Row 1, seat 1,.*selected$/ }));
    expect(onToggle).toHaveBeenCalledWith(six[0]);
  });

  it("moves between seats with the arrow keys (one tab stop for the whole grid)", async () => {
    setup();
    const grid = screen.getByRole("group", { name: /Lower tier, Tribuna, sector 1/ });
    expect(within(grid).getAllByRole("button").filter((b) => b.getAttribute("tabindex") === "0")).toHaveLength(1);
    const first = screen.getByRole("button", { name: /Row 1, seat 1,/ });
    first.focus();
    await userEvent.keyboard("{ArrowRight}");
    expect(document.activeElement?.getAttribute("aria-label")).toMatch(/Row 1, seat 2,/);
    await userEvent.keyboard("{ArrowDown}");
    expect(document.activeElement?.getAttribute("aria-label")).toMatch(/Row 2, seat 2,/);
  });

  it("has no accessibility violation that can be checked without a real browser", async () => {
    const { container } = setup({ selected: [seatId(firstRow()[3]!)] });
    const result = await axe.run(container, { rules: { "color-contrast": { enabled: false } } });
    expect(result.violations.map((v) => `${v.id}: ${v.help}`)).toEqual([]);
  });
});

import { act, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Countdown } from "./Countdown";

describe("Countdown", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it("counts down, warns at one minute, and says when the seats are released", () => {
    let now = Date.parse("2027-01-01T12:00:00Z");
    const onEnd = vi.fn();
    render(<Countdown until="2027-01-01T12:02:00Z" now={() => now} onEnd={onEnd} />);
    expect(screen.getByRole("timer").textContent).toBe("2:00");
    now += 70_000;
    act(() => vi.advanceTimersByTime(600));
    expect(screen.getByRole("timer").textContent).toBe("0:50");
    expect(screen.getByText("Less than one minute left.")).toBeTruthy();
    expect(onEnd).not.toHaveBeenCalled();
    now += 60_000;
    act(() => vi.advanceTimersByTime(600));
    expect(screen.getByRole("timer").textContent).toBe("0:00");
    expect(screen.getByText("Your seats have been released.")).toBeTruthy();
    expect(onEnd).toHaveBeenCalledTimes(1);
  });
});

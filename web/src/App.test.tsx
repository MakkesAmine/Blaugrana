import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { App } from "./App";

describe("App", () => {
  it("shows the project name and the unofficial-project notice", () => {
    render(<App />);
    expect(screen.getByRole("heading", { name: "Blaugrana" })).toBeTruthy();
    expect(screen.getByText(/Unofficial personal project/)).toBeTruthy();
  });
});

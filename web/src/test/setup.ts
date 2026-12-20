import { cleanup } from "@testing-library/react";
import { afterEach } from "vitest";

// Vitest does not expose test globals here, so the library cannot register its own clean-up.
afterEach(() => cleanup());

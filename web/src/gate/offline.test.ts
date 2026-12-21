// @vitest-environment node
import { describe, expect, it } from "vitest";
import { verifyOffline } from "./offline";

const b64url = (b: ArrayBuffer | Uint8Array) => Buffer.from(b as ArrayBuffer).toString("base64url");

describe("offline gate check", () => {
  it("admits a signed ticket once and refuses a forged one", async () => {
    const pair = (await crypto.subtle.generateKey({ name: "Ed25519" }, true, ["sign", "verify"])) as CryptoKeyPair;
    const publicKey = Buffer.from(await crypto.subtle.exportKey("spki", pair.publicKey)).toString("base64");
    const payload = new TextEncoder().encode("ticket-1|7|4321|nonce");
    const token = `${b64url(payload)}.${b64url(await crypto.subtle.sign({ name: "Ed25519" }, pair.privateKey, payload))}`;
    const seen = new Set<string>();

    expect(await verifyOffline(token, publicKey, seen)).toEqual({ result: "ADMITTED", matchId: 7, seatId: 4321 });
    expect((await verifyOffline(token, publicKey, seen)).result).toBe("ALREADY_USED");
    const forged = `${b64url(new TextEncoder().encode("ticket-2|7|1|x"))}.${token.split(".")[1]}`;
    expect((await verifyOffline(forged, publicKey, seen)).result).toBe("INVALID");
  });
});

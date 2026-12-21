/**
 * What a gate can still do without the network: check the signature of a ticket with the public key and
 * remember the codes it let in, to send them to the server when the connection is back. It cannot know about
 * a cancellation made meanwhile: the limit of any offline check.
 */
export interface OfflineVerdict {
  result: "ADMITTED" | "ALREADY_USED" | "INVALID";
  matchId?: number;
  seatId?: number;
}

const bytes = (b64url: string) => {
  const b64 = b64url.replace(/-/g, "+").replace(/_/g, "/");
  return Uint8Array.from(atob(b64 + "=".repeat((4 - (b64.length % 4)) % 4)), (c) => c.charCodeAt(0));
};

export async function verifyOffline(token: string, publicKey: string, seen: Set<string>): Promise<OfflineVerdict> {
  try {
    const [body, signature] = token.trim().split(".");
    const key = await crypto.subtle.importKey("spki", bytes(publicKey), { name: "Ed25519" }, false, ["verify"]);
    const payload = bytes(body!);
    if (!(await crypto.subtle.verify({ name: "Ed25519" }, key, bytes(signature!), payload))) return { result: "INVALID" };
    const [ticketId, matchId, seatId] = new TextDecoder().decode(payload).split("|");
    const found = { matchId: Number(matchId), seatId: Number(seatId) };
    if (seen.has(ticketId!)) return { result: "ALREADY_USED", ...found };
    seen.add(ticketId!);
    return { result: "ADMITTED", ...found };
  } catch {
    return { result: "INVALID" };
  }
}

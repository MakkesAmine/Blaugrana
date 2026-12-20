import { useEffect, useRef, useState } from "react";
import { applyDelta, decodeSnapshot, emptyStates, type SeatStates } from "./seatState";

export type FeedStatus = "connecting" | "live" | "reconnecting";

/**
 * Live seat availability of a match. The browser's EventSource reconnects by itself and sends the last
 * sequence number it saw, so a short disconnection costs nothing and a long one brings a fresh snapshot.
 * Changes are applied in one batch per animation frame so a burst does not freeze the page.
 */
export function useSeatFeed(matchId: number, seatCount: number) {
  const states = useRef<SeatStates>(emptyStates(seatCount));
  const pending = useRef<[number, number][]>([]);
  const frame = useRef(0);
  const [version, setVersion] = useState(0);
  const [status, setStatus] = useState<FeedStatus>("connecting");

  useEffect(() => {
    states.current = emptyStates(seatCount);
    const source = new EventSource(`/api/matches/${matchId}/seats/stream`);
    const flush = () => {
      frame.current = 0;
      for (const [seat, value] of pending.current) applyDelta(states.current, seat, value);
      pending.current = [];
      setVersion((v) => v + 1);
    };
    source.addEventListener("snapshot", (e) => {
      const data = JSON.parse((e as MessageEvent).data) as { state: string; seats: number };
      states.current = decodeSnapshot(data.state, data.seats);
      pending.current = [];
      setStatus("live");
      setVersion((v) => v + 1);
    });
    source.addEventListener("delta", (e) => {
      const d = JSON.parse((e as MessageEvent).data) as { s: number; v: number };
      pending.current.push([d.s, d.v]);
      setStatus("live");
      if (!frame.current) frame.current = requestAnimationFrame(flush);
    });
    source.onerror = () => setStatus("reconnecting");
    source.onopen = () => setStatus("live");
    return () => {
      source.close();
      if (frame.current) cancelAnimationFrame(frame.current);
    };
  }, [matchId, seatCount]);

  return { states: states.current, version, status };
}

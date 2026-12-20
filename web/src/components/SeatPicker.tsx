import { useMemo, useRef, useState } from "react";
import { money } from "../format";
import { seatId, SIDE_LABEL, SIDE_ORDER, TIER_LABEL, TIER_ORDER, type SeatIndex } from "../stadium";
import { BLOCKED, FREE, HELD, SOLD, type SeatStates } from "../seats/seatState";

export const MAX_SEATS = 6;

interface Props {
  index: SeatIndex;
  states: SeatStates;
  version: number; // changes whenever `states` was modified, so the grid redraws
  selected: number[];
  held: number[]; // seats held by me
  prices: Map<string, number>; // zone code -> cents
  onToggle: (id: number) => void;
}

const WORD: Record<number, string> = { [FREE]: "available", [HELD]: "held by someone else", [SOLD]: "sold", [BLOCKED]: "not on sale" };
const SYMBOL: Record<number, string> = { [FREE]: "", [HELD]: "⏳", [SOLD]: "✕", [BLOCKED]: "–" };

/**
 * Seats by tier, side and sector, as a grid of buttons. Every seat says its state in words and in a symbol,
 * never by colour alone. Arrow keys move between seats, so a 1,000-seat sector is not 1,000 tab stops.
 */
export function SeatPicker({ index, states, version, selected, held, prices, onToggle }: Props) {
  const [tier, setTier] = useState("LOWER");
  const [side, setSide] = useState("TRIBUNA");
  const sectors = useMemo(() => index.sectors(tier, side), [index, tier, side]);
  const [sector, setSector] = useState(1);
  const activeSector = sectors.includes(sector) ? sector : (sectors[0] ?? 1);
  const rows = useMemo(() => index.rows(tier, side, activeSector), [index, tier, side, activeSector]);
  const [message, setMessage] = useState("");
  const grid = useRef<HTMLDivElement>(null);
  const picked = new Set(selected);
  const mine = new Set(held);
  const freeCount = rows.reduce((n, r) => n + r.filter((s) => states[seatId(s)] === FREE).length, 0);

  const toggle = (id: number) => {
    if (!picked.has(id) && selected.length >= MAX_SEATS) {
      setMessage(`You can choose up to ${MAX_SEATS} seats.`);
      return;
    }
    setMessage("");
    onToggle(id);
  };

  const move = (e: React.KeyboardEvent, r: number, c: number) => {
    const delta: Record<string, [number, number]> = { ArrowRight: [0, 1], ArrowLeft: [0, -1], ArrowDown: [1, 0], ArrowUp: [-1, 0] };
    const d = delta[e.key];
    if (!d) return;
    e.preventDefault();
    const nr = Math.min(rows.length - 1, Math.max(0, r + d[0]));
    const nc = Math.min((rows[nr]?.length ?? 1) - 1, Math.max(0, c + d[1]));
    grid.current?.querySelector<HTMLButtonElement>(`[data-r="${nr}"][data-c="${nc}"]`)?.focus();
  };

  return (
    <section aria-labelledby="picker-title" className="picker">
      <h2 id="picker-title">Choose your seats</h2>
      <div className="filters">
        <label>
          Tier
          <select value={tier} onChange={(e) => setTier(e.target.value)}>
            {TIER_ORDER.map((t) => (
              <option key={t} value={t}>{TIER_LABEL[t]}</option>
            ))}
          </select>
        </label>
        <label>
          Stand
          <select value={side} onChange={(e) => setSide(e.target.value)}>
            {SIDE_ORDER.map((s) => (
              <option key={s} value={s}>{SIDE_LABEL[s]}</option>
            ))}
          </select>
        </label>
        <label>
          Sector
          <select value={activeSector} onChange={(e) => setSector(Number(e.target.value))}>
            {sectors.map((s) => (
              <option key={s} value={s}>{s}</option>
            ))}
          </select>
        </label>
        <p className="filters-note" role="status" aria-live="polite">
          {freeCount} seats available in this sector
        </p>
      </div>
      <ul className="legend" aria-label="Legend">
        <li><span className="seat sample" aria-hidden="true" /> Available</li>
        <li><span className="seat sample picked" aria-hidden="true">✓</span> Your choice</li>
        <li><span className="seat sample mine" aria-hidden="true">★</span> Held for you</li>
        <li><span className="seat sample held" aria-hidden="true">⏳</span> Held by someone else</li>
        <li><span className="seat sample sold" aria-hidden="true">✕</span> Sold</li>
      </ul>
      <p className="sr-only" role="status" aria-live="polite">{message}</p>
      {message && <p className="notice" aria-hidden="true">{message}</p>}
      <div className="grid" ref={grid} role="group" aria-label={`${TIER_LABEL[tier]}, ${SIDE_LABEL[side]}, sector ${activeSector}`} data-version={version}>
        {rows.map((row, r) => (
          <div className="row" role="group" aria-label={`Row ${r + 1}`} key={r}>
            <span className="row-no" aria-hidden="true">{r + 1}</span>
            {row.map((seat, c) => {
              const id = seatId(seat);
              const st = states[id] ?? FREE;
              const isMine = mine.has(id);
              const isPicked = picked.has(id);
              const usable = isMine || isPicked || st === FREE;
              const cents = prices.get(seat.zone);
              const label = `Row ${seat.row}, seat ${seat.number}${seat.accessible ? ", wheelchair space" : ""}${cents ? `, ${money(cents)}` : ""}, ${
                isMine ? "held for you" : isPicked ? "selected" : WORD[st]
              }`;
              const cls = ["seat", isPicked ? "picked" : "", isMine ? "mine" : "", !usable ? (st === SOLD ? "sold" : "held") : "", seat.accessible ? "accessible" : ""].join(" ").trim();
              return (
                <button
                  key={id}
                  type="button"
                  className={cls}
                  aria-label={label}
                  aria-pressed={isPicked}
                  aria-disabled={!usable || isMine}
                  data-r={r}
                  data-c={c}
                  tabIndex={r === 0 && c === 0 ? 0 : -1}
                  onKeyDown={(e) => move(e, r, c)}
                  onFocus={(e) => e.currentTarget.setAttribute("tabindex", "0")}
                  onBlur={(e) => e.currentTarget.setAttribute("tabindex", "-1")}
                  onClick={() => usable && !isMine && toggle(id)}
                >
                  <span aria-hidden="true">{isPicked ? "✓" : isMine ? "★" : seat.accessible && st === FREE ? "♿" : SYMBOL[st]}</span>
                </button>
              );
            })}
          </div>
        ))}
      </div>
    </section>
  );
}

import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState } from "react";
import { api, ApiError } from "../api/client";
import type { Hold, Loyalty, MatchDetail, OrderView } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Crest } from "../brand/Crest";
import { WaitingRoom } from "../components/WaitingRoom";
import { PaymentTerminal, type PayStage, type Receipt } from "../checkout/PaymentTerminal";
import { Countdown } from "../components/Countdown";
import { MAX_SEATS, SeatPicker } from "../components/SeatPicker";
import { matchDate, money } from "../format";
import { useNavigate } from "../router";
import { useSeatFeed } from "../seats/useSeatFeed";
import { seatIndex, SIDE_LABEL, TIER_LABEL } from "../stadium";
import { SOLD } from "../seats/seatState";
import { webglAvailable } from "../three/support";

// the 3D code is large: it is loaded only when the 3D map is shown
const StadiumView = lazy(() => import("../three/StadiumView"));

interface SavedHold extends Hold {
  seatIds: number[];
}

const load = (key: string): SavedHold | null => {
  try {
    return JSON.parse(sessionStorage.getItem(key) ?? "null") as SavedHold | null;
  } catch {
    return null;
  }
};

const ERRORS: Record<string, string> = {
  TOO_MANY_REQUESTS: "You are going too fast. Wait a few seconds and try again.",
  TEMPORARILY_UNAVAILABLE: "The booking service is busy for a moment. Nothing was reserved: please try again.",
  HOLD_GONE: "Your seats were released before you could pay. Choose them again.",
  MATCH_NOT_ON_SALE: "This match is not on sale.",
};

export function MatchPage({ id }: { id: number }) {
  const index = useMemo(seatIndex, []);
  const { user, ready } = useAuth();
  const navigate = useNavigate();
  const [match, setMatch] = useState<MatchDetail | null>(null);
  const feed = useSeatFeed(id, index.seats.length);
  const holdKey = `hold:${id}`;
  const [hold, setHold] = useState<SavedHold | null>(() => load(holdKey));
  const [selected, setSelected] = useState<number[]>([]);
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  // the terminal keeps its own copy of what was bought: the reservation is gone once it is paid
  const [checkout, setCheckout] = useState<{ stage: PayStage; receipt: Receipt } | null>(null);
  const paying = checkout?.stage === "processing" || checkout?.stage === "slow";
  const [scenario, setScenario] = useState("");
  const orderKey = useRef(crypto.randomUUID());
  const [queued, setQueued] = useState(false);
  const admitted = useCallback(() => {
    setQueued(false);
    setMessage("It is your turn: reserve your seats now.");
  }, []);
  const demo = new URLSearchParams(window.location.search).has("demo");
  const canDraw3d = useMemo(webglAvailable, []);
  const [view, setView] = useState<"3d" | "list">(() => (canDraw3d && new URLSearchParams(window.location.search).get("view") !== "list" ? "3d" : "list"));

  useEffect(() => {
    api.get<MatchDetail>(`/api/matches/${id}`).then(setMatch, () => setMessage("This match could not be loaded."));
  }, [id]);
  /** Changes the hold and its saved copy together, so leaving the page right away cannot leave an old copy behind. */
  const updateHold = useCallback((h: SavedHold | null) => {
    if (h) sessionStorage.setItem(holdKey, JSON.stringify(h));
    else sessionStorage.removeItem(holdKey);
    setHold(h);
  }, [holdKey]);
  // seats of my reservation that show as sold were paid for (or lost): the reservation is over
  useEffect(() => {
    if (hold && feed.status === "live" && hold.seatIds.some((s) => feed.states[s] === SOLD)) updateHold(null);
  }, [hold, feed.states, feed.version, feed.status, updateHold]);

  const prices = useMemo(() => new Map(match?.prices.map((p) => [p.zone, p.amountCents])), [match]);
  const priceOf = useCallback((seatId: number) => prices.get(index.byId(seatId)?.zone ?? "") ?? 0, [prices, index]);
  const chosen = hold ? hold.seatIds : selected;
  const total = chosen.reduce((sum, s) => sum + priceOf(s), 0);
  // shown here as the server computes it; the server's figure is the one charged
  const [percent, setPercent] = useState(0);
  useEffect(() => {
    if (user) api.get<Loyalty>("/api/me/loyalty").then((l) => setPercent(l.discountPercent ?? 0), () => undefined);
  }, [user]);
  const net = (cents: number) => Math.floor((cents * (100 - percent)) / 100);
  const due = chosen.reduce((sum, s) => sum + net(priceOf(s)), 0);

  const explain = (e: unknown) => {
    const err = e as ApiError;
    setMessage(ERRORS[err.code] ?? "Something went wrong. Please try again.");
  };

  const toggle = (seat: number) => setSelected((cur) => (cur.includes(seat) ? cur.filter((s) => s !== seat) : [...cur, seat]));

  async function reserve() {
    if (!user) return navigate(`/login?next=/matches/${id}`);
    setBusy(true);
    setMessage("");
    try {
      const h = await api.post<Hold>(`/api/matches/${id}/holds`, { seatIds: selected }, { "Idempotency-Key": crypto.randomUUID() });
      updateHold({ ...h, seatIds: selected });
      setSelected([]);
      orderKey.current = crypto.randomUUID();
    } catch (e) {
      const err = e as ApiError;
      if (err.status === 409 && err.code === "SEATS_UNAVAILABLE") {
        const gone = new Set((err.body as { seats: number[] }).seats);
        setSelected((cur) => cur.filter((s) => !gone.has(s)));
        setMessage(`${gone.size === 1 ? "One seat was" : `${gone.size} seats were`} just taken by someone else. The others are still selected.`);
      } else if (err.code === "QUEUE_REQUIRED") {
        setQueued(true);
      } else explain(e);
    } finally {
      setBusy(false);
    }
  }

  async function release() {
    if (!hold) return;
    await api.delete(`/api/matches/${id}/holds/${hold.holdId}`).catch(() => undefined);
    updateHold(null);
  }

  async function extend() {
    if (!hold) return;
    try {
      const r = await api.post<{ expiresAt: string }>(`/api/matches/${id}/holds/${hold.holdId}/extend`);
      updateHold({ ...hold, expiresAt: r.expiresAt });
      setMessage("Added 4 minutes.");
    } catch (e) {
      setMessage((e as ApiError).code === "ALREADY_EXTENDED" ? "You can extend only once." : "This reservation can no longer be extended.");
    }
  }

  const seatLabel = (seatId: number) => {
    const seat = index.byId(seatId)!;
    return `${TIER_LABEL[seat.tier]}, ${SIDE_LABEL[seat.side]} ${seat.sector}, row ${seat.row}, seat ${seat.number}`;
  };

  function openTerminal() {
    if (!hold || !match) return;
    setMessage("");
    setCheckout({
      stage: "ready",
      receipt: {
        orderId: "", title: `${match.home} vs ${match.away}`, when: matchDate(match.kickoff), totalCents: due,
        lines: hold.seatIds.map((s) => ({ label: seatLabel(s), cents: net(priceOf(s)) })),
      },
    });
  }

  async function pay() {
    if (!hold) return;
    const show = (stage: PayStage, orderId = "") => setCheckout((c) => c && { stage, receipt: { ...c.receipt, orderId } });
    show("processing");
    try {
      let order = await api.post<OrderView>("/api/orders", { matchId: id, holdId: hold.holdId, paymentScenario: scenario || undefined }, { "Idempotency-Key": orderKey.current });
      for (let i = 0; i < 90 && order.status === "CREATED"; i++) {
        if (i === 4) show("slow");
        await new Promise((r) => setTimeout(r, 1000));
        order = await api.get<OrderView>(`/api/orders/${order.id}`);
      }
      if (order.status === "PAID") {
        updateHold(null);
        show("approved", order.id);
      } else if (order.status === "CREATED") {
        show("pending");
      } else {
        updateHold(null);
        setMessage("The payment was not accepted, so your seats were released. You can choose them again and retry.");
        show(order.status === "EXPIRED" ? "expired" : "refused");
      }
    } catch (e) {
      explain(e);
      show("error");
    }
  }

  const expired = useCallback(() => {
    updateHold(null);
    // a terminal still waiting for the tap has nothing left to pay
    setCheckout((c) => (c?.stage === "ready" ? null : c));
    setMessage("Your seats were released because the time ran out.");
  }, [updateHold]);

  if (!match) return <p role="status">{message || "Loading match…"}</p>;
  return (
    <>
      <h1 className="match-heading"><Crest team={match.home} size={44} /><span>{match.home} vs {match.away}</span><Crest team={match.away} size={44} /></h1>
      <p className="lead">
        {match.competition && `${match.competition}, `}{matchDate(match.kickoff)} ·{" "}
        <span className={`live ${feed.status}`} role="status">{feed.status === "live" ? "● Live availability" : feed.status === "connecting" ? "Connecting…" : "Reconnecting…"}</span>
      </p>
      <div className="layout">
        <div>
          {canDraw3d ? (
            <div className="view-switch" role="group" aria-label="How to choose seats">
              <button aria-pressed={view === "3d"} onClick={() => setView("3d")}>3D stadium</button>
              <button aria-pressed={view === "list"} onClick={() => setView("list")}>Seat list</button>
            </div>
          ) : (
            <p className="hint">Your browser cannot draw the 3D stadium, so the seat list is shown. It offers every seat.</p>
          )}
          {view === "3d" && canDraw3d ? (
            <Suspense fallback={<p role="status">Loading the 3D stadium…</p>}>
              <StadiumView states={feed.states} version={feed.version} selected={selected} held={hold?.seatIds ?? []} prices={prices}
                onToggle={toggle} onSwitchToList={() => setView("list")} />
            </Suspense>
          ) : (
            <SeatPicker index={index} states={feed.states} version={feed.version} selected={selected} held={hold?.seatIds ?? []} prices={prices} onToggle={toggle} />
          )}
        </div>
        <aside className="cart" aria-labelledby="cart-title">
          <h2 id="cart-title">{hold ? "Your reservation" : "Your selection"}</h2>
          {message && <p role="alert" className="notice">{message}</p>}
          {queued && <WaitingRoom matchId={id} onAdmitted={admitted} />}
          {chosen.length === 0 ? <p>No seats chosen yet. You can choose up to {MAX_SEATS}.</p> : (
            <ul className="chosen">
              {chosen.map((s) => {
                const seat = index.byId(s)!;
                return <li key={s}>{TIER_LABEL[seat.tier]}, {SIDE_LABEL[seat.side]} {seat.sector}, row {seat.row}, seat {seat.number} <strong>{money(priceOf(s))}</strong></li>;
              })}
            </ul>
          )}
          <p className="total">Total <strong>{money(due)}</strong></p>
          {percent > 0 && total > 0 && <p className="info">Your loyalty discount of {percent}% is included (you save {money(total - due)}).</p>}
          {hold ? (
            <>
              <p>Time left to pay: <Countdown until={hold.expiresAt} onEnd={expired} /></p>
              {demo && (
                <label>
                  Payment demo
                  <select value={scenario} onChange={(e) => setScenario(e.target.value)}>
                    <option value="">Random</option><option value="SUCCESS">Always succeeds</option><option value="FAIL">Fails</option>
                    <option value="SLOW">Slow (8 s)</option><option value="DUPLICATE">Sends the result twice</option><option value="SILENT">Never answers</option>
                  </select>
                </label>
              )}
              <button className="primary" onClick={openTerminal} disabled={paying}>Pay {money(due)}</button>
              <button onClick={extend} disabled={paying}>Add 4 minutes</button>
              <button onClick={release} disabled={paying}>Release the seats</button>
            </>
          ) : (
            <button className="primary" onClick={reserve} disabled={busy || selected.length === 0}>
              {user || !ready ? "Reserve these seats" : "Log in to reserve"}
            </button>
          )}
          <p className="hint">Payment is simulated: no real money is ever taken.</p>
        </aside>
      </div>
      {checkout && (
        <PaymentTerminal stage={checkout.stage} amountCents={checkout.receipt.totalCents} receipt={checkout.receipt}
          onTap={pay} onClose={() => setCheckout(null)} onTickets={() => navigate("/tickets")} />
      )}
    </>
  );
}

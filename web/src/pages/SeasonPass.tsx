import { useCallback, useEffect, useState } from "react";
import { api, ApiError } from "../api/client";
import type { PassOffer, SeasonPassView } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Crest } from "../brand/Crest";
import { PaymentTerminal, type PayStage, type Receipt } from "../checkout/PaymentTerminal";
import { matchDate, money } from "../format";
import { useNavigate } from "../router";
import { seatIndex, SIDE_LABEL, TIER_LABEL } from "../stadium";

const GROUP: Record<string, string> = { TRIBUNA: "main stand", LATERAL: "side stands", GOAL: "behind the goals" };
export function zoneName(code: string): string {
  const [tier = "", group = ""] = code.split("_");
  return `${(TIER_LABEL as Record<string, string>)[tier] ?? tier}, ${GROUP[group] ?? group}`;
}

const REFUSED: Record<string, string> = {
  ALREADY_HAS_PASS: "You already have a season pass.",
  NO_SEAT_FOR_ALL_MATCHES: "No single seat is free for every match in this area. Try another one.",
  SEAT_TAKEN: "That seat was taken while you were choosing. Try again.",
  NO_MATCH_LEFT: "There is no league match left this season.",
  TOO_MANY_REQUESTS: "Wait a minute before trying again.",
};

/** One seat for every remaining league match, paid once. */
export function SeasonPass() {
  const { user, ready } = useAuth();
  const navigate = useNavigate();
  const [offer, setOffer] = useState<PassOffer | null>(null);
  const [passes, setPasses] = useState<SeasonPassView[] | null>(null);
  const [zone, setZone] = useState("");
  const [message, setMessage] = useState("");
  const [checkout, setCheckout] = useState<{ stage: PayStage; receipt: Receipt } | null>(null);
  const demo = new URLSearchParams(window.location.search).has("demo");

  const mine = useCallback(async () => {
    const list = await api.get<SeasonPassView[]>("/api/me/season-passes").catch(() => []);
    setPasses(list);
    return list;
  }, []);
  useEffect(() => {
    api.get<PassOffer>("/api/season-pass/offer").then(setOffer, () => setMessage("The season pass could not be loaded."));
  }, []);
  useEffect(() => {
    if (user) void mine();
  }, [user, mine]);

  const active = passes?.find((p) => p.status === "ACTIVE" || p.status === "PENDING");
  // the pass of a signed-in user is shown above the offer: wait for it, so that nothing is pushed down
  const loaded = offer !== null && ready && (!user || passes !== null);
  const chosen = offer?.zones.find((z) => z.zone === zone);

  function open() {
    if (!user) return navigate("/login?next=/season-pass");
    if (!chosen || !offer) return;
    setMessage("");
    setCheckout({
      stage: "ready",
      receipt: {
        orderId: "", title: `Season pass ${offer.season}`, when: `${offer.matches.length} league matches`, totalCents: chosen.priceCents,
        lines: [{ label: `${zoneName(chosen.zone)}: same seat for every match`, cents: chosen.priceCents }],
      },
    });
  }

  async function pay() {
    const show = (stage: PayStage, orderId = "") => setCheckout((c) => c && { stage, receipt: { ...c.receipt, orderId } });
    show("processing");
    try {
      const created = await api.post<SeasonPassView>("/api/season-pass", { zone, paymentScenario: demo ? "SUCCESS" : undefined });
      let status = created.status;
      for (let i = 0; i < 90 && status === "PENDING"; i++) {
        if (i === 4) show("slow");
        await new Promise((r) => setTimeout(r, 1000));
        status = (await mine()).find((p) => p.id === created.id)?.status ?? status;
      }
      await mine();
      if (status === "ACTIVE") show("approved", created.id);
      else if (status === "PENDING") show("pending");
      else show("refused");
    } catch (e) {
      setMessage(REFUSED[(e as ApiError).code] ?? "Something went wrong. Please try again.");
      setCheckout(null);
    }
  }

  const where = (seatId: number) => {
    const s = seatIndex().byId(seatId);
    return s ? `${TIER_LABEL[s.tier]}, ${SIDE_LABEL[s.side]}, sector ${s.sector}, row ${s.row}, seat ${s.number}` : `Seat ${seatId}`;
  };

  return (
    <>
      <header className="tickets-head">
        <div>
          <h1>Season pass</h1>
          <p>Your seat for every remaining league match, {offer ? `${offer.discountPercent}% cheaper than match by match.` : "paid once."}</p>
        </div>
        {offer && <p className="tally"><strong>{offer.matches.length}</strong> matches left</p>}
      </header>
      {message && <p role="alert" className="notice">{message}</p>}
      {active && (
        <p className="info" role="status">
          {active.status === "ACTIVE" ? `Your pass is active: ${where(active.seatId)}. The ${active.matches} tickets are in My tickets.` : "Your pass is waiting for its payment."}
        </p>
      )}
      {!loaded && !message && <p role="status">Loading the offer…</p>}
      {loaded && offer.matches.length === 0 && <p>There is no league match left this season.</p>}
      {loaded && offer.matches.length > 0 && (
        <>
          <ul className="pass-matches">
            {offer.matches.map((m) => (
              <li key={m.id}><Crest team={m.away} size={34} /><span><strong>{m.away}</strong><small>{matchDate(m.kickoff)}</small></span></li>
            ))}
          </ul>
          {!active && (
            <fieldset className="zones">
              <legend>Choose an area. We give you one of the best seats that is free for all of them.</legend>
              {offer.zones.map((z) => (
                <label key={z.zone}>
                  <input type="radio" name="zone" value={z.zone} checked={zone === z.zone} onChange={() => setZone(z.zone)} />
                  <span>{zoneName(z.zone)}</span>
                  <b>{money(z.priceCents)}</b>
                  <s><span className="sr-only">instead of </span>{money(z.singlePriceCents)}</s>
                </label>
              ))}
            </fieldset>
          )}
          {!active && <button className="primary" onClick={open} disabled={!chosen}>{user ? "Get my season pass" : "Log in to get a pass"}</button>}
          <p className="hint">Prices are estimates and the payment is simulated.</p>
        </>
      )}
      {checkout && (
        <PaymentTerminal stage={checkout.stage} amountCents={checkout.receipt.totalCents} receipt={checkout.receipt}
          onTap={pay} onClose={() => setCheckout(null)} onTickets={() => navigate("/tickets")} />
      )}
    </>
  );
}

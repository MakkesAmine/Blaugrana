import { useCallback, useEffect, useState } from "react";
import { api, ApiError } from "../api/client";
import type { Loyalty } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { money } from "../format";
import { Link, useNavigate } from "../router";

const monthName = (m: string) => new Intl.DateTimeFormat("en-GB", { month: "long", year: "numeric", timeZone: "UTC" }).format(new Date(`${m}-01T00:00:00Z`));

/** The loyalty programme: the tier, what it gives, the gifts and twelve months of purchases. */
export function Rewards() {
  const { user, ready } = useAuth();
  const navigate = useNavigate();
  const [data, setData] = useState<Loyalty | null>(null);
  const [message, setMessage] = useState("");

  useEffect(() => {
    if (ready && !user) navigate("/login?next=/rewards");
  }, [ready, user, navigate]);
  const load = useCallback(() => api.get<Loyalty>("/api/me/loyalty").then(setData, () => setMessage("Your rewards could not be loaded.")), []);
  useEffect(() => {
    if (user) void load();
  }, [user, load]);

  async function claim(code: string) {
    setMessage("");
    try {
      await api.post(`/api/me/loyalty/gifts/${code}`);
      await load();
    } catch (e) {
      setMessage((e as ApiError).code === "NOT_EARNED" ? "This gift is not earned yet." : "The gift could not be claimed.");
    }
  }

  if (!user) return <p role="status">Checking your session…</p>;
  if (!data) return <p role="status">{message || "Loading your rewards…"}</p>;
  const next = data.tiers.find((t) => t.name === data.nextTier);
  return (
    <>
      <header className={`tickets-head tier-${data.tier.toLowerCase()}`}>
        <div>
          <h1>{data.tierName} member</h1>
          <p>{data.discountPercent ? `${data.discountPercent}% off every single ticket, taken at checkout.` : "Your first discount comes with 3 different matches."}</p>
        </div>
        <p className="tally"><strong>{data.securedMatches}</strong> {data.securedMatches === 1 ? "match" : "matches"} counted in 12 months</p>
      </header>
      {next && (
        <div className="progress">
          <progress max={next.matches} value={data.securedMatches} aria-label={`Progress to ${next.name}`} />
          <p>{data.matchesToNext} more {data.matchesToNext === 1 ? "match" : "matches"} to reach {next.name} ({next.discountPercent}% off).</p>
        </div>
      )}
      <dl className="figures">
        <div><dt>Tickets bought</dt><dd>{data.tickets}</dd></div>
        <div><dt>Spent</dt><dd>{money(data.spentCents)}</dd></div>
        <div><dt>Saved with your tier</dt><dd>{money(data.savedCents)}</dd></div>
      </dl>
      {message && <p role="alert" className="notice">{message}</p>}
      <h2 className="section-title">Gifts</h2>
      <p className="lead">A match counts for tiers and gifts once it can no longer be cancelled, 24 hours before kickoff.</p>
      <ul className="gifts">
        {data.gifts.map((g) => (
          <li key={g.code} className={g.status.toLowerCase()}>
            <h3>{g.label}</h3>
            <p>{g.matches} matches</p>
            {g.status === "AVAILABLE" && <button className="primary" onClick={() => claim(g.code)}>Claim</button>}
            {g.status === "CLAIMED" && <p>Voucher <code>{g.voucher}</code></p>}
            {g.status === "LOCKED" && <p>Locked</p>}
          </li>
        ))}
      </ul>
      <h2 className="section-title">Purchases, last 12 months</h2>
      {data.history.length === 0 ? <p>No purchase yet. <Link to="/">Find a match</Link></p> : (
        <table className="months">
          <thead><tr><th scope="col">Month</th><th scope="col">Orders</th><th scope="col">Tickets</th><th scope="col">Spent</th></tr></thead>
          <tbody>
            {data.history.map((m) => (
              <tr key={m.month}><th scope="row">{monthName(m.month)}</th><td>{m.orders}</td><td>{m.tickets}</td><td>{money(m.spentCents)}</td></tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  );
}

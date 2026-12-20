import { useEffect, useState } from "react";
import { api } from "../api/client";
import type { MatchSummary } from "../api/types";
import { matchDate, money } from "../format";
import { Link } from "../router";

const BADGE: Record<string, string> = { STANDARD: "", BIG: "Big match", CLASICO: "High demand" };

export function Matches() {
  const [matches, setMatches] = useState<MatchSummary[] | null>(null);
  const [error, setError] = useState(false);
  useEffect(() => {
    api.get<MatchSummary[]>("/api/matches").then(setMatches, () => setError(true));
  }, []);
  return (
    <>
      <h1>Upcoming matches</h1>
      <p className="lead">Pick a match, choose your seats and pay with the simulated payment. Prices are estimates, not official figures.</p>
      {error && <p role="alert" className="notice">The match list could not be loaded. Try again in a moment.</p>}
      {!matches && !error && <p role="status">Loading matches…</p>}
      <ul className="cards">
        {matches?.map((m) => (
          <li key={m.id} className="card">
            <h2>
              <Link to={`/matches/${m.id}`}>
                {m.home} vs {m.away}
              </Link>
            </h2>
            <p>{matchDate(m.kickoff)}</p>
            <p className="price">
              from <strong>{money(m.fromCents)}</strong>
              {BADGE[m.demandClass] && <span className="badge">{BADGE[m.demandClass]}</span>}
            </p>
            <p className="status">{m.status === "ON_SALE" ? "On sale" : m.status === "SOLD_OUT" ? "Sold out" : "Not on sale yet"}</p>
          </li>
        ))}
      </ul>
    </>
  );
}

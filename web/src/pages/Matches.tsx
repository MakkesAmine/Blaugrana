import { useEffect, useState } from "react";
import { api } from "../api/client";
import type { MatchSummary } from "../api/types";
import { Gallery } from "../brand/Gallery";
import { HeroArt } from "../brand/HeroArt";
import { NextMatch } from "../brand/NextMatch";
import { Photo } from "../brand/Photo";
import { Club } from "../brand/Club";
import { Crest } from "../brand/Crest";
import { matchDate, money } from "../format";
import { Link } from "../router";

const BADGE: Record<string, string> = { STANDARD: "", BIG: "Big match", CLASICO: "High demand" };
const day = (iso: string) => new Intl.DateTimeFormat("en-GB", { day: "2-digit", timeZone: "Europe/Madrid" }).format(new Date(iso));
const month = (iso: string) => new Intl.DateTimeFormat("en-GB", { month: "short", timeZone: "Europe/Madrid" }).format(new Date(iso));

export function Matches() {
  const [matches, setMatches] = useState<MatchSummary[] | null>(null);
  const [error, setError] = useState(false);
  useEffect(() => {
    api.get<MatchSummary[]>("/api/matches").then(setMatches, () => setError(true));
  }, []);
  return (
    <>
      <section className="hero">
        <div className="hero-photos" aria-hidden="true">
          {["crowd.webp", "web/messi-2012-c.jpg", "web/stadium-2014.jpg", "web/copa-2025.jpg"].map((name, i) => <Photo key={name} name={name} style={{ animationDelay: `${i * 7}s` }} />)}
        </div>
        <div className="hero-text">
          <h1>Your seat at the Camp Nou, before you get there</h1>
          <p>Walk the stands in 3D, look at the pitch from your own seat, then tap to pay and print your ticket.</p>
          <div className="hero-actions">
            <a className="cta" href="#fixtures">Choose a match</a>
            {matches?.[0] && <NextMatch match={matches[0]} />}
          </div>
        </div>
        <HeroArt />
      </section>
      <div className="marquee" aria-hidden="true">
        <p>{"Força Barça ★ Més que un club ★ Som la gent blaugrana ★ ".repeat(6)}</p>
      </div>
      <h2 id="fixtures" className="section-title">Upcoming matches</h2>
      <p className="lead">Prices are estimates, not official figures. Kick-off times are indicative.</p>
      {error && <p role="alert" className="notice">The match list could not be loaded. Try again in a moment.</p>}
      {!matches && !error && <p role="status">Loading matches…</p>}
      <ul className="cards">
        {matches?.map((m) => (
          <li key={m.id} className={`card demand-${m.demandClass.toLowerCase()}`}>
            <p className="date" aria-hidden="true">
              <strong>{day(m.kickoff)}</strong>
              <span>{month(m.kickoff)}</span>
            </p>
            <div className="card-body">
              {m.competition && <p className="competition">{m.competition}{m.round ? `, ${m.round}` : ""}</p>}
              <p className="versus" aria-hidden="true"><Crest team={m.home} size={46} /><span>vs</span><Crest team={m.away} size={46} /></p>
              <h3>
                <Link to={`/matches/${m.id}`}>
                  {m.home} vs {m.away}
                </Link>
              </h3>
              <p>{matchDate(m.kickoff)}</p>
              <p className="price">
                from <strong>{money(m.fromCents)}</strong>
                {BADGE[m.demandClass] && <span className="badge">{BADGE[m.demandClass]}</span>}
              </p>
              <p className={`status ${m.status === "ON_SALE" ? "on" : "off"}`}>{m.status === "ON_SALE" ? "On sale" : m.status === "SOLD_OUT" ? "Sold out" : "Not on sale yet"}</p>
            </div>
          </li>
        ))}
      </ul>
      <Club />
      <Gallery />
    </>
  );
}

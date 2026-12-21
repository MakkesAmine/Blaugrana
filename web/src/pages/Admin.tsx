import { useCallback, useEffect, useState, type FormEvent } from "react";
import { api, ApiError } from "../api/client";
import { useAuth } from "../auth/AuthContext";
import { matchDate, money } from "../format";
import { SIDE_LABEL, TIER_LABEL, TIER_ORDER } from "../stadium";

interface Sales {
  id: number;
  home: string;
  away: string;
  kickoff: string;
  status: string;
  queueMode: string;
  ticketsSold: number;
  revenueCents: number;
  closedSectors: number;
}
interface Sector {
  tier: string;
  side: string;
  sector: number;
}

const key = (s: Sector) => `${s.tier}|${s.side}|${s.sector}`;
const WHY: Record<string, string> = {
  SEATS_IN_USE: "A seat of these sectors is held or sold: nothing was changed.",
  INVALID_MATCH: "Check the match: the sale must open before kickoff.",
};

function Phases({ match, onDone, report }: { match: Sales; onDone: () => void; report: (e: unknown) => void }) {
  const [sectors, setSectors] = useState<Sector[]>([]);
  const [closed, setClosed] = useState<Set<string>>(new Set());
  const load = useCallback(() => {
    api.get<{ sectors: Sector[]; closed: Sector[] }>(`/api/admin/matches/${match.id}/closures`).then((d) => {
      setSectors(d.sectors);
      setClosed(new Set(d.closed.map(key)));
    }, report);
  }, [match.id, report]);
  useEffect(load, [load]);
  const send = (body: unknown) => api.put(`/api/admin/matches/${match.id}/closures`, body).then(() => { load(); onDone(); }, report);
  const toggle = (s: Sector) => {
    const next = new Set(closed);
    if (!next.delete(key(s))) next.add(key(s));
    void send({ closed: sectors.filter((x) => next.has(key(x))) });
  };
  return (
    <section className="panel" aria-labelledby="phases-title">
      <h2 id="phases-title">Open sectors: {match.away}</h2>
      <p className="row-buttons">
        <button onClick={() => send({ preset: "TIERS_1_2" })}>Phase 1: two lower tiers</button>
        <button onClick={() => send({ preset: "FULL" })}>Open everything</button>
      </p>
      {TIER_ORDER.map((tier) => (
        <fieldset key={tier} className="sectors">
          <legend>{TIER_LABEL[tier]}</legend>
          {sectors.filter((s) => s.tier === tier).map((s) => (
            <button key={key(s)} aria-pressed={!closed.has(key(s))} onClick={() => toggle(s)}>{SIDE_LABEL[s.side]} {s.sector}</button>
          ))}
        </fieldset>
      ))}
    </section>
  );
}

export function Admin() {
  const { user, ready } = useAuth();
  const [matches, setMatches] = useState<Sales[]>([]);
  const [phases, setPhases] = useState<number | null>(null);
  const [message, setMessage] = useState("");
  const [away, setAway] = useState("");
  const [kickoff, setKickoff] = useState("");
  const [demand, setDemand] = useState("STANDARD");

  const report = useCallback((e: unknown) => setMessage(WHY[(e as ApiError).code] ?? "That did not work."), []);
  const load = useCallback(() => {
    api.get<Sales[]>("/api/admin/matches").then(setMatches, report);
  }, [report]);
  useEffect(() => {
    if (user?.role === "ADMIN") load();
  }, [user, load]);

  if (ready && user?.role !== "ADMIN") return <p role="alert" className="notice">This page is for administrators.</p>;
  if (!user) return <p role="status">Checking your session…</p>;

  const change = (id: number, what: string, body: unknown) => {
    setMessage("");
    api.put(`/api/admin/matches/${id}/${what}`, body).then(load, report);
  };
  const create = (e: FormEvent) => {
    e.preventDefault();
    setMessage("");
    api.post("/api/admin/matches", { home: "Blaugrana", away, kickoff: new Date(kickoff).toISOString(), saleOpensAt: new Date().toISOString(), demandClass: demand })
      .then(() => { setAway(""); load(); }, report);
  };

  return (
    <>
      <h1>Administration</h1>
      {message && <p role="alert" className="notice">{message}</p>}
      <div className="table-wrap" tabIndex={0} role="region" aria-label="Matches and sales">
        <table>
          <thead><tr><th>Match</th><th>Kickoff</th><th>Sold</th><th>Revenue</th><th>Status</th><th>Waiting room</th><th>Sectors</th></tr></thead>
          <tbody>
            {matches.map((m) => (
              <tr key={m.id}>
                <td>{m.home} vs {m.away}</td>
                <td>{matchDate(m.kickoff)}</td>
                <td>{m.ticketsSold}</td>
                <td>{money(m.revenueCents)}</td>
                <td>
                  <select aria-label={`Status of ${m.away}`} value={m.status} onChange={(e) => change(m.id, "status", { status: e.target.value })}>
                    {["SCHEDULED", "ON_SALE", "SOLD_OUT", "FINISHED", "CANCELED"].map((s) => <option key={s}>{s}</option>)}
                  </select>
                </td>
                <td>
                  <select aria-label={`Waiting room of ${m.away}`} value={m.queueMode} onChange={(e) => change(m.id, "queue", { mode: e.target.value })}>
                    {["OFF", "GATHERING", "ADMITTING"].map((s) => <option key={s}>{s}</option>)}
                  </select>
                </td>
                <td><button onClick={() => setPhases(phases === m.id ? null : m.id)} aria-expanded={phases === m.id}>{m.closedSectors ? `${m.closedSectors} closed` : "All open"}</button></td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {matches.filter((m) => m.id === phases).map((m) => <Phases key={m.id} match={m} onDone={load} report={report} />)}
      <form className="panel form" onSubmit={create} aria-labelledby="new-title">
        <h2 id="new-title">New match</h2>
        <label>Opponent<input required value={away} onChange={(e) => setAway(e.target.value)} /></label>
        <label>Kickoff<input type="datetime-local" required value={kickoff} onChange={(e) => setKickoff(e.target.value)} /></label>
        <label>Demand
          <select value={demand} onChange={(e) => setDemand(e.target.value)}>
            <option value="STANDARD">Standard</option><option value="BIG">Big match</option><option value="CLASICO">High demand</option>
          </select>
        </label>
        <button type="submit" className="primary">Create and open the sale</button>
      </form>
    </>
  );
}

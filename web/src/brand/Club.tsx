import { useEffect, useState } from "react";

/**
 * The club's news, squad and great moments, read from `public/local/club.json`. That folder is private and
 * never committed: without it, none of these sections exists.
 */
interface Result { date: string; competition: string; home: string; score: string; away: string; scorers: string }
interface Player { file: string; name: string; number: number; role: string; apps: number; goals: number; shot: string }
interface Moment { file: string; title: string; when: string; credit: string }
interface ClubData {
  asOf: string;
  source: string;
  record: [string, string][];
  results: Result[];
  honours: [string, string][];
  players: Player[];
  moments: Moment[];
}

function Moments({ moments }: { moments: Moment[] }) {
  const [missing, setMissing] = useState<string[]>([]);
  return (
    <section className="moments" aria-labelledby="moments-title">
      <h2 id="moments-title" className="section-title">Moments that stay</h2>
      <ul>
        {moments.filter((m) => !missing.includes(m.file)).map((m) => (
          <li key={m.file}>
            <figure>
              <img src={`/local/${m.file}`} alt={m.title} loading="lazy" onError={() => setMissing((x) => [...x, m.file])} />
              <figcaption>
                <strong>{m.title}</strong>
                <span>{m.when}</span>
                {m.credit && <small>Photo: {m.credit}</small>}
              </figcaption>
            </figure>
          </li>
        ))}
      </ul>
    </section>
  );
}

export function Club() {
  const [club, setClub] = useState<ClubData | null>(null);
  useEffect(() => {
    let alive = true;
    // a moment after the page, so that its own data comes first
    const t = setTimeout(() => {
      fetch("/local/club.json")
        .then((r) => r.json() as Promise<ClubData>)
        .then((d) => alive && Array.isArray(d?.players) && setClub(d))
        .catch(() => undefined);
    }, 50);
    return () => {
      alive = false;
      clearTimeout(t);
    };
  }, []);
  if (!club) return null;
  const scorers = [...club.players].filter((p) => p.goals > 0).sort((a, b) => b.goals - a.goals).slice(0, 4);
  return (
    <>
      <section className="season" aria-labelledby="season-title">
        <h2 id="season-title" className="section-title">The season so far</h2>
        <ul className="record">
          {club.record.map(([value, label]) => (
            <li key={label}><strong>{value}</strong> <span>{label}</span></li>
          ))}
        </ul>
        <div className="season-grid">
          <ul className="results" aria-label="Latest results">
            {club.results.map((r) => (
              <li key={r.date}>
                <p className="meta">{r.date}, {r.competition}</p>
                <p className="line"><span>{r.home}</span> <b>{r.score}</b> <span>{r.away}</span></p>
                <p className="scorers">{r.scorers}</p>
              </li>
            ))}
          </ul>
          <div className="side">
            <h3>Top scorers, all competitions</h3>
            <ol className="scorer-bars">
              {scorers.map((p) => (
                <li key={p.name}>
                  <span>{p.name}</span> <b>{p.goals}</b>
                  <i style={{ width: `${(100 * p.goals) / scorers[0]!.goals}%` }} />
                </li>
              ))}
            </ol>
            <h3>Recent trophies</h3>
            <ul className="honours">
              {club.honours.map(([title, note]) => (
                <li key={title}><strong>{title}</strong> <span>{note}</span></li>
              ))}
            </ul>
          </div>
        </div>
      </section>
      <section className="players" aria-labelledby="players-title">
        <h2 id="players-title" className="section-title">Faces of the club</h2>
        <ul>
          {[...club.players].sort((a, b) => a.number - b.number).map((p) => (
            <li key={p.name}>
              <figure>
                <img src={`/local/${p.file}`} alt={p.name} loading="lazy" />
                <span className="number" aria-hidden="true">{p.number}</span>
                <figcaption>
                  <strong>{p.name}</strong>
                  <span className="role">{p.role}</span>
                  <span className="stats"><b>{p.apps}</b> games <b>{p.goals}</b> {p.goals === 1 ? "goal" : "goals"}</span>
                  <small>{p.shot}</small>
                </figcaption>
              </figure>
            </li>
          ))}
        </ul>
        <p className="hint">Season 2026-27, all competitions, as of {club.asOf}. Source: <a href={club.source} target="_blank" rel="noreferrer">Wikipedia</a>.</p>
      </section>
      <Moments moments={club.moments} />
    </>
  );
}

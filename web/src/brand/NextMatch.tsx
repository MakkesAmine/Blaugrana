import { useEffect, useState } from "react";
import type { MatchSummary } from "../api/types";

/** A stadium scoreboard counting down to the next kickoff. */
export function NextMatch({ match }: { match: MatchSummary }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, []);
  const left = Math.max(0, Math.floor((new Date(match.kickoff).getTime() - now) / 1000));
  const parts = [
    ["days", Math.floor(left / 86400)],
    ["hours", Math.floor(left / 3600) % 24],
    ["min", Math.floor(left / 60) % 60],
    ["sec", left % 60],
  ] as const;
  return (
    <div className="board">
      <p>Next: {match.home} vs {match.away}</p>
      <dl aria-label="Time until kickoff">
        {parts.map(([unit, value]) => (
          <div key={unit}>
            <dd>{String(value).padStart(2, "0")}</dd>
            <dt>{unit}</dt>
          </div>
        ))}
      </dl>
    </div>
  );
}

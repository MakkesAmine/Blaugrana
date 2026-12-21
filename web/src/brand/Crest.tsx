import { useState } from "react";

/**
 * A team crest from `public/local/crests/`, which is never committed (crests are trademarks). Where the file is
 * missing, a badge with the team's initials stands in.
 */
export function slugOf(team: string): string {
  const slug = team.normalize("NFD").replace(/[̀-ͯ]/g, "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
  return slug === "fc-barcelona" ? "barcelona" : slug;
}

export function initials(team: string): string {
  const words = team.split(/\s+/).filter(Boolean);
  return (words.length > 1 ? words.slice(0, 3).map((w) => w.charAt(0)).join("") : team.slice(0, 3)).toUpperCase();
}

export function Crest({ team, size = 40 }: { team: string; size?: number }) {
  const [missing, setMissing] = useState(false);
  // decorative: the team name is always written next to it
  if (missing) return <span className="crest crest-text" style={{ width: size, height: size, fontSize: size * 0.32 }} aria-hidden="true">{initials(team)}</span>;
  return <img className="crest" src={`/local/crests/${slugOf(team)}.png`} alt="" width={size} height={size} loading="lazy" onError={() => setMissing(true)} />;
}

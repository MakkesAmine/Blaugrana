import { useState } from "react";

/**
 * The project's own emblem: a gate-shaped badge with the two club colours and a bowl seen from above.
 * It is deliberately not the crest of any club. A private `public/local/crest.svg` (never committed)
 * replaces it on the machine that has one.
 */
export function Emblem({ size = 40, spin = false }: { size?: number; spin?: boolean }) {
  const [custom, setCustom] = useState(true);
  if (custom) return <img className="emblem" src="/local/crest.svg" width={size} height={size} alt="" onError={() => setCustom(false)} />;
  return (
    <svg className={spin ? "emblem spin" : "emblem"} width={size} height={size} viewBox="0 0 64 64" aria-hidden="true" focusable="false">
      <defs>
        <clipPath id="emblem-clip">
          <path d="M32 2 58 14v26c0 11-12 19-26 22C18 59 6 51 6 40V14Z" />
        </clipPath>
      </defs>
      <g clipPath="url(#emblem-clip)">
        <rect width="64" height="64" fill="#004d98" />
        <path d="M14 0h9v64h-9zm18 0h9v64h-9zm18 0h9v64h-9z" fill="#a50044" />
      </g>
      <path d="M32 2 58 14v26c0 11-12 19-26 22C18 59 6 51 6 40V14Z" fill="none" stroke="#edbb00" strokeWidth="3" />
      <ellipse cx="32" cy="32" rx="19" ry="14" fill="#070d2b" stroke="#edbb00" strokeWidth="2.5" />
      <ellipse cx="32" cy="32" rx="11" ry="7" fill="#1f8a4c" />
      <path d="M32 25v14" stroke="#eef1fb" strokeWidth="1" />
      <circle cx="32" cy="32" r="3" fill="none" stroke="#eef1fb" strokeWidth="1" />
    </svg>
  );
}

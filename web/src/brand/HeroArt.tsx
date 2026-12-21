/** A night match seen from outside the bowl: stacked rings, floodlight beams, the lit pitch. Decoration only. */
export function HeroArt() {
  const rings = [
    { ry: 118, rx: 300, fill: "#1a2660" },
    { ry: 100, rx: 262, fill: "#a50044" },
    { ry: 82, rx: 224, fill: "#004d98" },
    { ry: 66, rx: 188, fill: "#a50044" },
    { ry: 50, rx: 150, fill: "#004d98" },
  ];
  return (
    <svg className="hero-art" viewBox="0 0 640 360" aria-hidden="true" focusable="false" preserveAspectRatio="xMidYMid meet">
      <defs>
        <linearGradient id="beam" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stopColor="#fff6d5" stopOpacity=".55" />
          <stop offset="1" stopColor="#fff6d5" stopOpacity="0" />
        </linearGradient>
        <radialGradient id="glow">
          <stop offset="0" stopColor="#7dffb0" stopOpacity=".55" />
          <stop offset="1" stopColor="#7dffb0" stopOpacity="0" />
        </radialGradient>
      </defs>
      <g className="beams">
        <path d="M70 46 250 250h-150Z" fill="url(#beam)" />
        <path d="M570 46 390 250h150Z" fill="url(#beam)" />
        <path d="M188 30 330 230H230Z" fill="url(#beam)" />
        <path d="M452 30 310 230h100Z" fill="url(#beam)" />
      </g>
      {[[70, 46], [188, 30], [452, 30], [570, 46]].map(([x, y]) => (
        <g key={x}>
          <path d={`M${x} ${y}v150`} stroke="#46569a" strokeWidth="4" />
          <rect x={x! - 16} y={y! - 8} width="32" height="12" rx="3" fill="#fff6d5" />
        </g>
      ))}
      <g transform="translate(320 232)">
        {rings.map((r, i) => (
          <g key={r.rx}>
            <ellipse cy={(rings.length - i) * -3 + 14} rx={r.rx} ry={r.ry} fill="#0c1440" />
            <ellipse rx={r.rx} ry={r.ry} fill={r.fill} stroke="#e7ebff" strokeOpacity=".35" strokeWidth="1.5" />
            <ellipse rx={r.rx - 12} ry={r.ry - 8} fill="none" stroke="#edbb00" strokeOpacity=".5" strokeWidth="2" strokeDasharray="1 9" />
          </g>
        ))}
        <ellipse rx="150" ry="62" fill="url(#glow)" />
        <path d="M-88-28H88L104 30H-104Z" fill="#1f8a4c" />
        <path d="M-66-28-78 30M-33-28-39 30M33-28 39 30M66-28 78 30" stroke="#27a25c" strokeWidth="14" />
        <path d="M-82-22H82L96 24H-96ZM0-22v46" fill="none" stroke="#eafff2" strokeWidth="1.5" />
        <ellipse rx="20" ry="9" fill="none" stroke="#eafff2" strokeWidth="1.5" />
      </g>
    </svg>
  );
}

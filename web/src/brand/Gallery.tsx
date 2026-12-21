import { useState } from "react";

const SHOTS = [
  { file: "outside-day.png", title: "Match day on the esplanade" },
  { file: "inside.webp", title: "Més que un club" },
  { file: "outside-night.webp", title: "Lit up at night" },
  { file: "inside-screens.webp", title: "Under the new roof" },
  { file: "matchday.webp", title: "A full house" },
  { file: "seats.png", title: "Blaugrana seats" },
  { file: "web/stadium-2014.jpg", title: "The old Camp Nou at dusk" },
  { file: "web/stadium-works.jpg", title: "Rebuilding, December 2025" },
];

/** Shown only for the pictures that exist in the private folder. */
export function Gallery() {
  const [missing, setMissing] = useState<string[]>([]);
  const shots = SHOTS.filter((s) => !missing.includes(s.file));
  if (!shots.length) return null;
  return (
    <section className="gallery" aria-labelledby="gallery-title">
      <h2 id="gallery-title" className="section-title">The new Spotify Camp Nou</h2>
      <ul>
        {shots.map((s) => (
          <li key={s.file}>
            <figure>
              <img src={`/local/${s.file}`} alt="" loading="lazy" onError={() => setMissing((m) => [...m, s.file])} />
              <figcaption>{s.title}</figcaption>
            </figure>
          </li>
        ))}
      </ul>
    </section>
  );
}

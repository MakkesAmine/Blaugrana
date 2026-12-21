import { useState, type ImgHTMLAttributes } from "react";

/**
 * A picture from `public/local/`, a folder kept on the owner's machine and never committed. Where the file
 * does not exist (a fresh clone, the CI), nothing is shown and the drawn design stands on its own.
 */
export function Photo({ name, alt = "", ...rest }: { name: string } & ImgHTMLAttributes<HTMLImageElement>) {
  const [missing, setMissing] = useState(false);
  if (missing) return null;
  return <img src={`/local/${name}`} alt={alt} onError={() => setMissing(true)} {...rest} />;
}

import { useEffect, useState } from "react";
import { clock } from "../format";

/** Time left before the hold ends. Screen readers hear a warning at one minute and at the end, not every second. */
export function Countdown({ until, now = () => Date.now(), onEnd }: { until: string; now?: () => number; onEnd?: () => void }) {
  const left = () => Math.max(0, (new Date(until).getTime() - now()) / 1000);
  const [seconds, setSeconds] = useState(left);
  useEffect(() => {
    setSeconds(left());
    const timer = setInterval(() => setSeconds(left()), 500);
    return () => clearInterval(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [until]);
  useEffect(() => {
    if (seconds <= 0) onEnd?.();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [seconds <= 0]);
  const urgent = seconds > 0 && seconds <= 60;
  return (
    <>
      <span role="timer" aria-label="Time left to pay" className={urgent ? "countdown urgent" : "countdown"}>
        {clock(seconds)}
      </span>
      <span className="sr-only" role="status" aria-live="polite">
        {seconds <= 0 ? "Your seats have been released." : urgent ? "Less than one minute left." : ""}
      </span>
    </>
  );
}

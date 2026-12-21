import { useEffect, useState } from "react";
import { api } from "../api/client";

interface Status {
  state: "OPEN" | "WAITING" | "ADMITTED";
  position: number | null;
  waiting: number | null;
}

/** The virtual queue of a busy sale: asks for the place every few seconds until let in. */
export function WaitingRoom({ matchId, onAdmitted }: { matchId: number; onAdmitted: () => void }) {
  const [status, setStatus] = useState<Status | null>(null);
  useEffect(() => {
    let alive = true;
    let timer: ReturnType<typeof setTimeout>;
    const ask = async () => {
      const s = await api.post<Status>(`/api/matches/${matchId}/queue`).catch(() => null);
      if (!alive) return;
      if (s) setStatus(s);
      if (s && s.state !== "WAITING") return onAdmitted();
      timer = setTimeout(ask, 3000);
    };
    void ask();
    return () => {
      alive = false;
      clearTimeout(timer);
    };
  }, [matchId, onAdmitted]);

  return (
    <div className="queue" role="status">
      <strong>You are in the waiting room</strong>
      {status?.position != null ? (
        <p>Your place: <b>{status.position}</b> of {status.waiting}. Keep this page open.</p>
      ) : <p>Taking your place…</p>}
      <span className="queue-dots" aria-hidden="true"><i /><i /><i /></span>
    </div>
  );
}

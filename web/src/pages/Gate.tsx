import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { api, ApiError } from "../api/client";
import { useAuth } from "../auth/AuthContext";
import { matchDate } from "../format";
import { verifyOffline } from "../gate/offline";
import { seatIndex, SIDE_LABEL, TIER_LABEL } from "../stadium";

interface Verdict {
  result: string;
  matchId?: number | null;
  seatId?: number | null;
  holderName?: string | null;
  usedAt?: string | null;
  offline?: boolean;
}

const TEXT: Record<string, [string, "ok" | "no" | "wait"]> = {
  ADMITTED: ["Welcome in", "ok"],
  ALREADY_USED: ["Already used", "no"],
  CANCELED: ["Ticket cancelled", "no"],
  NOT_YET: ["Too early: gates open 3 hours before kickoff", "wait"],
  CLOSED: ["This match is over", "no"],
  INVALID: ["Not a ticket of ours", "no"],
};

type Detector = { detect: (v: HTMLVideoElement) => Promise<{ rawValue: string }[]> };

/** The steward's scanner. Camera where the browser can read QR codes, pasted code otherwise. */
export function Gate() {
  const { user, ready } = useAuth();
  const [code, setCode] = useState("");
  const [verdict, setVerdict] = useState<Verdict | null>(null);
  const [error, setError] = useState("");
  const [camera, setCamera] = useState(false);
  const [queue, setQueue] = useState<string[]>([]);
  const video = useRef<HTMLVideoElement>(null);
  const seen = useRef(new Set<string>());
  const publicKey = useRef("");
  const canScan = "BarcodeDetector" in window;

  useEffect(() => {
    if (user) api.get<{ publicKey: string }>("/api/gate/public-key").then((k) => (publicKey.current = k.publicKey), () => undefined);
  }, [user]);

  const check = useCallback(async (token: string) => {
    if (!token.trim()) return;
    setError("");
    try {
      setVerdict(await api.post<Verdict>("/api/gate/scan", { token }));
    } catch (e) {
      if (e instanceof ApiError) return setError(e.code === "GATE_NOT_CONFIGURED" ? "The gate has no public key: set BLAUGRANA_QR_PUBLIC_KEY." : "The scan was refused.");
      if (!publicKey.current) return setError("No connection, and no key to check offline.");
      const off = await verifyOffline(token, publicKey.current, seen.current);
      setVerdict({ ...off, offline: true });
      if (off.result === "ADMITTED") setQueue((q) => [...q, token]);
    }
  }, []);

  // when the network comes back, the entries made offline are sent to the server
  useEffect(() => {
    const flush = async () => {
      for (const token of queue) {
        const sent = await api.post("/api/gate/scan", { token }).then(() => true, () => false);
        if (!sent) return;
        setQueue((q) => q.filter((t) => t !== token));
      }
    };
    window.addEventListener("online", flush);
    return () => window.removeEventListener("online", flush);
  }, [queue]);

  useEffect(() => {
    if (!camera || !canScan) return;
    let stream: MediaStream | null = null;
    let timer: ReturnType<typeof setInterval>;
    let last = "";
    const detector = new (window as unknown as { BarcodeDetector: new (o: { formats: string[] }) => Detector }).BarcodeDetector({ formats: ["qr_code"] });
    void navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" } }).then(async (s) => {
      stream = s;
      video.current!.srcObject = s;
      await video.current!.play();
      timer = setInterval(async () => {
        const [found] = await detector.detect(video.current!).catch(() => []);
        if (found && found.rawValue !== last) {
          last = found.rawValue;
          void check(found.rawValue);
        }
      }, 400);
    }, () => setError("The camera could not be opened."));
    return () => {
      clearInterval(timer);
      stream?.getTracks().forEach((t) => t.stop());
    };
  }, [camera, canScan, check]);

  if (ready && (!user || user.role === "USER")) return <p role="alert" className="notice">This page is for stewards.</p>;
  if (!user) return <p role="status">Checking your session…</p>;
  const seat = verdict?.seatId ? seatIndex().byId(verdict.seatId) : undefined;
  const [title, tone] = TEXT[verdict?.result ?? ""] ?? ["", "wait"];
  return (
    <div className="panel narrow">
      <h1>Gate control</h1>
      <div className={`verdict ${verdict ? tone : ""}`} role="status" aria-live="assertive">
        {verdict ? (
          <>
            <strong>{title}</strong>
            {seat && <p>{TIER_LABEL[seat.tier]}, {SIDE_LABEL[seat.side]} {seat.sector}, row {seat.row}, seat {seat.number}</p>}
            {verdict.holderName && <p>Name: {verdict.holderName}</p>}
            {verdict.usedAt && <p>Used on {matchDate(verdict.usedAt)}</p>}
            {verdict.offline && <p>Checked offline: signature only.</p>}
          </>
        ) : <p>Ready to scan.</p>}
      </div>
      {error && <p role="alert" className="notice">{error}</p>}
      {canScan ? (
        <>
          <button onClick={() => setCamera((c) => !c)} aria-pressed={camera}>{camera ? "Stop the camera" : "Scan with the camera"}</button>
          {camera && <video ref={video} className="scanner" muted playsInline aria-label="Camera view" />}
        </>
      ) : <p className="hint">This browser cannot read QR codes from the camera: paste the code.</p>}
      <form className="form" onSubmit={(e: FormEvent) => { e.preventDefault(); void check(code); setCode(""); }}>
        <label>
          Ticket code
          <input value={code} onChange={(e) => setCode(e.target.value)} autoComplete="off" />
        </label>
        <button type="submit" className="primary">Check</button>
      </form>
      {queue.length > 0 && <p className="hint">{queue.length} entries waiting to be sent.</p>}
    </div>
  );
}

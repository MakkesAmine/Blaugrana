import QRCode from "qrcode";
import { useEffect, useRef, useState } from "react";
import { api } from "../api/client";
import type { MatchSummary, TicketView } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Emblem } from "../brand/Emblem";
import { matchDate } from "../format";
import { Link, useNavigate } from "../router";
import { seatIndex, SIDE_LABEL, TIER_LABEL } from "../stadium";

function QrImage({ token, label, size }: { token: string; label: string; size: number }) {
  const [src, setSrc] = useState("");
  useEffect(() => {
    QRCode.toDataURL(token, { margin: 2, width: size * 2, errorCorrectionLevel: "M" }).then(setSrc, () => setSrc(""));
  }, [token, size]);
  return src ? <img className="qr" src={src} width={size} height={size} alt={label} /> : <div className="qr qr-placeholder" style={{ width: size, height: size }} role="img" aria-label="QR code loading" />;
}

function BigQr({ token, label, onClose }: { token: string; label: string; onClose: () => void }) {
  const close = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    const before = document.activeElement as HTMLElement | null;
    close.current?.focus();
    return () => before?.focus?.();
  }, []);
  return (
    <div className="modal" onClick={onClose}>
      <div className="modal-box qr-box" role="dialog" aria-modal="true" aria-label="QR code to show at the gate" onClick={(e) => e.stopPropagation()}
        onKeyDown={(e) => (e.key === "Escape" ? onClose() : e.key === "Tab" && e.preventDefault())}>
        <QrImage token={token} label={label} size={320} />
        <button ref={close} className="primary" onClick={onClose}>Close</button>
      </div>
    </div>
  );
}

export function Tickets() {
  const { user, ready } = useAuth();
  const navigate = useNavigate();
  const [tickets, setTickets] = useState<TicketView[] | null>(null);
  const [matches, setMatches] = useState<Map<number, MatchSummary>>(new Map());
  const [big, setBig] = useState<{ token: string; label: string } | null>(null);

  useEffect(() => {
    if (ready && !user) navigate("/login?next=/tickets");
  }, [ready, user, navigate]);

  useEffect(() => {
    if (!user) return;
    let alive = true;
    let tries = 0;
    const load = async () => {
      const list = await api.get<TicketView[]>("/api/me/tickets").catch(() => null);
      if (!alive || !list) return;
      setTickets(list);
      // the QR codes are prepared a moment after the payment: look again until they are all there
      if (list.some((t) => !t.qrToken) && tries++ < 30) setTimeout(load, 1000);
    };
    void load();
    api.get<MatchSummary[]>("/api/matches").then((m) => alive && setMatches(new Map(m.map((x) => [x.id, x]))), () => undefined);
    return () => {
      alive = false;
    };
  }, [user]);

  if (!user) return <p role="status">Checking your session…</p>;
  const index = seatIndex();
  const kickoff = (id: number) => matches.get(id)?.kickoff ?? "";
  const groups = [...new Set(tickets?.map((t) => t.matchId))]
    .sort((a, b) => kickoff(a).localeCompare(kickoff(b)))
    .map((matchId) => ({ matchId, list: tickets!.filter((t) => t.matchId === matchId) }));
  const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? "" : word.endsWith("ch") ? "es" : "s"}`;
  return (
    <>
      <header className="tickets-head">
        <div>
          <h1>My tickets</h1>
          <p>Show the QR code at the gate. Tap it to make it bigger.</p>
        </div>
        {tickets && tickets.length > 0 && (
          <p className="tally"><strong>{tickets.length}</strong> {tickets.length === 1 ? "ticket" : "tickets"} for {plural(groups.length, "match")}</p>
        )}
      </header>
      {tickets && tickets.length === 0 && (
        <div className="empty">
          <Emblem size={72} />
          <p>You have no tickets yet, culer.</p>
          <Link to="/" className="cta">Find a match</Link>
        </div>
      )}
      {!tickets && <p role="status">Loading your tickets…</p>}
      {groups.map(({ matchId, list }) => (
        <section key={matchId} className="match-group" aria-labelledby={`match-${matchId}`}>
          <div className="match-title">
            <h2 id={`match-${matchId}`}>{matches.has(matchId) ? `${matches.get(matchId)!.home} vs ${matches.get(matchId)!.away}` : `Match ${matchId}`}</h2>
            <p>{matches.has(matchId) && `${matchDate(matches.get(matchId)!.kickoff)}, `}{plural(list.length, "seat")}</p>
          </div>
          <ul className="tickets">
        {list.map((t, i) => {
          const seat = index.byId(t.seatId);
          const m = matches.get(t.matchId);
          const where = seat ? `${TIER_LABEL[seat.tier]}, ${SIDE_LABEL[seat.side]}, sector ${seat.sector}, row ${seat.row}, seat ${seat.number}` : `Seat ${t.seatId}`;
          const label = `QR code of your ticket for ${where}`;
          return (
            <li key={t.id} className="ticket" style={{ animationDelay: `${Math.min(i, 6) * 0.12}s` }}>
              <div className="ticket-main">
                <p className="ticket-head"><Emblem size={26} /> Matchday ticket</p>
                <h3>{m ? `${m.home} vs ${m.away}` : `Match ${t.matchId}`}</h3>
                {m && <p>{matchDate(m.kickoff)}</p>}
                {seat ? (
                  <dl>
                    <div><dt>Stand</dt><dd>{TIER_LABEL[seat.tier]}, {SIDE_LABEL[seat.side]}</dd></div>
                    <div><dt>Sector</dt><dd>{seat.sector}</dd></div>
                    <div><dt>Row</dt><dd>{seat.row}</dd></div>
                    <div><dt>Seat</dt><dd>{seat.number}</dd></div>
                  </dl>
                ) : <p>{where}</p>}
              </div>
              <div className="ticket-stub">
                {t.qrToken ? (
                  <button className="qr-button" onClick={() => setBig({ token: t.qrToken!, label })} aria-label={`Enlarge the QR code, ${where}`}>
                    <QrImage token={t.qrToken} label={label} size={150} />
                  </button>
                ) : <p role="status">Preparing your ticket…</p>}
                {t.qrToken && <span className="valid">Valid</span>}
              </div>
            </li>
          );
        })}
          </ul>
        </section>
      ))}
      {big && <BigQr token={big.token} label={big.label} onClose={() => setBig(null)} />}
    </>
  );
}

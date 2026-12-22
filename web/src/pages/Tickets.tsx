import QRCode from "qrcode";
import { useEffect, useRef, useState } from "react";
import { api } from "../api/client";
import type { TicketView } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { OrderHistory } from "../components/OrderHistory";
import { Crest } from "../brand/Crest";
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

/** The name the steward sees when the ticket is scanned. */
function HolderName({ id, initial }: { id: string; initial: string }) {
  const [name, setName] = useState(initial);
  const [saved, setSaved] = useState(initial);
  return (
    <form className="holder" onSubmit={(e) => { e.preventDefault(); api.post(`/api/me/tickets/${id}/holder`, { name }).then(() => setSaved(name), () => undefined); }}>
      <label>
        Name on the ticket
        <input value={name} maxLength={80} onChange={(e) => setName(e.target.value)} />
      </label>
      <button type="submit" disabled={!name.trim() || name === saved}>{name && name === saved ? "Saved" : "Save"}</button>
    </form>
  );
}

export function Tickets() {
  const { user, ready } = useAuth();
  const navigate = useNavigate();
  const [tickets, setTickets] = useState<TicketView[] | null>(null);
  const [showPast, setShowPast] = useState(false);
  const [big, setBig] = useState<{ token: string; label: string } | null>(null);
  const [version, setVersion] = useState(0); // bumped after a cancellation, to read the tickets again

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
      if (list.some((t) => !t.qrToken && t.status === "VALID") && tries++ < 30) setTimeout(load, 1000);
    };
    void load();
    return () => {
      alive = false;
    };
  }, [user, version]);

  if (!user) return <p role="status">Checking your session…</p>;
  const index = seatIndex();
  const groups = [...new Set(tickets?.map((t) => t.matchId))]
    .map((matchId) => {
      const list = tickets!.filter((t) => t.matchId === matchId);
      return { matchId, list, info: list[0]! };
    })
    .sort((a, b) => (a.info.kickoff ?? "").localeCompare(b.info.kickoff ?? ""));
  // a match is over a few hours after its kickoff; the latest one played comes first
  const over = (g: (typeof groups)[number]) => !!g.info.kickoff && new Date(g.info.kickoff).getTime() < Date.now() - 3 * 3600_000;
  const upcoming = groups.filter((g) => !over(g));
  const past = groups.filter(over).reverse();
  const shown = showPast ? [...upcoming, ...past] : upcoming;
  const count = upcoming.reduce((n, g) => n + g.list.length, 0);
  const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? "" : word.endsWith("ch") ? "es" : "s"}`;
  return (
    <>
      <header className="tickets-head">
        <div>
          <h1>My tickets</h1>
          <p>Show the QR code at the gate. Tap it to make it bigger.</p>
        </div>
        {count > 0 && (
          <p className="tally"><strong>{count}</strong> {count === 1 ? "ticket" : "tickets"} for {plural(upcoming.length, "match")} to come</p>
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
      {shown.map(({ matchId, list, info }) => (
        <section key={matchId} className="match-group" aria-labelledby={`match-${matchId}`}>
          <div className="match-title">
            <h2 id={`match-${matchId}`}>{info.away ? `${info.home} vs ${info.away}` : `Match ${matchId}`}</h2>
            <p>{info.competition && `${info.competition}, `}{info.kickoff && `${matchDate(info.kickoff)}, `}{plural(list.length, "seat")}</p>
          </div>
          <ul className="tickets">
        {list.map((t, i) => {
          const seat = index.byId(t.seatId);
          const where = seat ? `${TIER_LABEL[seat.tier]}, ${SIDE_LABEL[seat.side]}, sector ${seat.sector}, row ${seat.row}, seat ${seat.number}` : `Seat ${t.seatId}`;
          const label = `QR code of your ticket for ${where}`;
          return (
            <li key={t.id} className="ticket" style={{ animationDelay: `${Math.min(i, 6) * 0.12}s` }}>
              <div className="ticket-main">
                <p className="ticket-head"><Emblem size={26} /> {t.competition ?? "Matchday"} ticket</p>
                {t.away && <p className="versus" aria-hidden="true"><Crest team={t.home!} size={52} /><span>vs</span><Crest team={t.away} size={52} /></p>}
                <h3>{t.away ? `${t.home} vs ${t.away}` : `Match ${t.matchId}`}</h3>
                {t.kickoff && <p>{matchDate(t.kickoff)}</p>}
                {seat ? (
                  <dl>
                    <div><dt>Stand</dt><dd>{TIER_LABEL[seat.tier]}, {SIDE_LABEL[seat.side]}</dd></div>
                    <div><dt>Sector</dt><dd>{seat.sector}</dd></div>
                    <div><dt>Row</dt><dd>{seat.row}</dd></div>
                    <div><dt>Seat</dt><dd>{seat.number}</dd></div>
                  </dl>
                ) : <p>{where}</p>}
                <HolderName id={t.id} initial={t.holderName ?? ""} />
              </div>
              <div className="ticket-stub">
                {t.qrToken ? (
                  <button className="qr-button" onClick={() => setBig({ token: t.qrToken!, label })} aria-label={`Enlarge the QR code, ${where}`}>
                    <QrImage token={t.qrToken} label={label} size={150} />
                  </button>
                ) : t.status === "USED" ? <span className="valid used">Used</span> : <p role="status">Preparing your ticket…</p>}
                {t.qrToken && <span className={t.status === "USED" ? "valid used" : "valid"}>{t.status === "USED" ? "Used" : "Valid"}</span>}
              </div>
            </li>
          );
        })}
          </ul>
        </section>
      ))}
      {past.length > 0 && (
        <p><button onClick={() => setShowPast((v) => !v)} aria-expanded={showPast}>{showPast ? "Hide past matches" : `Show ${past.length} past ${past.length === 1 ? "match" : "matches"}`}</button></p>
      )}
      {tickets && <OrderHistory key={version} onChange={() => setVersion((v) => v + 1)} />}
      {big && <BigQr token={big.token} label={big.label} onClose={() => setBig(null)} />}
    </>
  );
}

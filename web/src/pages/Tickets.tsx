import QRCode from "qrcode";
import { useEffect, useState } from "react";
import { api } from "../api/client";
import type { MatchSummary, TicketView } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { matchDate } from "../format";
import { Link, useNavigate } from "../router";
import { seatIndex, SIDE_LABEL, TIER_LABEL } from "../stadium";

function QrImage({ token, label }: { token: string; label: string }) {
  const [src, setSrc] = useState("");
  useEffect(() => {
    QRCode.toDataURL(token, { margin: 1, width: 220, errorCorrectionLevel: "M" }).then(setSrc, () => setSrc(""));
  }, [token]);
  return src ? <img src={src} width={220} height={220} alt={label} /> : <div className="qr-placeholder" role="img" aria-label="QR code loading" />;
}

export function Tickets() {
  const { user, ready } = useAuth();
  const navigate = useNavigate();
  const [tickets, setTickets] = useState<TicketView[] | null>(null);
  const [matches, setMatches] = useState<Map<number, MatchSummary>>(new Map());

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
  return (
    <>
      <h1>My tickets</h1>
      {tickets && tickets.length === 0 && <p>You have no tickets yet. <Link to="/">Find a match</Link>.</p>}
      {!tickets && <p role="status">Loading your tickets…</p>}
      <ul className="tickets">
        {tickets?.map((t) => {
          const seat = index.byId(t.seatId);
          const m = matches.get(t.matchId);
          const where = seat ? `${TIER_LABEL[seat.tier]}, ${SIDE_LABEL[seat.side]}, sector ${seat.sector}, row ${seat.row}, seat ${seat.number}` : `Seat ${t.seatId}`;
          return (
            <li key={t.id} className="ticket">
              <div>
                <h2>{m ? `${m.home} vs ${m.away}` : `Match ${t.matchId}`}</h2>
                {m && <p>{matchDate(m.kickoff)}</p>}
                <p>{where}</p>
              </div>
              {t.qrToken ? <QrImage token={t.qrToken} label={`QR code of your ticket for ${where}`} /> : <p role="status">Preparing your ticket…</p>}
            </li>
          );
        })}
      </ul>
    </>
  );
}

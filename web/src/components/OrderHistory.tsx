import { useCallback, useEffect, useState } from "react";
import { api, ApiError } from "../api/client";
import { matchDate, money } from "../format";

interface PastOrder {
  id: string;
  home: string;
  away: string;
  kickoff: string;
  status: string;
  totalCents: number;
  seats: number[];
  createdAt: string;
  discountCents?: number;
  seasonPass?: boolean;
}
interface Page {
  items: PastOrder[];
  next: string | null;
}

const LABEL: Record<string, string> = { CREATED: "Waiting for payment", PAID: "Paid", FAILED: "Payment refused", EXPIRED: "Expired", CANCELED: "Cancelled" };
const WHY: Record<string, string> = {
  TOO_LATE: "Cancellation closed 24 hours before kickoff.",
  TICKET_USED: "A ticket of this order was already used at the gate.",
  SEASON_PASS: "Season pass matches cannot be cancelled one by one.",
};

/** Every order of the account, newest first, ten at a time. A paid or pending one can be cancelled. */
export function OrderHistory({ onChange }: { onChange: () => void }) {
  const [orders, setOrders] = useState<PastOrder[]>([]);
  const [next, setNext] = useState<string | null>(null);
  const [asking, setAsking] = useState<string | null>(null);
  const [message, setMessage] = useState("");

  const load = useCallback(async (cursor: string | null) => {
    const page = await api.get<Page>(`/api/me/orders${cursor ? `?cursor=${cursor}` : ""}`).catch(() => null);
    if (!page || !Array.isArray(page.items)) return;
    setOrders((old) => (cursor ? [...old, ...page.items] : page.items));
    setNext(page.next);
  }, []);
  useEffect(() => {
    void load(null);
  }, [load]);

  async function cancel(id: string) {
    setMessage("");
    try {
      await api.post(`/api/orders/${id}/cancel`);
      setMessage("Order cancelled. A paid order is refunded (simulated).");
      await load(null);
      onChange();
    } catch (e) {
      setMessage(WHY[(e as ApiError).code] ?? "This order could not be cancelled.");
    }
    setAsking(null);
  }

  if (!orders.length) return null;
  return (
    <section className="history" aria-labelledby="history-title">
      <h2 id="history-title" className="section-title">Order history</h2>
      {message && <p role="status" className="info">{message}</p>}
      <ul>
        {orders.map((o) => (
          <li key={o.id}>
            <div>
              <strong>{o.home} vs {o.away}</strong>
              <small>{matchDate(o.createdAt)}, {o.seats.length} {o.seats.length === 1 ? "seat" : "seats"}, {money(o.totalCents)}{o.discountCents ? `, ${money(o.discountCents)} loyalty discount` : ""}{o.seasonPass ? ", season pass" : ""}</small>
            </div>
            <span className={`state ${o.status.toLowerCase()}`}>{LABEL[o.status] ?? o.status}</span>
            {(o.status === "PAID" || o.status === "CREATED") && !o.seasonPass && new Date(o.kickoff).getTime() > Date.now() && (asking === o.id ? (
              <span className="confirm">
                <button className="refuse" onClick={() => cancel(o.id)}>Yes, cancel it</button>
                <button onClick={() => setAsking(null)}>Keep</button>
              </span>
            ) : <button onClick={() => setAsking(o.id)}>Cancel order</button>)}
          </li>
        ))}
      </ul>
      {next && <button onClick={() => load(next)}>Show older orders</button>}
    </section>
  );
}

import { useEffect, useRef, type KeyboardEvent } from "react";
import { money } from "../format";

export type PayStage = "ready" | "processing" | "slow" | "approved" | "refused" | "expired" | "pending" | "error";

export interface Receipt {
  orderId: string;
  title: string;
  when: string;
  lines: { label: string; cents: number }[];
  totalCents: number;
}

/** What the terminal screen says in each state. The state always comes from the order on the server. */
const SCREEN: Record<PayStage, { title: string; text: string; tone: "idle" | "wait" | "ok" | "no" | "off" }> = {
  ready: { title: "Ready to pay", text: "Tap your card on the reader.", tone: "idle" },
  processing: { title: "Processing", text: "Talking to the bank…", tone: "wait" },
  slow: { title: "Still waiting", text: "The bank is slow. Your seats stay held.", tone: "wait" },
  approved: { title: "Approved", text: "Payment accepted. Printing your receipt.", tone: "ok" },
  refused: { title: "Refused", text: "The payment was not accepted, so your seats were released.", tone: "no" },
  expired: { title: "No answer", text: "The bank did not answer in time, so your seats were released.", tone: "off" },
  pending: { title: "Not confirmed yet", text: "Your seats stay held. Look in My tickets in a moment.", tone: "wait" },
  error: { title: "Not sent", text: "The payment could not be started. Nothing was taken.", tone: "no" },
};

const MARK: Record<string, string> = { ok: "M14 30l11 11 22-24", no: "M17 17l26 26M43 17 17 43", off: "M16 30h28" };

export function PaymentTerminal({ stage, amountCents, receipt, onTap, onClose, onTickets }: {
  stage: PayStage;
  amountCents: number;
  receipt: Receipt | null;
  onTap: () => void;
  onClose: () => void;
  onTickets: () => void;
}) {
  const box = useRef<HTMLDivElement>(null);
  const screen = SCREEN[stage];
  const busy = stage === "processing" || stage === "slow";

  // focus moves into the dialog and goes back where it was when it closes
  useEffect(() => {
    const before = document.activeElement as HTMLElement | null;
    document.body.style.overflow = "hidden";
    return () => {
      document.body.style.overflow = "";
      before?.focus?.();
    };
  }, []);
  useEffect(() => {
    (box.current?.querySelector<HTMLElement>("button.primary:not(:disabled)") ?? box.current)?.focus();
  }, [stage]);

  function keys(e: KeyboardEvent) {
    if (e.key === "Escape" && !busy) return onClose();
    if (e.key !== "Tab") return;
    const items = Array.from(box.current?.querySelectorAll<HTMLElement>("button:not(:disabled)") ?? []);
    if (!items.length) return e.preventDefault();
    const first = items[0]!, last = items[items.length - 1]!;
    if (e.shiftKey && document.activeElement === first) (e.preventDefault(), last.focus());
    else if (!e.shiftKey && document.activeElement === last) (e.preventDefault(), first.focus());
  }

  return (
    <div className="modal">
      <div className="modal-box checkout" role="dialog" aria-modal="true" aria-labelledby="pay-title" tabIndex={-1} ref={box} onKeyDown={keys}>
        <h2 id="pay-title" className="sr-only">Payment terminal (simulated)</h2>
        <div className={`terminal tone-${screen.tone}`}>
          <div className="slot" aria-hidden="true" />
          <div className="lcd">
            <span className="amount">{money(amountCents)}</span>
            {MARK[screen.tone] ? (
              <svg key={stage} className="mark" viewBox="0 0 60 60" aria-hidden="true"><circle cx="30" cy="30" r="27" pathLength="1" /><path d={MARK[screen.tone]} pathLength="1" /></svg>
            ) : (
              <span className="waves" aria-hidden="true"><i /><i /><i /></span>
            )}
            <div role="status" aria-live="assertive">
              <strong>{screen.title}</strong>
              <p>{screen.text}</p>
            </div>
          </div>
          <div className="lamps" aria-hidden="true"><i /><i /><i /><i /></div>
          <div className="keys" aria-hidden="true">{["1", "2", "3", "4", "5", "6", "7", "8", "9", "✕", "0", "✓"].map((k) => <span key={k}>{k}</span>)}</div>
        </div>

        {stage === "approved" && receipt && (
          <div className="receipt-feed">
            <div className="receipt" aria-label="Receipt">
              <b>Blaugrana</b>
              <p>{receipt.title}<br />{receipt.when}</p>
              <ul>{receipt.lines.map((l) => <li key={l.label}><span>{l.label}</span><span>{money(l.cents)}</span></li>)}</ul>
              <p className="receipt-total"><span>Total</span><span>{money(receipt.totalCents)}</span></p>
              <p>Order {receipt.orderId.slice(0, 8)}<br />Simulated payment. No money was taken.</p>
            </div>
          </div>
        )}

        <div className="modal-actions">
          {stage === "ready" && <button className="primary" onClick={onTap}>Tap to pay (simulated)</button>}
          {stage === "approved" && <button className="primary" onClick={onTickets}>See my tickets</button>}
          {!busy && <button onClick={onClose}>{stage === "ready" ? "Cancel" : "Close"}</button>}
        </div>
      </div>
    </div>
  );
}

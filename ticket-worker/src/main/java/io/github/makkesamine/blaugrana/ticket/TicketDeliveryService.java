package io.github.makkesamine.blaugrana.ticket;

import io.github.makkesamine.blaugrana.common.OrderEvent;
import io.github.makkesamine.blaugrana.common.QrToken;
import java.security.PrivateKey;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * For a paid order: signs a QR token for each ticket and puts a test e-mail in the mailbox table.
 * One transaction, and an event that was already handled is ignored, so replaying a whole topic
 * changes nothing (no second token, no second e-mail).
 */
@Service
public class TicketDeliveryService {

    private static final String CONSUMER = "ticket-worker";

    private final JdbcClient jdbc;
    private final PrivateKey qrKey;

    public TicketDeliveryService(JdbcClient jdbc, PrivateKey qrKey) {
        this.jdbc = jdbc;
        this.qrKey = qrKey;
    }

    private record Ticket(UUID id, long matchId, int seatId, String nonce) {}

    /** @return true if the event was handled now, false if it had already been handled. */
    @Transactional
    public boolean process(OrderEvent event) {
        int fresh = jdbc.sql("INSERT INTO processed_event (consumer, event_id) VALUES (:c, :e) ON CONFLICT DO NOTHING")
                .param("c", CONSUMER).param("e", Long.toString(event.eventId())).update();
        if (fresh == 0) return false;

        List<Ticket> tickets = jdbc.sql("SELECT id, match_id, seat_id, qr_nonce FROM ticket WHERE order_id = :o AND qr_token IS NULL ORDER BY seat_id")
                .param("o", event.orderId())
                .query((rs, n) -> new Ticket(rs.getObject("id", UUID.class), rs.getLong("match_id"), rs.getInt("seat_id"), rs.getString("qr_nonce"))).list();
        for (Ticket t : tickets) {
            String token = QrToken.create(qrKey, new QrToken.Payload(t.id().toString(), t.matchId(), t.seatId(), t.nonce()));
            jdbc.sql("UPDATE ticket SET qr_token = :t, delivered_at = now() WHERE id = :i AND qr_token IS NULL")
                    .param("t", token).param("i", t.id()).update();
        }
        String email = jdbc.sql("SELECT email FROM app_user WHERE id = :u").param("u", event.userId()).query(String.class).single();
        jdbc.sql("INSERT INTO test_mail (order_id, to_email, subject, body) VALUES (:o, :e, :s, :b)")
                .param("o", event.orderId()).param("e", email)
                .param("s", "Your tickets for match " + event.matchId())
                .param("b", "Order " + event.orderId() + ": " + tickets.size() + " ticket(s), seats " + event.seatIds()
                        + ". Your QR codes are in your account.")
                .update();
        return true;
    }
}

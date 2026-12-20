package io.github.makkesamine.blaugrana.ticket;

import io.github.makkesamine.blaugrana.common.OrderEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class OrderPaidListener {

    private static final Logger log = LoggerFactory.getLogger(OrderPaidListener.class);

    private final TicketDeliveryService delivery;

    public OrderPaidListener(TicketDeliveryService delivery) {
        this.delivery = delivery;
    }

    @KafkaListener(topics = "order.paid", groupId = "ticket-worker")
    void onOrderPaid(String json) {
        OrderEvent event = OrderEvent.fromJson(json); // a message that cannot be read goes to the dead-letter topic
        boolean handled = delivery.process(event);
        log.info("order.paid {} {}", event.orderId(), handled ? "delivered" : "already handled");
    }
}

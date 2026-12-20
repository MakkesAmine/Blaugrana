-- Hold id kept on the order (to free or sell the Redis hold), QR token and delivery of a ticket.
ALTER TABLE orders ADD COLUMN hold_id text;
ALTER TABLE ticket ADD COLUMN qr_token text, ADD COLUMN delivered_at timestamptz;

-- Mailbox of the test environment: no real e-mail is ever sent.
CREATE TABLE test_mail (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id   uuid        NOT NULL REFERENCES orders (id),
    to_email   text        NOT NULL,
    subject    text        NOT NULL,
    body       text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

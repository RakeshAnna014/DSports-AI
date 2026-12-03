-- A payment says what it pays for. Until now a ground booking reused payments.order_id and every step guessed "order first, then booking" (ADR-017 follow-up).
-- Forward-only; existing rows are ORDER unless their id is a ground booking.
ALTER TABLE payments ADD COLUMN payable_type VARCHAR(10) NOT NULL DEFAULT 'ORDER';
UPDATE payments SET payable_type = 'BOOKING' WHERE order_id IN (SELECT id FROM ground_bookings);
ALTER TABLE payments ADD CONSTRAINT ck_payments_payable_type CHECK (payable_type IN ('ORDER', 'BOOKING'));
CREATE INDEX idx_payments_payable ON payments (payable_type, order_id);

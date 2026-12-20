-- Delivery OTP: the customer shows a 6-digit code from their order details
-- and the delivering rider must enter it to mark the order delivered.
-- Multi-store orders carry the code on the parent (one delivery, one code);
-- single orders carry it on the order itself. Rows created before this
-- migration have NULL delivery_otp and remain deliverable without a code
-- (grandfathered in-flight orders). Attempts lock the code after 5 wrong
-- tries; admins can reset it (new code, attempts cleared).
ALTER TABLE orders ADD COLUMN delivery_otp TEXT;
ALTER TABLE orders ADD COLUMN delivery_otp_attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE parent_orders ADD COLUMN delivery_otp TEXT;
ALTER TABLE parent_orders ADD COLUMN delivery_otp_attempts INTEGER NOT NULL DEFAULT 0;

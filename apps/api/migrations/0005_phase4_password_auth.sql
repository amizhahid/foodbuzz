-- Phase 4: password auth (registration for customer/restaurant/rider,
-- password login for every role, forgot-password via email reset codes,
-- optional email verification). Email verification is NOT mandatory.

ALTER TABLE users ADD COLUMN password_hash TEXT;
ALTER TABLE users ADD COLUMN email_verified_at INTEGER;

ALTER TABLE otp_codes ADD COLUMN purpose TEXT NOT NULL DEFAULT 'login';
CREATE INDEX idx_otp_purpose_email ON otp_codes(purpose, email, created_at);

CREATE TABLE password_login_attempts (
  id TEXT PRIMARY KEY,
  email TEXT NOT NULL,
  ip_hash TEXT NOT NULL,
  success INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_pw_attempts_email ON password_login_attempts(email, created_at);
CREATE INDEX idx_pw_attempts_ip ON password_login_attempts(ip_hash, created_at);

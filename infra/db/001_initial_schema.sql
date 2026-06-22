-- ============================================================================
-- Capstone Project: Secure Commercial Transactions & Payment Gateway
-- NT219 - Cryptography
--
-- PostgreSQL Schema — Version 001
-- Covers all phases: Auth (0A–0D), Tokenization (1), Order (2),
--   Fraud (3), 3DS (4), Capture (5), Reconciliation & Settlement (6),
--   Notification (7), Audit & Key Management.
--
-- Designed for PCI-DSS compliance principles:
--   • PAN is NEVER stored – tokenized at PSP level
--   • Transaction data encrypted at rest (envelope encryption via KMS/HSM)
--   • PII columns marked and encrypted
--   • Refresh tokens hashed (SHA-256), never stored in plaintext
--   • Passwords hashed with per-user salt (SHA-256 + salt, not bcrypt/scrypt
--     per project spec; but consider upgrading to argon2id for production)
--   • Immutable audit trail with HMAC chaining
--   • Row-level security policies for tenant isolation (future)
-- ============================================================================

BEGIN;

-- ============================================================================
-- 1. ENUMS
-- ============================================================================

CREATE TYPE user_role AS ENUM (
    'customer',       -- End consumer
    'merchant_admin', -- Merchant back-office
    'support',        -- Customer support (limited access)
    'finance',        -- Finance / reconciliation team
    'admin'           -- System administrator
);

CREATE TYPE mfa_type AS ENUM (
    'totp',          -- Time-based OTP (Authenticator App)
    'sms',           -- SMS OTP
    'email_otp',     -- Email OTP
    'backup_code'    -- One-time backup codes
);

CREATE TYPE device_trust_level AS ENUM (
    'unknown',
    'known',
    'trusted'
);

CREATE TYPE order_status AS ENUM (
    'pending',
    'approved',
    'shipped',
    'delivered',
    'cancelled',
    'refunded'
);

CREATE TYPE payment_status AS ENUM (
    'pending',
    'authorized',
    'captured',
    'failed',
    'refunded',
    'partially_refunded',
    'chargeback'
);

CREATE TYPE currency_code AS ENUM (
    'USD', 'EUR', 'GBP', 'VND', 'JPY', 'SGD', 'AUD', 'CAD'
);

CREATE TYPE fraud_action AS ENUM (
    'allow',
    'challenge_3ds',   -- Trigger 3DS step-up
    'manual_review',
    'block',
    'block_permanent'
);

CREATE TYPE three_ds_status AS ENUM (
    'not_attempted',
    'authenticated',       -- Frictionless (low risk)
    'challenge_required',  -- SCA needed
    'challenge_passed',
    'challenge_failed',
    'auth_failed',
    'unavailable'
);

CREATE TYPE reconciliation_status AS ENUM (
    'pending',
    'matched',
    'discrepancy',
    'missing_in_report',
    'missing_in_system',
    'resolved'
);

CREATE TYPE settlement_status AS ENUM (
    'pending',
    'processing',
    'completed',
    'failed',
    'reversed'
);

CREATE TYPE audit_event_type AS ENUM (
    'login',
    'login_failed',
    'logout',
    'token_refresh',
    'mfa_enrolled',
    'mfa_verified',
    'session_revoked',
    'password_changed',
    'order_created',
    'order_status_changed',
    'payment_authorized',
    'payment_captured',
    'payment_failed',
    'payment_refunded',
    'fraud_flagged',
    'fraud_reviewed',
    'three_ds_attempted',
    'three_ds_result',
    'reconciliation_run',
    'settlement_initiated',
    'settlement_completed',
    'key_rotated',
    'admin_action'
);

-- ============================================================================
-- 2. AUTHENTICATION & USER MANAGEMENT (PHASE 0A–0D)
-- ============================================================================

-- Core user table. PII columns encrypted at rest.
CREATE TABLE users (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email           TEXT NOT NULL UNIQUE,
    email_verified  BOOLEAN NOT NULL DEFAULT FALSE,
    password_hash   TEXT NOT NULL,          -- SHA-256(salt || password)
    password_salt   TEXT NOT NULL,          -- Per-user random salt (hex)
    display_name    TEXT,
    role            user_role NOT NULL DEFAULT 'customer',

    -- PII encrypted with envelope encryption
    -- Column-level encryption key referenced from KMS
    phone_encrypted     BYTEA,
    shipping_address_encrypted BYTEA,

    -- Account state
    is_active           BOOLEAN NOT NULL DEFAULT TRUE,
    is_locked           BOOLEAN NOT NULL DEFAULT FALSE,
    locked_until        TIMESTAMPTZ,        -- Temporary lock
    failed_login_count  INT NOT NULL DEFAULT 0,
    last_login_at       TIMESTAMPTZ,
    last_login_ip       INET,

    -- Metadata
    preferred_language  TEXT NOT NULL DEFAULT 'en',
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at          TIMESTAMPTZ         -- Soft delete
);

CREATE INDEX idx_users_email ON users (email) WHERE deleted_at IS NULL;

-- Multi-factor authentication methods per user
CREATE TABLE mfa_methods (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    mfa_type        mfa_type NOT NULL,
    -- Encrypted secret (for TOTP) or phone number reference
    secret_encrypted BYTEA NOT NULL,
    is_primary      BOOLEAN NOT NULL DEFAULT FALSE,
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    last_used_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- Only one active primary per user
    CONSTRAINT unique_primary_mfa UNIQUE (user_id, is_primary)
        DEFERRABLE INITIALLY DEFERRED
);

CREATE INDEX idx_mfa_user ON mfa_methods (user_id);

-- Refresh tokens (hashed). One user can have many (multi-device).
CREATE TABLE refresh_tokens (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash      TEXT NOT NULL UNIQUE,   -- SHA-256(token_value)
    device_id       TEXT NOT NULL,          -- Device fingerprint hash
    device_info     JSONB,                  -- user_agent, platform, etc.
    ip_address      INET NOT NULL,
    -- Token lifecycle
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked         BOOLEAN NOT NULL DEFAULT FALSE,
    revoked_at      TIMESTAMPTZ,
    revoked_reason  TEXT,                   -- e.g., 'logout', 'admin_revoke', 'new_device'
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_refresh_token_user ON refresh_tokens (user_id);
CREATE INDEX idx_refresh_token_hash ON refresh_tokens (token_hash);
CREATE INDEX idx_refresh_token_active ON refresh_tokens (user_id, revoked)
    WHERE revoked = FALSE;

-- Track login attempts (for rate-limiting & audit)
CREATE TABLE login_attempts (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         UUID REFERENCES users(id) ON DELETE SET NULL,
    email_attempted TEXT NOT NULL,           -- Email used in attempt
    ip_address      INET NOT NULL,
    device_id       TEXT,
    was_successful  BOOLEAN NOT NULL DEFAULT FALSE,
    failure_reason  TEXT,                    -- e.g., 'wrong_password', 'account_locked'
    attempted_at    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_login_attempts_user ON login_attempts (user_id, attempted_at DESC);
CREATE INDEX idx_login_attempts_ip ON login_attempts (ip_address, attempted_at DESC);
-- Partition by month for large-scale deployments
-- (Declarative partitioning not shown for brevity; see partitioning section)

-- Multi-device session registry
CREATE TABLE user_sessions (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id       TEXT NOT NULL,
    device_info     JSONB,
    ip_address      INET NOT NULL,
    trust_level     device_trust_level NOT NULL DEFAULT 'unknown',
    -- First seen / last activity
    first_seen_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_active_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- Session expiry (mirrors Redis TTL for durability)
    expires_at      TIMESTAMPTZ NOT NULL,
    is_active       BOOLEAN NOT NULL DEFAULT TRUE
);

-- Partial unique index: only one active session per user per device
CREATE UNIQUE INDEX idx_user_sessions_active_device
    ON user_sessions (user_id, device_id)
    WHERE is_active = TRUE;

CREATE INDEX idx_user_sessions_user ON user_sessions (user_id);

-- JWT blacklist (revoked before natural expiry)
CREATE TABLE token_blacklist (
    jti             TEXT PRIMARY KEY,        -- JWT ID
    user_id         UUID REFERENCES users(id) ON DELETE SET NULL,
    expires_at      TIMESTAMPTZ NOT NULL,    -- Auto-cleanup after this
    revoked_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_blacklist_expires ON token_blacklist (expires_at);
-- Auto-remove expired entries (via pg_cron or application scheduler)

-- ============================================================================
-- 3. PAYMENT TOKENIZATION (PHASE 1)
-- ============================================================================

-- PSP payment sessions (one per checkout flow)
CREATE TABLE payment_sessions (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    psp_session_id  TEXT NOT NULL UNIQUE,    -- PSP-provided session identifier
    user_id         UUID REFERENCES users(id), -- NULL for guest checkout
    amount          NUMERIC(12, 2) NOT NULL,
    currency        currency_code NOT NULL DEFAULT 'USD',
    psp_name        TEXT NOT NULL,            -- 'stripe', 'adyen', 'braintree'
    psp_public_key  TEXT NOT NULL,            -- Key used for client-side encryption
    status          TEXT NOT NULL DEFAULT 'created',
    -- Envelope encryption params for PSP key wrapping
    encrypted_dek   BYTEA,                   -- Encrypted Data Encryption Key
    metadata        JSONB,
    expires_at      TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at    TIMESTAMPTZ
);

CREATE INDEX idx_payment_sessions_user ON payment_sessions (user_id);
CREATE INDEX idx_payment_sessions_psp ON payment_sessions (psp_session_id);

-- Long-lived payment tokens (replacing PAN in vault)
CREATE TABLE payment_tokens (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID REFERENCES users(id) ON DELETE CASCADE,
    psp_token_id    TEXT NOT NULL UNIQUE,     -- PSP vault token reference
    psp_name        TEXT NOT NULL,
    -- Token metadata (NOT the PAN)
    token_type      TEXT NOT NULL DEFAULT 'vault', -- 'vault', 'network', 'fpe'
    card_last_four  TEXT,                    -- Last 4 digits for UX (not PCI scope)
    card_brand      TEXT,                    -- 'visa', 'mastercard', 'amex'
    card_expiry_month INT,
    card_expiry_year  INT,
    -- Binding
    device_fingerprint TEXT,
    is_default      BOOLEAN NOT NULL DEFAULT FALSE,
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_used_at    TIMESTAMPTZ
);

CREATE INDEX idx_payment_tokens_user ON payment_tokens (user_id);
CREATE INDEX idx_payment_tokens_psp ON payment_tokens (psp_token_id);

-- Ephemeral one-time-use tokens (nonce)
CREATE TABLE ephemeral_tokens (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    psp_token_id    UUID NOT NULL REFERENCES payment_tokens(id) ON DELETE CASCADE,
    session_id      UUID NOT NULL REFERENCES payment_sessions(id) ON DELETE CASCADE,
    token_value     TEXT NOT NULL UNIQUE,     -- The ephemeral nonce
    amount          NUMERIC(12, 2) NOT NULL,
    currency        currency_code NOT NULL DEFAULT 'USD',
    -- Binding
    order_id        TEXT,                    -- Bound to a specific order
    device_fingerprint TEXT,
    -- Lifecycle
    is_used         BOOLEAN NOT NULL DEFAULT FALSE,
    used_at         TIMESTAMPTZ,
    expires_at      TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ephemeral_tokens_value ON ephemeral_tokens (token_value)
    WHERE is_used = FALSE;
CREATE INDEX idx_ephemeral_tokens_session ON ephemeral_tokens (session_id);

-- ============================================================================
-- 4. ORDER MANAGEMENT (PHASE 2)
-- ============================================================================

CREATE TABLE orders (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_number    TEXT NOT NULL UNIQUE,     -- Human-readable, e.g., "ORD-20260621-XXXX"
    user_id         UUID REFERENCES users(id),
    -- Guest checkout support
    guest_email     TEXT,
    -- Monetary
    subtotal        NUMERIC(12, 2) NOT NULL,
    tax             NUMERIC(12, 2) NOT NULL DEFAULT 0,
    shipping_cost   NUMERIC(12, 2) NOT NULL DEFAULT 0,
    discount        NUMERIC(12, 2) NOT NULL DEFAULT 0,
    total           NUMERIC(12, 2) NOT NULL,
    currency        currency_code NOT NULL DEFAULT 'USD',
    -- Status
    status          order_status NOT NULL DEFAULT 'pending',
    -- Shipping
    shipping_address_encrypted BYTEA,
    billing_address_encrypted  BYTEA,
    -- Fraud context
    device_fingerprint  TEXT,
    ip_address          INET,
    fraud_score         NUMERIC(5, 4),       -- 0.0000 – 1.0000
    fraud_action        fraud_action,
    -- 3DS context
    three_ds_status     three_ds_status NOT NULL DEFAULT 'not_attempted',
    -- Timestamps
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_orders_user ON orders (user_id);
CREATE INDEX idx_orders_number ON orders (order_number);
CREATE INDEX idx_orders_status ON orders (status);
CREATE INDEX idx_orders_created ON orders (created_at DESC);

CREATE TABLE order_items (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id        UUID NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    product_id      TEXT NOT NULL,           -- SKU / product reference
    product_name    TEXT NOT NULL,
    quantity        INT NOT NULL CHECK (quantity > 0),
    unit_price      NUMERIC(12, 2) NOT NULL,
    total_price     NUMERIC(12, 2) NOT NULL,
    metadata        JSONB
);

CREATE INDEX idx_order_items_order ON order_items (order_id);

-- Order status change audit trail
CREATE TABLE order_status_history (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id        UUID NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    from_status     order_status,
    to_status       order_status NOT NULL,
    changed_by      UUID REFERENCES users(id),     -- NULL = system action
    reason          TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_order_history_order ON order_status_history (order_id, created_at DESC);

-- ============================================================================
-- 5. FRAUD DETECTION (PHASE 3)
-- ============================================================================

-- Fraud rule definitions (configurable)
CREATE TABLE fraud_rules (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name            TEXT NOT NULL UNIQUE,
    description     TEXT,
    rule_type       TEXT NOT NULL,           -- 'velocity', 'amount_threshold', 'geo_check',
                                            -- 'device_reputation', 'behavioral', 'custom'
    -- Rule configuration (JSON)
    config          JSONB NOT NULL DEFAULT '{}',
    -- Scoring
    base_score      NUMERIC(5, 4) NOT NULL,  -- 0.0000 – 1.0000
    action          fraud_action NOT NULL DEFAULT 'allow',
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    priority        INT NOT NULL DEFAULT 100,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Per-transaction fraud scoring results
CREATE TABLE fraud_scores (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_id  UUID,                    -- References transactions.id (set later)
    order_id        UUID REFERENCES orders(id) ON DELETE SET NULL,
    user_id         UUID REFERENCES users(id) ON DELETE SET NULL,
    -- Context captured at scoring time
    amount          NUMERIC(12, 2) NOT NULL,
    currency        currency_code NOT NULL DEFAULT 'USD',
    device_fingerprint TEXT,
    ip_address      INET,
    -- Scoring results
    overall_score   NUMERIC(5, 4) NOT NULL,  -- 0.0000 – 1.0000
    rule_hits       JSONB,                   -- [{rule_id, score, reason}, ...]
    ml_score        NUMERIC(5, 4),           -- ML model output
    ml_model_version TEXT,
    final_action    fraud_action NOT NULL,
    reviewed_by     UUID REFERENCES users(id), -- NULL = auto-action
    review_notes    TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_fraud_scores_transaction ON fraud_scores (transaction_id);
CREATE INDEX idx_fraud_scores_user ON fraud_scores (user_id);
CREATE INDEX idx_fraud_scores_created ON fraud_scores (created_at DESC);

-- Flagged transactions requiring manual review
CREATE TABLE fraud_flagged_transactions (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    fraud_score_id  UUID NOT NULL REFERENCES fraud_scores(id) ON DELETE CASCADE,
    order_id        UUID REFERENCES orders(id),
    user_id         UUID REFERENCES users(id),
    severity        TEXT NOT NULL DEFAULT 'medium',  -- 'low', 'medium', 'high', 'critical'
    reason          TEXT NOT NULL,
    assigned_to     UUID REFERENCES users(id),
    status          TEXT NOT NULL DEFAULT 'open',    -- 'open', 'investigating', 'resolved', 'dismissed'
    resolution      TEXT,
    resolved_by     UUID REFERENCES users(id),
    resolved_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_fraud_flagged_status ON fraud_flagged_transactions (status);
CREATE INDEX idx_fraud_flagged_assigned ON fraud_flagged_transactions (assigned_to)
    WHERE status = 'open';

-- Device fingerprint registry
CREATE TABLE device_fingerprints (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    fingerprint     TEXT NOT NULL UNIQUE,
    user_id         UUID REFERENCES users(id) ON DELETE SET NULL,
    -- Device intelligence
    user_agent      TEXT,
    platform        TEXT,
    screen_resolution TEXT,
    timezone        TEXT,
    language        TEXT,
    installed_fonts TEXT[],
    canvas_fingerprint TEXT,
    webgl_fingerprint TEXT,
    -- Reputation
    first_seen_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    total_visits    INT NOT NULL DEFAULT 1,
    is_suspicious   BOOLEAN NOT NULL DEFAULT FALSE,
    suspicion_reason TEXT
);

CREATE INDEX idx_device_fingerprint_hash ON device_fingerprints (fingerprint);
CREATE INDEX idx_device_fingerprint_user ON device_fingerprints (user_id);

-- ============================================================================
-- 6. 3D SECURE AUTHENTICATION (PHASE 4)
-- ============================================================================

CREATE TABLE three_ds_authentications (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id            UUID NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    user_id             UUID REFERENCES users(id),
    -- 3DS request context
    transaction_id      TEXT NOT NULL UNIQUE,  -- 3DS Server Transaction ID
    three_ds_server_id  TEXT,
    ds_transaction_id   TEXT,                  -- Directory Server transaction ID
    acs_transaction_id  TEXT,                  -- ACS transaction ID
    -- Card info (tokenized)
    payment_token_id    UUID REFERENCES payment_tokens(id),
    -- Device & browser info for risk assessment
    browser_info        JSONB,
    device_fingerprint  TEXT,
    -- Request
    authentication_request JSONB,             -- Full AReq payload
    -- Response
    status              three_ds_status NOT NULL DEFAULT 'not_attempted',
    authentication_response JSONB,            -- Full ARes payload
    challenge_result    JSONB,                -- CRes payload
    -- Cryptographic outputs
    cavv                TEXT,                  -- Cardholder Authentication Verification Value
    eci                 TEXT,                  -- Electronic Commerce Indicator
    ds_signature        TEXT,                  -- Directory Server signature (non-repudiation)
    -- Timestamps
    attempted_at        TIMESTAMPTZ,
    completed_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_3ds_order ON three_ds_authentications (order_id);
CREATE INDEX idx_3ds_transaction ON three_ds_authentications (transaction_id);
CREATE INDEX idx_3ds_status ON three_ds_authentications (status);

-- ============================================================================
-- 7. PAYMENT CAPTURE & TRANSACTIONS (PHASE 5)
-- ============================================================================

-- Core transaction table. PII-level data encrypted with envelope encryption.
-- This is the largest table — consider partitioning by month/quarter.
CREATE TABLE transactions (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id            UUID NOT NULL REFERENCES orders(id) ON DELETE RESTRICT,
    user_id             UUID REFERENCES users(id),
    payment_token_id    UUID REFERENCES payment_tokens(id),

    -- PSP references
    psp_transaction_id  TEXT UNIQUE,
    psp_name            TEXT NOT NULL,
    psp_signature       TEXT,                -- PSP's signature confirming transaction

    -- Monetary
    amount              NUMERIC(12, 2) NOT NULL,
    currency            currency_code NOT NULL DEFAULT 'USD',
    fee                 NUMERIC(12, 2),      -- PSP processing fee
    net_amount          NUMERIC(12, 2),      -- amount - fee

    -- Status
    status              payment_status NOT NULL DEFAULT 'pending',

    -- 3DS linkage
    three_ds_auth_id    UUID REFERENCES three_ds_authentications(id),

    -- Envelope encryption: encrypted payload and wrapped DEK
    encrypted_data      BYTEA NOT NULL,       -- AES-256-GCM ciphertext
    encrypted_dek       BYTEA NOT NULL,       -- DEK wrapped by KMS master key
    encryption_key_id   TEXT,                 -- KMS key identifier used for wrapping
    encryption_version  INT NOT NULL DEFAULT 1,

    -- JWS signed receipt (immutable proof)
    signed_receipt_jws  TEXT,                 -- Header.Payload.Signature
    receipt_signature_key_id TEXT,            -- HSM key id that signed the receipt

    -- Fraud linkage
    fraud_score_id      UUID REFERENCES fraud_scores(id),

    -- Timelines
    authorized_at       TIMESTAMPTZ,
    captured_at         TIMESTAMPTZ,
    failed_at           TIMESTAMPTZ,
    refunded_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Core performance indexes
CREATE INDEX idx_transactions_order ON transactions (order_id);
CREATE INDEX idx_transactions_user ON transactions (user_id);
CREATE INDEX idx_transactions_psp ON transactions (psp_transaction_id);
CREATE INDEX idx_transactions_status ON transactions (status);
CREATE INDEX idx_transactions_created ON transactions (created_at DESC);
-- Composite for reconciliation queries
CREATE INDEX idx_transactions_recon ON transactions (status, created_at)
    WHERE status IN ('captured', 'refunded');

-- Signed receipt storage (immutable)
CREATE TABLE signed_receipts (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_id  UUID NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    receipt_type    TEXT NOT NULL DEFAULT 'payment', -- 'payment', 'refund', 'chargeback'
    jws_payload     TEXT NOT NULL,            -- Full JWS compact serialization
    hsm_key_id      TEXT NOT NULL,            -- HSM key used for signing
    signature_algorithm TEXT NOT NULL DEFAULT 'ES256', -- ECDSA P-256 SHA-256
    -- Non-repudiation metadata
    receipt_hash    TEXT NOT NULL,            -- SHA-256 of canonical receipt data
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- Every receipt is unique and cannot be modified
    CONSTRAINT unique_receipt UNIQUE (transaction_id, receipt_type)
);

CREATE INDEX idx_signed_receipts_tx ON signed_receipts (transaction_id);
CREATE INDEX idx_signed_receipts_hash ON signed_receipts (receipt_hash);

-- Capture event audit log
CREATE TABLE capture_log (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_id  UUID NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    event_type      TEXT NOT NULL,            -- 'authorize', 'capture', 'refund', 'fail'
    psp_response    JSONB,                    -- Raw PSP response
    psp_http_status INT,
    ip_address      INET,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_capture_log_tx ON capture_log (transaction_id, created_at DESC);

-- ============================================================================
-- 8. RECONCILIATION & SETTLEMENT (PHASE 6)
-- ============================================================================

-- PSP settlement reports imported periodically
CREATE TABLE settlement_reports (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    psp_name        TEXT NOT NULL,
    report_date     DATE NOT NULL,
    report_id       TEXT NOT NULL UNIQUE,     -- PSP's report identifier
    -- Raw report content (signed by PSP)
    raw_report      TEXT NOT NULL,
    psp_signature   TEXT,                     -- JWS signature of report
    signature_valid BOOLEAN,                  -- Verified after import
    -- Processing
    status          TEXT NOT NULL DEFAULT 'imported', -- 'imported', 'verified', 'reconciled', 'error'
    error_details   TEXT,
    imported_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    reconciled_at   TIMESTAMPTZ
);

CREATE INDEX idx_settlement_reports_date ON settlement_reports (report_date, psp_name);
CREATE INDEX idx_settlement_reports_status ON settlement_reports (status);

-- Batch reconciliation runs
CREATE TABLE reconciliation_batches (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    batch_reference TEXT NOT NULL UNIQUE,     -- e.g., "REC-2026-06-21-001"
    report_id       UUID REFERENCES settlement_reports(id),
    -- Summary
    total_transactions  INT NOT NULL DEFAULT 0,
    matched_count       INT NOT NULL DEFAULT 0,
    discrepancy_count   INT NOT NULL DEFAULT 0,
    missing_in_report   INT NOT NULL DEFAULT 0,
    missing_in_system   INT NOT NULL DEFAULT 0,
    total_amount        NUMERIC(14, 2) NOT NULL DEFAULT 0,
    -- Non-repudiation: HSM-signed summary
    signed_summary_jws  TEXT,
    hsm_key_id          TEXT,
    -- Status
    status          TEXT NOT NULL DEFAULT 'pending', -- 'pending', 'running', 'completed', 'failed'
    started_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_recon_batches_reference ON reconciliation_batches (batch_reference);
CREATE INDEX idx_recon_batches_status ON reconciliation_batches (status);

-- Line-item reconciliation results
CREATE TABLE reconciliation_results (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    batch_id        UUID NOT NULL REFERENCES reconciliation_batches(id) ON DELETE CASCADE,
    transaction_id  UUID REFERENCES transactions(id),
    -- PSP data
    psp_transaction_id  TEXT,
    psp_amount          NUMERIC(12, 2),
    psp_fee             NUMERIC(12, 2),
    psp_settlement_amount NUMERIC(12, 2),
    -- System data (decrypted for comparison)
    system_amount        NUMERIC(12, 2),
    system_fee           NUMERIC(12, 2),
    -- Matching
    status              reconciliation_status NOT NULL DEFAULT 'pending',
    amount_difference   NUMERIC(12, 2),
    discrepancy_reason  TEXT,
    resolved            BOOLEAN NOT NULL DEFAULT FALSE,
    resolved_by         UUID REFERENCES users(id),
    resolved_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_recon_results_batch ON reconciliation_results (batch_id);
CREATE INDEX idx_recon_results_tx ON reconciliation_results (transaction_id);
CREATE INDEX idx_recon_results_status ON reconciliation_results (status);

-- Settlement (fund movement) requests
CREATE TABLE settlement_requests (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    batch_id        UUID NOT NULL REFERENCES reconciliation_batches(id) ON DELETE CASCADE,
    psp_name        TEXT NOT NULL,
    -- Monetary
    amount          NUMERIC(14, 2) NOT NULL,
    currency        currency_code NOT NULL DEFAULT 'USD',
    fee_total       NUMERIC(12, 2) NOT NULL DEFAULT 0,
    net_amount      NUMERIC(14, 2) NOT NULL,
    -- PSP settlement reference
    psp_settlement_id   TEXT,
    -- Status
    status              settlement_status NOT NULL DEFAULT 'pending',
    -- Webhook verification
    webhook_received    BOOLEAN NOT NULL DEFAULT FALSE,
    webhook_hmac_valid  BOOLEAN,
    -- Timelines
    requested_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_settlement_requests_batch ON settlement_requests (batch_id);
CREATE INDEX idx_settlement_requests_status ON settlement_requests (status);

-- ============================================================================
-- 9. NOTIFICATIONS & RECEIPTS (PHASE 7)
-- ============================================================================

-- Email notification log
CREATE TABLE email_notifications (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID REFERENCES users(id) ON DELETE SET NULL,
    transaction_id  UUID REFERENCES transactions(id) ON DELETE SET NULL,
    email_to        TEXT NOT NULL,
    email_type      TEXT NOT NULL,            -- 'receipt', 'login_alert', 'password_reset',
                                            --  'fraud_alert', 'settlement_report'
    subject         TEXT NOT NULL,
    -- Content (may reference S3 object)
    body_plain      TEXT,
    body_html       TEXT,
    object_storage_path TEXT,                -- S3 key for attachment
    -- Delivery
    status          TEXT NOT NULL DEFAULT 'pending', -- 'pending', 'sent', 'failed', 'bounced'
    provider_message_id TEXT,
    sent_at         TIMESTAMPTZ,
    failed_at       TIMESTAMPTZ,
    failure_reason  TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_email_notifications_user ON email_notifications (user_id);
CREATE INDEX idx_email_notifications_status ON email_notifications (status);

-- Receipt file metadata (S3 object store)
CREATE TABLE receipt_metadata (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_id  UUID NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    user_id         UUID REFERENCES users(id) ON DELETE SET NULL,
    receipt_type    TEXT NOT NULL DEFAULT 'payment',
    storage_path    TEXT NOT NULL,            -- S3/Object storage path
    file_format     TEXT NOT NULL DEFAULT 'application/pdf',
    file_size_bytes BIGINT,
    -- Security
    checksum_sha256 TEXT,                     -- Integrity verification
    acl_scope       TEXT NOT NULL DEFAULT 'user', -- 'user', 'merchant', 'finance'
    is_archived     BOOLEAN NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_receipt_metadata_tx ON receipt_metadata (transaction_id);
CREATE INDEX idx_receipt_metadata_user ON receipt_metadata (user_id);

-- ============================================================================
-- 10. AUDIT & KEY MANAGEMENT
-- ============================================================================

-- Immutable audit trail with HMAC chaining for tamper detection
CREATE TABLE audit_log (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_type      audit_event_type NOT NULL,
    user_id         UUID REFERENCES users(id) ON DELETE SET NULL,
    -- Actor context
    actor_ip        INET,
    actor_session   UUID REFERENCES user_sessions(id) ON DELETE SET NULL,
    -- Resource affected
    resource_type   TEXT,                    -- 'order', 'transaction', 'user', 'key'
    resource_id     TEXT,
    -- Event details
    payload         JSONB,                   -- Event-specific data (NOT sensitive PII)
    -- HMAC chaining for tamper evidence
    -- Each row's HMAC includes previous row's HMAC
    prev_hmac       TEXT,                    -- HMAC of previous row
    row_hmac        TEXT NOT NULL UNIQUE,    -- HMAC-SHA256(prev_hmac || id || payload)
    hmac_key_id     TEXT,                    -- Which HMAC key was used
    -- Timestamp
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_audit_log_event ON audit_log (event_type, created_at DESC);
CREATE INDEX idx_audit_log_user ON audit_log (user_id, created_at DESC);
CREATE INDEX idx_audit_log_resource ON audit_log (resource_type, resource_id);
-- Index for HMAC chain verification
CREATE INDEX idx_audit_log_hmac ON audit_log (row_hmac);
-- Partition by month for large deployments
-- (See partitioning section)

-- HSM/KMS key lifecycle tracking
CREATE TABLE key_rotation_log (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    key_id          TEXT NOT NULL,            -- KMS/HSM key identifier
    key_type        TEXT NOT NULL,            -- 'signing', 'encryption', 'hmac', 'wrapping'
    key_algorithm   TEXT NOT NULL,            -- 'EC-P256', 'RSA-2048', 'AES-256'
    purpose         TEXT NOT NULL,            -- 'receipt_signing', 'transaction_encryption',
                                             --  'token_encryption', 'audit_hmac'
    -- Rotation event
    action          TEXT NOT NULL,            -- 'created', 'rotated', 'deactivated', 'destroyed'
    previous_key_id TEXT,                     -- Previous key in the chain
    activated_at    TIMESTAMPTZ,
    deactivated_at  TIMESTAMPTZ,
    -- Audit
    performed_by    UUID REFERENCES users(id),
    reason          TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_key_rotation_key ON key_rotation_log (key_id);
CREATE INDEX idx_key_rotation_purpose ON key_rotation_log (purpose, action);

-- ============================================================================
-- 11. SCHEMA MIGRATION TRACKING
-- ============================================================================

CREATE TABLE schema_migrations (
    version         INT PRIMARY KEY,
    description     TEXT NOT NULL,
    applied_by      TEXT NOT NULL DEFAULT CURRENT_USER,
    applied_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    checksum        TEXT,                     -- SHA-256 of migration content
    duration_ms     INT
);

-- Record this migration
INSERT INTO schema_migrations (version, description, checksum)
VALUES (1, 'Initial schema: auth, orders, payments, fraud, 3DS, reconciliation, audit',
        'PLACEHOLDER');  -- Replace with actual SHA-256 before production

-- ============================================================================
-- 12. PARTITIONING STRATEGY (Optional — uncomment for production scale)
-- ============================================================================
-- The transactions and audit_log tables benefit from range partitioning
-- by month. Example for transactions:
--
-- CREATE TABLE transactions (
--     LIKE transactions INCLUDING DEFAULTS CONSTRAINTS INDEXES
-- ) PARTITION BY RANGE (created_at);
--
-- CREATE TABLE transactions_2026_06 PARTITION OF transactions
--     FOR VALUES FROM ('2026-06-01') TO ('2026-07-01');
-- CREATE TABLE transactions_2026_07 PARTITION OF transactions
--     FOR VALUES FROM ('2026-07-01') TO ('2026-08-01');
-- ... (new partition each month via pg_partman or cron)

-- ============================================================================
-- 13. ROW-LEVEL SECURITY (Optional — for multi-tenant isolation)
-- ============================================================================
-- ALTER TABLE orders ENABLE ROW LEVEL SECURITY;
-- CREATE POLICY orders_user_isolation ON orders
--     USING (user_id = current_setting('app.current_user_id')::UUID);

-- ============================================================================
-- 14. USAGE NOTES
-- ============================================================================
-- • All PII and transaction data encrypted at rest via envelope encryption
--   (encrypted_data + encrypted_dek columns). Application layer handles
--   encryption/decryption using KMS/HSM.
-- • PAN is NEVER stored in this database. Payment tokens from Phase 1
--   are the only card references persisted.
-- • Refresh tokens are hashed with SHA-256 before storage. Original token
--   value is only ever held in browser's HttpOnly cookie.
-- • The audit_log table uses HMAC chaining: each row's row_hmac = HMAC-SHA256(
--   prev_hmac || id || event_type || created_at || payload). This enables
--   tamper detection by recomputing the chain.
-- • For production, set up pg_cron or application-level scheduler to:
--   - Clean expired rows from token_blacklist
--   - Clean expired ephemeral_tokens
--   - Archive audit_log and transactions older than retention period

COMMIT;

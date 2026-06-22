# Payment Gateway — Secure Commercial Transactions PoC

**NT219 - Cryptography** | Java 21 + Spring Boot + Next.js + Docker

## Quick Start (3 minutes — no Stripe needed)

### Prerequisites

| Tool | Version | Check |
|------|---------|-------|
| Docker + Docker Compose | latest | `docker --version` |
| Node.js | 18+ | `node --version` |

That's it! **No Stripe account, no API keys, no internet required.**

The project runs in **🎭 Mock Payment Mode** by default. All cryptographic operations (JWT signing, JWS receipts, envelope encryption, HMAC chaining) work identically to production mode — just without the external PSP call.

### Start everything

```powershell
# From project root:
docker compose -f infra/docker-compose.yml up -d --build

# Wait ~60 seconds, then:
cd frontend
npm install
npm run dev
```

### Open the app

- **Frontend**: http://localhost:3000
- **Auth** :8081 | **Orders** :8082 | **Payments** :8083 | **Recon** :8084 | **Fraud** :8085

### Test the flow

1. Open http://localhost:3000
2. Click **"Register"** — create account
3. Sign in → **"New Checkout"** → enter amount → **"Pay"**
4. Done! See signed JWS receipt in the response.

---

## Using Real Stripe Test Mode (optional)

If you have a Stripe account and want real PSP integration:

```powershell
# 1. Set environment variable
$env:STRIPE_MOCK_MODE = "false"

# 2. Edit infra/.env and add your test key:
# STRIPE_SECRET_KEY=sk_test_51YourActualTestKey

# 3. Restart the orchestrator
docker compose -f infra/docker-compose.yml up -d --build payment-orchestrator
```

To get Stripe test keys (if you're in a supported country):
1. Register at https://dashboard.stripe.com
2. Toggle **Test Mode** 
3. Copy keys from https://dashboard.stripe.com/test/apikeys

> **Note for Vietnam**: Stripe doesn't support Vietnam for merchant accounts. Use Mock Mode (default) — it's actually better for NT219 experiments since you can focus on the cryptographic operations.

---

## Architecture

```
┌─────────────┐     ┌──────────┐     ┌──────────────┐
│  Next.js FE │────▶│Auth (:8081)│◀───│  PostgreSQL   │
│    :3000    │     └──────────┘     │    :5432      │
└──────┬──────┘                      └──────▲────────┘
       │                              ┌──────┴────────┐
       ├─────────────────────────────▶│Order (:8082)  │
       │                              └───────────────┘
       │                              ┌───────────────┐
       ├─────────────────────────────▶│Orch (:8083)   │──▶ Kafka (:9092)
       │                              │ Mock/Stripe    │       │
       │                              │ JWS signing    │       ▼
       │                              └───────────────┘  Recon (:8084)
       │                              ┌───────────────┐
       └─────────────────────────────▶│Fraud (:8085)  │──▶ Redis (:6379)
                                      │ Rule engine    │
                                      └───────────────┘
```

---

## Command Reference

```powershell
# Start all backend services
docker compose -f infra/docker-compose.yml up -d --build

# View logs for a specific service
docker compose -f infra/docker-compose.yml logs -f payment-orchestrator

# Restart one service after code changes
docker compose -f infra/docker-compose.yml up -d --build --force-recreate auth-service

# Stop everything
docker compose -f infra/docker-compose.yml down

# Reset ALL data (DANGER)
docker compose -f infra/docker-compose.yml down -v

# Optional: Kafka UI
docker compose -f infra/docker-compose.yml --profile tools up -d kafdrop
# → http://localhost:9000

# Optional: PostgreSQL GUI
docker compose -f infra/docker-compose.yml --profile tools up -d pgadmin
# → http://localhost:5050 (admin@payment.local / admin)
```

---

## Database

Schema auto-creates on first PostgreSQL start via `infra/postgres/init/001_initial_schema.sql`.

**22 tables**: users, refresh_tokens, payment_sessions, payment_tokens, ephemeral_tokens, orders, order_items, order_status_history, fraud_rules, fraud_scores, fraud_flagged_transactions, device_fingerprints, three_ds_authentications, transactions, signed_receipts, capture_log, settlement_reports, reconciliation_batches, reconciliation_results, settlement_requests, email_notifications, audit_log, key_rotation_log

Connect directly: `docker exec -it payment-postgres psql -U payment_user -d payment_gateway`

---

## What Mock Mode Actually Does

Even without Stripe, these cryptographic operations run for real:

| Operation | Algorithm | Key |
|-----------|-----------|-----|
| Access Token signing | ECDSA P-256 (ES256) | HSM/SoftHSM |
| Receipt signing (JWS) | ECDSA P-256 (ES256) | HSM/SoftHSM |
| Transaction encryption | AES-256-GCM envelope | KMS-wrapped DEK |
| Audit log chaining | HMAC-SHA256 | HSM/SoftHSM |
| Password hashing | SHA-256 + salt (client + server) | N/A |
| Refresh token storage | SHA-256 hash | N/A |

---

## Security Notes

- ⚠️ **Mock mode by default** — no real payment data anywhere
- PANs are **never stored** in the database — only PSP vault tokens
- JWT tokens signed with ECDSA P-256
- Receipts signed with JWS for non-repudiation
- Audit log uses HMAC chaining for tamper detection
- Refresh tokens stored as SHA-256 hashes

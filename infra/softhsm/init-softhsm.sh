#!/bin/bash
# ============================================================================
# SoftHSM2 Initialization Script
# Creates token and generates cryptographic keys for the Payment Gateway
# ============================================================================
set -e

TOKEN_LABEL="${HSM_TOKEN_LABEL:-PaymentGatewayToken}"
SO_PIN="${HSM_SO_PIN:-12345678}"
USER_PIN="${HSM_USER_PIN:-87654321}"

echo "=== SoftHSM2 Initialization ==="
echo "Token Label: ${TOKEN_LABEL}"

# Check if token already initialized
if softhsm2-util --show-slots 2>/dev/null | grep -q "${TOKEN_LABEL}"; then
    echo "Token '${TOKEN_LABEL}' already initialized. Skipping creation."
else
    echo "Initializing token '${TOKEN_LABEL}'..."

    # Initialize the token
    softhsm2-util --init-token \
        --free \
        --label "${TOKEN_LABEL}" \
        --so-pin "${SO_PIN}" \
        --pin "${USER_PIN}"

    echo "Token initialized successfully."
fi

# Generate keys if they don't exist
echo "Checking for existing keys..."

# EC P-256 key pair for JWT signing (ES256)
if ! pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
    --slot-index 0 --pin "${USER_PIN}" \
    --list-objects --type privkey 2>/dev/null | grep -q "jwt-signing"; then

    echo "Generating EC P-256 key pair for JWT signing (label: jwt-signing)..."
    pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
        --slot-index 0 --pin "${USER_PIN}" \
        --keypairgen \
        --key-type EC:prime256v1 \
        --label jwt-signing \
        --id 01 \
        --usage-sign

    echo "JWT signing key generated."
fi

# EC P-256 key pair for receipt signing (ES256)
if ! pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
    --slot-index 0 --pin "${USER_PIN}" \
    --list-objects --type privkey 2>/dev/null | grep -q "receipt-signing"; then

    echo "Generating EC P-256 key pair for receipt signing (label: receipt-signing)..."
    pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
        --slot-index 0 --pin "${USER_PIN}" \
        --keypairgen \
        --key-type EC:prime256v1 \
        --label receipt-signing \
        --id 02 \
        --usage-sign

    echo "Receipt signing key generated."
fi

# AES-256 key for envelope encryption (key wrapping)
if ! pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
    --slot-index 0 --pin "${USER_PIN}" \
    --list-objects --type secrkey 2>/dev/null | grep -q "master-wrapping"; then

    echo "Generating AES-256 secret key for envelope encryption (label: master-wrapping)..."
    pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
        --slot-index 0 --pin "${USER_PIN}" \
        --keygen \
        --key-type AES:32 \
        --label master-wrapping \
        --id 03 \
        --usage-wrap

    echo "Master wrapping key generated."
fi

# HMAC key for audit log chaining
if ! pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
    --slot-index 0 --pin "${USER_PIN}" \
    --list-objects --type secrkey 2>/dev/null | grep -q "audit-hmac"; then

    echo "Generating HMAC key for audit log chaining (label: audit-hmac)..."
    pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
        --slot-index 0 --pin "${USER_PIN}" \
        --keygen \
        --key-type GENERIC:32 \
        --label audit-hmac \
        --id 04 \
        --usage-sign

    echo "Audit HMAC key generated."
fi

echo ""
echo "=== SoftHSM2 Ready ==="
echo "Slot 0 — Token: ${TOKEN_LABEL}"
echo "Keys available:"
pkcs11-tool --module /usr/lib/softhsm/libsofthsm2.so \
    --slot-index 0 --pin "${USER_PIN}" --list-objects 2>/dev/null || true
echo ""
echo "SoftHSM2 running. Token directory: /var/lib/softhsm/tokens"

# Keep container alive
exec tail -f /dev/null

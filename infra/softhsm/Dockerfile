# ============================================================================
# SoftHSM2 Docker Image — Software HSM Emulator
# Used for cryptographic operations in lab/dev environment
# ============================================================================
FROM debian:bookworm-slim

RUN apt-get update && apt-get install -y --no-install-recommends \
    softhsm2 \
    libsofthsm2 \
    opensc \
    gnutls-bin \
    && rm -rf /var/lib/apt/lists/*

# Create SoftHSM directories
RUN mkdir -p /var/lib/softhsm/tokens /softhsm/config

# Default config
RUN echo "# SoftHSM2 Configuration" > /softhsm/config/softhsm2.conf && \
    echo "directories.tokendir = /var/lib/softhsm/tokens" >> /softhsm/config/softhsm2.conf && \
    echo "objectstore.backend = file" >> /softhsm/config/softhsm2.conf && \
    echo "log.level = INFO" >> /softhsm/config/softhsm2.conf

ENV SOFTHSM2_CONF=/softhsm/config/softhsm2.conf

# Copy initialization script
COPY init-softhsm.sh /usr/local/bin/init-softhsm.sh
RUN chmod +x /usr/local/bin/init-softhsm.sh

ENTRYPOINT ["/usr/local/bin/init-softhsm.sh"]

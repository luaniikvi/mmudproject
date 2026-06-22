rootProject.name = "payment-gateway"

include(
    "common",
    "auth-service",
    "order-service",
    "payment-orchestrator",
    "fraud-engine",
    "reconciliation-worker"
)

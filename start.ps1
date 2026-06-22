# ============================================================================
# Payment Gateway PoC — Quick Start Script (Windows PowerShell)
# ============================================================================
param(
    [switch]$SkipCheck,
    [switch]$Stop
)

$ErrorActionPreference = "Stop"

if ($Stop) {
    Write-Host "Stopping all containers..." -ForegroundColor Yellow
    docker compose -f infra/docker-compose.yml down
    Write-Host "Done." -ForegroundColor Green
    exit 0
}

Write-Host "`n=== Payment Gateway PoC — Startup ===" -ForegroundColor Cyan
Write-Host ""

# --- Check prerequisites ---
if (-not $SkipCheck) {
    Write-Host "[1/5] Checking prerequisites..." -ForegroundColor Yellow
    $errors = 0

    try { docker --version | Out-Null } catch {
        Write-Host "ERROR: Docker not found. Install from https://www.docker.com/products/docker-desktop" -ForegroundColor Red
        $errors++
    }

    try { node --version | Out-Null } catch {
        Write-Host "ERROR: Node.js not found. Install from https://nodejs.org" -ForegroundColor Red
        $errors++
    }

    if ($errors -gt 0) {
        Write-Host "`nFix the errors above and re-run. Use -SkipCheck to bypass." -ForegroundColor Red
        exit 1
    }
    Write-Host "   Prerequisites OK." -ForegroundColor Green
}
else {
    Write-Host "[1/5] Prerequisites check skipped." -ForegroundColor Gray
}

# --- Check Stripe keys (optional — mock mode works without them) ---
Write-Host "[2/5] Checking configuration..." -ForegroundColor Yellow

$envContent = Get-Content -Path "infra/.env" -Raw -ErrorAction SilentlyContinue
if ($envContent -match "sk_test_51ReplaceWithYourRealTestKey") {
    Write-Host "   Stripe keys not configured — using MOCK MODE (default)." -ForegroundColor Gray
    Write-Host "   This is fine for NT219 experiments. All crypto ops work identically." -ForegroundColor Gray
} else {
    Write-Host "   Stripe keys found — real PSP integration enabled." -ForegroundColor Green
}

$feEnv = Get-Content -Path "frontend/.env.local" -Raw -ErrorAction SilentlyContinue
if ($feEnv -match "pk_test_51ReplaceWithYourRealTestKey") {
    Write-Host "WARNING: Stripe publishable key not configured in frontend/.env.local!" -ForegroundColor Red
    Write-Host "  Edit frontend/.env.local and set NEXT_PUBLIC_STRIPE_PUBLISHABLE_KEY" -ForegroundColor Red
    Write-Host "  Then re-run this script." -ForegroundColor Red
    exit 1
}

Write-Host "   Configuration OK." -ForegroundColor Green

# --- Start Docker infrastructure ---
Write-Host "[3/5] Starting Docker infrastructure..." -ForegroundColor Yellow

docker compose -f infra/docker-compose.yml up -d --build

Write-Host "   Waiting for PostgreSQL to be ready..." -ForegroundColor Gray
$retries = 0
do {
    Start-Sleep -Seconds 3
    $healthy = docker inspect --format='{{.State.Health.Status}}' payment-postgres 2>$null
    $retries++
} while ($healthy -ne '"healthy"' -and $healthy -ne "healthy" -and $retries -lt 30)

if ($retries -ge 30) {
    Write-Host "WARNING: PostgreSQL didn't become healthy in time. Check with: docker logs payment-postgres" -ForegroundColor Red
}
else {
    Write-Host "   PostgreSQL is healthy." -ForegroundColor Green
}

Write-Host "   Waiting for Kafka to be ready..." -ForegroundColor Gray
$retries = 0
do {
    Start-Sleep -Seconds 3
    $healthy = docker inspect --format='{{.State.Health.Status}}' payment-kafka 2>$null
    $retries++
} while ($healthy -ne '"healthy"' -and $healthy -ne "healthy" -and $retries -lt 20)

Write-Host "   Kafka status: $healthy" -ForegroundColor Gray

# --- Install Node dependencies ---
Write-Host "[4/5] Installing frontend dependencies..." -ForegroundColor Yellow
Push-Location frontend
npm install --silent 2>$null
Pop-Location
Write-Host "   Dependencies installed." -ForegroundColor Green

# --- Show status ---
Write-Host "[5/5] Checking service health..." -ForegroundColor Yellow
Write-Host ""
Write-Host "Services running:" -ForegroundColor Cyan

$services = @(
    @{Name="PostgreSQL";    Port=5432; Desc="Database"},
    @{Name="Redis";         Port=6379; Desc="Cache / Sessions"},
    @{Name="Kafka";         Port=9092; Desc="Message Queue"},
    @{Name="SoftHSM";       Port=5555; Desc="HSM Emulator (internal)"},
    @{Name="Auth Service";  Port=8081; Desc="Login / Register / JWT"},
    @{Name="Order Service"; Port=8082; Desc="Order CRUD"},
    @{Name="Orchestrator";  Port=8083; Desc="Stripe + Capture"},
    @{Name="Recon Worker";  Port=8084; Desc="Settlement Match"},
    @{Name="Fraud Engine";  Port=8085; Desc="Scoring / Rules"}
)

foreach ($s in $services) {
    $status = "Starting..."
    try {
        $r = Invoke-WebRequest -Uri "http://localhost:$($s.Port)/actuator/health" -TimeoutSec 2 -ErrorAction Stop
        $status = if ($r.StatusCode -eq 200) { "OK" } else { "WARN" }
    }
    catch {
        $status = "Waiting..."
    }
    Write-Host ("  {0,-20} :{1,-6} [{2}] {3}" -f $s.Name, $s.Port, $status, $s.Desc)
}

Write-Host ""
Write-Host "========================================================" -ForegroundColor Cyan
Write-Host "  Start the frontend with:" -ForegroundColor White
Write-Host "    cd frontend && npm run dev" -ForegroundColor Green
Write-Host ""
Write-Host "  Open: http://localhost:3000" -ForegroundColor Green
Write-Host "========================================================" -ForegroundColor Cyan
Write-Host ""
Write-Host "Useful commands:" -ForegroundColor Gray
Write-Host "  docker compose -f infra/docker-compose.yml logs -f   (watch all logs)"
Write-Host "  docker compose -f infra/docker-compose.yml down       (stop everything)"
Write-Host "  .\start.ps1 -Stop                                     (stop everything)"

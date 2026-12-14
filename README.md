# Spring Cloud API Gateway (`api-gateway`)

Dockerized **Spring Cloud Gateway** (Java 21, Spring Boot `3.4.3`, Spring Cloud `2024.0.0`) paired with **Redis `7-alpine`** on port `8090`. It acts as the security, rate-limiting, CORS, and resilience perimeter for all **Spring Boot business APIs (`/api/**`)**.

> **Scope Boundary:** This gateway routes **Spring Boot `/api/**` traffic only**. Liferay Portal and Headless APIs are served directly via `https://liferay.react.local.com` (`nginx-edge` + Liferay OAuth2 PKCE) and are intentionally excluded here.

---

## Architecture & Request Flow

```text
React App (https://app.react.local.com)
   │
   ├── 1. POST /api/spend-insights/auth/token   (Authorization: Bearer <Keycloak RS256 JWT>)
   │       └─ Gateway validates Keycloak JWT in RAM (cached JWKS: sig, exp, iss, azp)
   │       └─ Strips spoofed headers, injects X-Gateway-Secret + X-User-Id (sub) + X-Correlation-Id
   │       └─ Forwards to Spring Boot → returns 30-min RS256 auth_token + refresh_token
   │
   ├── 2. GET/POST /api/**                      (Authorization: Bearer <Spring RS256 auth_token>)
   │       └─ Gateway validates Spring JWT in RAM (cached /.well-known/jwks.json)
   │       └─ Enforces Redis rate limit (20 req/s, burst 40) + Resilience4j Circuit Breaker (8s)
   │       └─ Injects X-Gateway-Secret + X-User-Id + X-Correlation-Id → forwards to Spring Boot
   │
   └── 3. POST /api/spend-insights/auth/refresh (Refresh token rotation)
           └─ Bypasses expired access-token check (permitAll)
           └─ Enforces strict Redis rate limit (2 req/s, burst 5) → forwards to Spring Boot
```

### Key Security & Operational Features
- **Local In-RAM JWKS Validation (`SecurityConfig.java`):** Zero per-request network calls to Keycloak or Spring Boot—public keys are cached in memory (~0.5 ms verification).
- **Zero-Trust Header Enforcement (`CorrelationAndGatewaySecretFilter.java`):** Strips any external `X-Gateway-Secret` or `X-User-Id` sent by clients, injects the trusted gateway secret, verified `X-User-Id` (JWT `sub`), and `X-Correlation-Id` (UUID), and logs `[corrId] METHOD /path (user=...) -> STATUS (ms)`.
- **Redis Distributed Rate Limiting:** Separate buckets for general APIs (`20 req/s`, burst `40`) and token refresh (`2 req/s`, burst `5`).
- **Circuit Breaker & Clean Fallback (`FallbackController.java`):** Resilience4j `springBootCB` (`8s` timeout) returns a structured JSON fallback at `/fallback/spring` if Spring Boot is down or unresponsive.
- **Global CORS + Deduplication:** Allows `https://app.react.local.com` and `http://localhost:5173` with `DedupeResponseHeader` (`RETAIN_UNIQUE`) so downstream CORS headers never break browser preflights.

---

## Folder Structure

```text
api-gateway/
├── .env.example                                  # Copy to .env before running (never commit .env)
├── .gitignore                                    # Ignores .env, target/, test-ui/
├── Dockerfile                                    # Multi-stage Maven (Java 21) → lightweight JRE 21 Alpine
├── docker-compose.yml                            # api-gateway (:8090) + redis:7-alpine (:6379)
├── pom.xml                                       # Spring Boot 3.4.3 + Spring Cloud 2024.0.0
├── README.md
└── src/main/
    ├── java/com/company/gateway/
    │   ├── ApiGatewayApplication.java
    │   ├── config/
    │   │   ├── GatewaySecurityProperties.java    # Binds gateway.security.* from .env
    │   │   └── SecurityConfig.java               # Dual RS256 JWKS validator + CORS + route rules
    │   ├── controller/
    │   │   └── FallbackController.java           # Resilience4j /fallback/spring JSON response
    │   └── filter/
    │       └── CorrelationAndGatewaySecretFilter.java  # Strips/injects headers + latency logging
    └── resources/
        ├── application.yml                       # Routes, Redis rate limits, JWKS, CircuitBreaker
        └── application-dev.yml                   # Optional dev profile (adds ngrok-skip-browser-warning)
```

---

## Prerequisites

- **Docker Desktop** installed and running.
- **No local Java or Maven installation required** — the multi-stage `Dockerfile` compiles the JAR inside Docker.

---

## Step-by-Step Setup

### Step 1: Clone the Repo & Create `.env`

**Ubuntu (WSL2) / macOS / Linux:**
```bash
git clone https://github.com/Aditya-883/Api-gateway-setup.git api-gateway
cd api-gateway
cp .env.example .env
```

**Windows (PowerShell):**
```powershell
git clone https://github.com/Aditya-883/Api-gateway-setup.git api-gateway
cd api-gateway
Copy-Item .env.example .env
```

### Step 2: Configure `.env`

Open `.env` and set the values for your environment (especially `SPRING_BOOT_BASE_URL`, `SPRING_JWT_JWKS_URI`, and `GATEWAY_SHARED_SECRET`):

```env
# Spring Boot backend URL (use host.docker.internal:8081 when Spring Boot runs on your host machine)
SPRING_BOOT_BASE_URL=http://host.docker.internal:8081

# Keycloak RS256 validation (used on POST /api/spend-insights/auth/token)
KEYCLOAK_JWK_SET_URI=http://192.168.1.12:8080/keycloak/realms/app-realm/protocol/openid-connect/certs
KEYCLOAK_EXPECTED_ISSUER=https://app.react.local.com/keycloak/realms/app-realm
KEYCLOAK_ALLOWED_CLIENTS=react-app-1
KEYCLOAK_EXPECTED_AUDIENCE=

# Spring Boot JWT validation (used on all other /api/** routes)
SPRING_AUTH_TOKEN_PATH=/api/spend-insights/auth/token
SPRING_AUTH_REFRESH_PATH=/api/spend-insights/auth/refresh
SPRING_JWT_MODE=JWKS
SPRING_JWT_JWKS_URI=http://host.docker.internal:8081/.well-known/jwks.json
SPRING_JWT_SECRET=

# Shared zero-trust secret — must match Spring Boot's expected X-Gateway-Secret value
GATEWAY_SHARED_SECRET=local-test-secret-123456

# Redis (internal Docker service)
REDIS_HOST=redis
REDIS_PORT=6379
```

> **Testing against an ngrok Spring Boot URL?** Set `SPRING_PROFILES_ACTIVE=dev` in `.env` or `docker-compose.yml` to automatically attach the `ngrok-skip-browser-warning: true` header.

### Step 3: Build & Start Containers

```bash
docker compose up -d --build

# Wait ~5 seconds, then verify both containers are running/healthy
docker compose ps
```

### Step 4: Verify Health & Security Guards

**Ubuntu (WSL2) / macOS / Linux:**
```bash
# 1. Health check (expect: HTTP/1.1 200 OK and {"status":"UP"})
curl -i http://localhost:8090/actuator/health

# 2. Unauthenticated Spring Boot call blocked (expect: 401)
curl -s -o /dev/null -w "/api/spend-insights/vehicles -> %{http_code}\n" \
  http://localhost:8090/api/spend-insights/vehicles

# 3. Legacy Liferay /o/ path rejected (expect: 401)
curl -s -o /dev/null -w "/o/c/clients -> %{http_code}\n" \
  http://localhost:8090/o/c/clients

# 4. CORS preflight check (expect: 200 with Access-Control-Allow-Origin)
curl -i -X OPTIONS http://localhost:8090/api/spend-insights/vehicles \
  -H "Origin: https://app.react.local.com" \
  -H "Access-Control-Request-Method: GET"
```

**Windows (PowerShell):**
```powershell
Invoke-RestMethod http://localhost:8090/actuator/health
# Expect: status : UP
```

---

## Environment Variables Reference

| Variable | Default / Example | Required | Purpose |
| :--- | :--- | :--- | :--- |
| `SPRING_BOOT_BASE_URL` | `http://host.docker.internal:8081` | Yes | Upstream Spring Boot base URL |
| `KEYCLOAK_JWK_SET_URI` | `http://192.168.1.12:8080/.../certs` | Yes | Direct LAN/internal JWKS URL for Keycloak `RS256` keys |
| `KEYCLOAK_EXPECTED_ISSUER` | `https://app.react.local.com/keycloak/realms/app-realm` | Yes | Must match the `iss` claim in Keycloak access tokens verbatim |
| `KEYCLOAK_ALLOWED_CLIENTS` | `react-app-1` | Yes | Comma-separated allowed `azp` client IDs |
| `KEYCLOAK_EXPECTED_AUDIENCE` | *(optional / blank)* | No | Optional `aud` claim check |
| `SPRING_AUTH_TOKEN_PATH` | `/api/spend-insights/auth/token` | Yes | Endpoint that accepts a Keycloak JWT to mint a Spring `auth_token` |
| `SPRING_AUTH_REFRESH_PATH` | `/api/spend-insights/auth/refresh` | Yes | Refresh endpoint (`permitAll`, rate-limited at `2/s`, burst `5`) |
| `SPRING_JWT_MODE` | `JWKS` (`JWKS` or `HS256`) | Yes | Validation mode for Spring Boot's `auth_token` |
| `SPRING_JWT_JWKS_URI` | `http://host.docker.internal:8081/.well-known/jwks.json` | If `JWKS` | Spring Boot public JWKS endpoint |
| `SPRING_JWT_SECRET` | *(blank in JWKS mode)* | If `HS256` | Shared HMAC secret (fallback only) |
| `GATEWAY_SHARED_SECRET` | `local-test-secret-123456` | Yes | Secret injected as `X-Gateway-Secret` on every proxied request |

---

## Team Integration Guide

### React Frontend Team
1. Set `VITE_API_GATEWAY_URL=http://localhost:8090` in your frontend `.env`.
2. **Step A (Exchange Token):** After Keycloak login, call `POST http://localhost:8090/api/spend-insights/auth/token` with `Authorization: Bearer <keycloak_access_token>`.
3. **Step B (Call Business APIs):** Send the returned Spring Boot `auth_token` as `Authorization: Bearer <auth_token>` on all `/api/**` requests.
4. **Step C (Refresh):** When `auth_token` expires (30 min), call `POST http://localhost:8090/api/spend-insights/auth/refresh` to rotate it.
5. **No Gateway Changes Needed for New Endpoints:** Any new Spring Boot route under `/api/**` works automatically through the wildcard route.

### Spring Boot Team
1. **Enforce `X-Gateway-Secret`:** Reject any request where `X-Gateway-Secret` is missing or does not match `GATEWAY_SHARED_SECRET` with `403 Forbidden` (blocks direct calls bypassing the gateway).
2. **Use `X-User-Id` for User Identity:** The gateway strips any client-supplied `X-User-Id` and injects the verified JWT `sub` claim. Read `X-User-Id` on `POST /api/spend-insights/auth/token` and embed it as `sub` in your issued `auth_token`.
3. **Expose JWKS:** Serve your `RS256` public key at `GET /.well-known/jwks.json` (unauthenticated or accessible to the gateway container).
4. **Correlate Logs:** Log the incoming `X-Correlation-Id` header so requests can be traced end-to-end across Gateway and Spring Boot.

### Keycloak Team
- Tokens issued to `react-app-1` must be signed with `RS256` and carry `iss: "https://app.react.local.com/keycloak/realms/app-realm"` and `azp: "react-app-1"` (matching `.env`).

---

## Troubleshooting

| Symptom | Cause | Fix |
| :--- | :--- | :--- |
| `401 Unauthorized` on `/auth/token` with a valid Keycloak JWT | `iss` or `azp` claim does not match `.env` | Decode the JWT at `jwt.io` and ensure `KEYCLOAK_EXPECTED_ISSUER` and `KEYCLOAK_ALLOWED_CLIENTS` match verbatim |
| `401 Unauthorized` on `/api/**` with a valid Spring `auth_token` | `SPRING_JWT_JWKS_URI` unreachable from Docker or wrong `SPRING_JWT_MODE` | Confirm `SPRING_JWT_MODE=JWKS` and test `docker exec api-gateway curl -s http://host.docker.internal:8081/.well-known/jwks.json` |
| `503 Service Unavailable` (`/fallback/spring`) | Spring Boot is down, slow (>8s), or bound only to `127.0.0.1` | Verify Spring Boot is running on `:8081` and listening on `0.0.0.0` (accessible via `host.docker.internal:8081`) |
| `429 Too Many Requests` | Redis rate limit triggered (`2/s` on refresh, `20/s` on `/api/**`) | Expected protection; check `X-RateLimit-Remaining` header or wait 1 second |
| `docker compose up --build` fails with DNS timeout | Transient WSL2 Docker DNS blip | Re-run `docker compose up -d --build` |
| Check live gateway request logs | Need to inspect status, latency, or `X-Correlation-Id` | Run `docker logs -f api-gateway` |

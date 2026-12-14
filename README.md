# API Gateway (`api-gateway`)

Dockerized **Spring Cloud Gateway (Java 21) + Redis** acting as the single API entry point between React frontends and backend services (**Liferay DXP** and **Spring Boot**).

No local Java or Maven installation is required—everything builds and runs inside Docker.

## Architecture & Core Features

- **Deny-by-Default Prefix Routing (Zero Path Stripping):**
  - `/o/c/**`, `/o/headless-delivery/**` → **Liferay** (`LIFERAY_BASE_URL`)
  - `/api/**` → **Spring Boot** (`SPRING_BOOT_BASE_URL`)
  - All other paths (e.g., `/o/api`, `/o/oauth2/**`, `/swagger-ui/**`, `/v3/api-docs/**`) are blocked at the gateway.
- **Dual-Validator JWT Security (`SecurityConfig.java`):**
  - **Keycloak JWKS (cached in RAM, ~0.5 ms):** Validates `RS256` signature, `exp`, `iss`, `azp` (`react-app-1`), and optional `aud` on all Liferay routes (`/o/**`) and Spring Boot's initial token-exchange endpoint (`/api/spend-insights/auth/token`).
  - **Spring Boot Token Validator:** Validates Spring Boot's 30-minute `auth_token` (`RS256` JWKS by default, or `HS256` shared secret) on all other `/api/**` routes.
  - **Refresh Endpoint Bypass:** `/api/spend-insights/auth/refresh` bypasses expired access-token validation and applies a strict Redis rate limit (`2 req/s`, burst `5`).
- **Redis Token Bucket Rate Limiting:** Shared reactive rate limiter (`redis:7-alpine`) keyed by authenticated JWT `sub` (or client IP on unauthenticated routes).
- **Resilience4j Circuit Breaker:** Returns clean JSON `503` fallbacks (`/fallback/liferay`, `/fallback/spring`) if an upstream service times out (>8s) or goes down.
- **Observability & Zero-Trust Headers (`CorrelationAndGatewaySecretFilter.java`):**
  - Global CORS (`https://app.react.local.com`, `http://localhost:5173`) with `DedupeResponseHeader` to prevent duplicate CORS header errors.
  - `X-Correlation-Id` generated/forwarded on every request and echoed in responses, with `[correlationId] METHOD /path (user=...) -> STATUS (latency ms)` logged to `stdout`.
  - `X-Gateway-Secret` and `X-User-Id` stripped from external callers and injected by the gateway from verified configuration and JWT `sub` before forwarding upstream.

## Folder Structure

```text
api-gateway/
├── .env.example                          # Copy to .env and configure local values
├── .gitattributes                        # Enforces LF line endings across Windows & WSL2
├── .gitignore
├── Dockerfile                            # Multi-stage Maven + Eclipse Temurin 21 JRE Alpine
├── docker-compose.yml                    # api-gateway (:8090) + internal redis (:6379)
├── pom.xml
├── README.md
└── src/main/
    ├── java/com/company/gateway/
    │   ├── ApiGatewayApplication.java
    │   ├── config/
    │   │   ├── GatewaySecurityProperties.java
    │   │   └── SecurityConfig.java
    │   └── filter/
    │       ├── CorrelationAndGatewaySecretFilter.java
    │       └── FallbackController.java
    └── resources/
        ├── application.yml               # Base routes, Redis rate limits, circuit breakers
        └── application-dev.yml           # Dev-only ngrok-skip-browser-warning header
```

## Quick Start (Windows PowerShell & Ubuntu WSL2)

**Prerequisites:** Docker Desktop running.

### 1. Clone & Create `.env`

**Ubuntu (WSL2) / macOS / Linux:**
```bash
git clone <repo-url> api-gateway
cd api-gateway
cp .env.example .env
```

**Windows (PowerShell):**
```powershell
git clone <repo-url> api-gateway
cd api-gateway
Copy-Item .env.example .env
```

### 2. Update `.env` for Your Environment
Edit `.env` if Spring Boot or Liferay is running on another machine's LAN IP or domain (see the table below), then start the stack:

```bash
docker compose up -d --build
```

### 3. Verify Health
```bash
docker compose ps
curl -i http://localhost:8090/actuator/health
```
Expected response: `HTTP/1.1 200 OK` with `{"status":"UP"}`.

> **Tip:** Changing any value in `.env` does **not** require rebuilding the image—just run `docker compose up -d`.

## Environment Variables (`.env`)

| Variable | Example / Default | Purpose |
| :--- | :--- | :--- |
| `SPRING_PROFILES_ACTIVE` | `dev` (use `prod` in production) | `dev` adds `ngrok-skip-browser-warning: true`; `prod` omits it |
| `KEYCLOAK_JWK_SET_URI` | `http://192.168.1.12:8080/keycloak/realms/app-realm/protocol/openid-connect/certs` | Direct URL used by the gateway to fetch & cache Keycloak public keys |
| `KEYCLOAK_EXPECTED_ISSUER` | `https://app.react.local.com/keycloak/realms/app-realm` | Must match the exact `"iss"` claim inside Keycloak JWTs |
| `KEYCLOAK_ALLOWED_CLIENTS` | `react-app-1` | Comma-separated allowlist for the JWT `azp` claim |
| `KEYCLOAK_EXPECTED_AUDIENCE` | *(empty = skipped)* | Optional `aud` claim check (e.g., `api-gateway` once mapper is added) |
| `LIFERAY_BASE_URL` | `http://192.168.1.8:8080` | Liferay server base URL (LAN IP or domain) |
| `SPRING_BOOT_BASE_URL` | `http://host.docker.internal:8081` | Spring Boot base URL (`host.docker.internal` on same PC, or LAN IP/domain) |
| `SPRING_AUTH_TOKEN_PATH` | `/api/spend-insights/auth/token` | Endpoint where Keycloak JWT is exchanged for Spring `auth_token` |
| `SPRING_AUTH_REFRESH_PATH` | `/api/spend-insights/auth/refresh` | Endpoint where expired `auth_token` is refreshed via `refresh_token` |
| `SPRING_JWT_MODE` | `JWKS` (or `HS256`) | Selects how the gateway validates Spring Boot's 30-min `auth_token` |
| `SPRING_JWT_JWKS_URI` | `http://host.docker.internal:8081/.well-known/jwks.json` | Spring Boot `RS256` JWKS URL when `SPRING_JWT_MODE=JWKS` |
| `SPRING_JWT_SECRET` | *(empty when using `JWKS`)* | Shared secret (32+ bytes) when `SPRING_JWT_MODE=HS256` |
| `GATEWAY_SHARED_SECRET` | `local-test-secret-123456` | Sent upstream in `X-Gateway-Secret` (replace with strong random secret in prod) |

## Route & Security Matrix

| Path Pattern | Auth Validator | Rate Limit | Upstream |
| :--- | :--- | :--- | :--- |
| `/o/c/**`, `/o/headless-delivery/**` | Keycloak JWKS (`RS256`) | 20/s (burst 40) | `LIFERAY_BASE_URL` |
| `${SPRING_AUTH_TOKEN_PATH}` | Keycloak JWKS (`RS256`) | 20/s (burst 40) | `SPRING_BOOT_BASE_URL` |
| `${SPRING_AUTH_REFRESH_PATH}` | Bypassed (verified by Spring) | 2/s (burst 5) | `SPRING_BOOT_BASE_URL` |
| `/api/**` (all other Spring APIs) | Spring Boot JWKS (`RS256`) or `HS256` | 20/s (burst 40) | `SPRING_BOOT_BASE_URL` |
| `/actuator/health`, `/actuator/info` | Public | — | Gateway |
| Everything else (`/o/api`, `/swagger-ui/**`, etc.) | **Denied** | — | Blocked |

## Team Integration Guide

- **React Team:** Set `VITE_API_GATEWAY_URL=http://localhost:8090` (locally). Call Liferay paths (`/o/c/clients/`) with the Keycloak `access_token` and Spring Boot paths (`/api/spend-insights/vehicles`) with Spring Boot's 30-min `auth_token`. Add an Axios response interceptor to catch `401`, call `POST /api/spend-insights/auth/refresh`, and retry the failed request.
- **Spring Boot Team:** Your `/api/**` paths are forwarded unchanged with `Authorization: Bearer <token>`, `X-Correlation-Id`, `X-Gateway-Secret`, and `X-User-Id` (the verified JWT `sub`, stripped from external callers). Use `X-User-Id` as the `sub` claim when minting `auth_token` so Redis rate limits stay isolated per user, expose `/.well-known/jwks.json` for `RS256` validation, and set `server.forward-headers-strategy=framework`.
- **Liferay Team:** Only `/o/c/**` and `/o/headless-delivery/**` are exposed through the gateway. The validated Keycloak JWT is forwarded in `Authorization: Bearer <token>` along with `X-Correlation-Id`, `X-Gateway-Secret`, and `X-User-Id`.

## Verification Tests (Ubuntu WSL2 / Bash)

```bash
# 1. Health check (expect 200 {"status":"UP"})
curl -i http://localhost:8090/actuator/health

# 2. Unauthenticated requests blocked (expect 401)
curl -s -o /dev/null -w "Liferay: %{http_code}\n" http://localhost:8090/o/c/clients/
curl -s -o /dev/null -w "Spring:  %{http_code}\n" http://localhost:8090/api/spend-insights/vehicles
curl -s -o /dev/null -w "Blocked: %{http_code}\n" http://localhost:8090/o/api

# 3. CORS preflight (expect 200 + Access-Control-Allow-Origin)
curl -sI -X OPTIONS http://localhost:8090/o/c/clients/ \
  -H "Origin: https://app.react.local.com" \
  -H "Access-Control-Request-Method: GET" \
  -H "Access-Control-Request-Headers: Authorization"

# 4. Redis rate limit on refresh (expect 429 on requests 6-8)
for i in {1..8}; do
  curl -s -o /dev/null -w "Req $i -> %{http_code}\n" \
    -X POST http://localhost:8090/api/spend-insights/auth/refresh &
done
wait

# 5. Live Keycloak JWT -> Liferay pass-through (replace with real token)
curl -i http://localhost:8090/o/c/clients/ \
  -H "Authorization: Bearer <KEYCLOAK_ACCESS_TOKEN>"
```

## Troubleshooting

- **`401` with a real Keycloak token:** Decode the token at [jwt.io](https://www.google.com/search?q=https%3A%2F%2Fjwt.io) and check that `"iss"` matches `KEYCLOAK_EXPECTED_ISSUER` in `.env` and `"azp"` is listed in `KEYCLOAK_ALLOWED_CLIENTS`. Update `.env` and run `docker compose up -d`.
- **HTML returned instead of JSON from Spring Boot:** Confirm `SPRING_PROFILES_ACTIVE=dev` is set in `.env` while Spring Boot is behind `ngrok-free.dev`.
- **Docker build DNS timeout on WSL2:** Restart Docker Desktop and re-run `docker compose up -d --build`.

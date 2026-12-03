# SnapLink — Cloud-Native URL Shortener

[![CI](https://github.com/likhith4444/snaplink/actions/workflows/ci.yml/badge.svg)](https://github.com/likhith4444/snaplink/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.4-6DB33F?logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-7-DC382D?logo=redis&logoColor=white)
![Kubernetes](https://img.shields.io/badge/Kubernetes-ready-326CE5?logo=kubernetes&logoColor=white)

A production-style URL shortener built with **Spring Boot 3 and Java 21**. It uses **PostgreSQL** for storage, **Redis** for caching and distributed rate limiting, and is ready for **Kubernetes**, with health probes, autoscaling, Prometheus metrics and a GitHub Actions CI/CD pipeline that publishes a container image.

## Architecture

```mermaid
flowchart LR
    U([Client]) --> ING[NGINX Ingress]
    ING --> SVC[Service]
    SVC --> P1[SnapLink Pod]
    SVC --> P2[SnapLink Pod]
    SVC -.HPA scales 2→6.-> P3[SnapLink Pod]
    P1 & P2 & P3 -->|cache-aside reads<br/>rate-limit counters| R[(Redis)]
    P1 & P2 & P3 -->|source of truth<br/>Flyway migrations| DB[(PostgreSQL)]
    PR[Prometheus] -->|/actuator/prometheus| P1 & P2 & P3
    PR --> G[Grafana]
```

### Request flow

**Create** `POST /api/urls`
1. The rate-limit interceptor increments a per-client counter in Redis (`INCR` + `EXPIRE`). Over the limit gets **429** with a `Retry-After` header.
2. The URL is validated (http/https only, has a host, can't point back at SnapLink itself, so no redirect loops).
3. A random 7-character **Base62** code is generated (62⁷ ≈ 3.5 trillion combinations), or a custom alias is checked against reserved words.
4. The row is saved to PostgreSQL. The `UNIQUE` constraint guarantees no duplicate codes, even when two requests race for the same alias.

**Redirect** `GET /{code}`
1. **Cache hit**: the URL comes from Redis in under a millisecond, with no database read.
2. **Cache miss**: the URL is loaded from PostgreSQL, checked for expiry, then cached with a TTL that **never outlives the link's own expiry**.
3. The click is recorded with an atomic `UPDATE ... SET click_count = click_count + 1`, so concurrent clicks are never lost.
4. Returns **302**, not 301, because browsers cache 301s forever, which would stop clicks from being counted.

## Engineering Highlights

| Concern | Approach |
|---|---|
| **Performance** | Cache-aside with Redis; Java 21 virtual threads; HikariCP pooling |
| **Scalability** | Stateless pods behind a Service; HPA on CPU; rate limits stored in Redis so they hold across all replicas |
| **Resilience** | If Redis goes down, redirects fall back to PostgreSQL and the rate limiter fails open, so the app degrades instead of failing |
| **Correctness** | DB unique constraint as the source of truth; atomic click counter; Flyway-managed schema with `ddl-auto=validate` |
| **Security** | URL scheme allow-list, alias validation and reserved words, non-root container with read-only root filesystem and all capabilities dropped |
| **Zero-downtime deploys** | Rolling updates with `maxUnavailable: 0`, readiness/liveness/startup probes, graceful shutdown, PodDisruptionBudget |
| **Observability** | Actuator health groups; Prometheus metrics (`snaplink_redirects_total{cache="hit|miss"}`, `snaplink_urls_created_total`, JVM/HTTP metrics); Grafana in docker-compose |
| **API design** | RFC 7807 Problem Details errors, OpenAPI / Swagger UI, `Location` headers, rate-limit headers |
| **Testing** | Unit tests (Mockito), web-layer tests (`@WebMvcTest`), and end-to-end integration tests on **real PostgreSQL and Redis via Testcontainers** |

## Tech Stack

**Backend:** Java 21, Spring Boot 3.4 (Web, Data JPA, Data Redis, Validation, Actuator), Flyway, springdoc-openapi
**Data:** PostgreSQL 16, Redis 7
**Infra:** Docker (multi-stage, non-root), Kubernetes (Deployment, StatefulSet, Service, Ingress, HPA, PDB, ConfigMap, Secret, Kustomize)
**CI/CD:** GitHub Actions: build, test, JaCoCo coverage, `kubeconform` manifest validation, image push to GitHub Container Registry
**Observability:** Micrometer, Prometheus, Grafana

## Getting Started

### Option 1: Docker Compose (everything in one command)

```bash
docker compose up --build
```

| Service | URL |
|---|---|
| API | http://localhost:8080 |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| Prometheus | http://localhost:9090 |
| Grafana | http://localhost:3000 |

### Option 2: Run the app locally

```bash
docker compose up -d postgres redis   # dependencies only
mvn spring-boot:run
```

### Option 3: Kubernetes (kind / minikube)

```bash
# Build the image and load it into a local kind cluster
docker build -t ghcr.io/likhith4444/snaplink:latest .
kind load docker-image ghcr.io/likhith4444/snaplink:latest

# Deploy everything
kubectl apply -k k8s/
kubectl -n snaplink get pods -w

# Access it without an ingress controller
kubectl -n snaplink port-forward svc/snaplink 8080:80
```

### Run the tests

```bash
mvn verify        # unit + integration tests (Docker must be running for Testcontainers)
```

The coverage report is written to `target/site/jacoco/index.html`.

## API

| Method | Endpoint | Description | Success | Errors |
|---|---|---|---|---|
| `POST` | `/api/urls` | Create a short URL | `201` | `400`, `409`, `429` |
| `GET` | `/{code}` | Redirect to the original URL | `302` | `404`, `410` |
| `GET` | `/api/urls/{code}` | Link details and click count | `200` | `404` |
| `DELETE` | `/api/urls/{code}` | Delete a link (also evicts the cache) | `204` | `404`, `429` |

### Examples

```bash
# Create
curl -s -X POST localhost:8080/api/urls \
  -H "Content-Type: application/json" \
  -d '{"url":"https://github.com/likhith4444","customAlias":"likhith","expiresInDays":30}'
```
```json
{
  "code": "likhith",
  "shortUrl": "http://localhost:8080/likhith",
  "originalUrl": "https://github.com/likhith4444",
  "createdAt": "2026-12-03T04:00:00Z",
  "expiresAt": "2027-01-02T04:00:00Z",
  "clickCount": 0
}
```

```bash
# Follow the redirect
curl -i localhost:8080/likhith
# HTTP/1.1 302
# Location: https://github.com/likhith4444

# Error format (RFC 7807)
curl -s localhost:8080/api/urls/does-not-exist
# {"type":"about:blank","title":"Short URL not found","status":404,"detail":"No short URL found for code 'does-not-exist'", ...}
```

## Configuration

| Env variable | Default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/snaplink` | JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | `snaplink` | DB credentials |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis connection |
| `BASE_URL` | `http://localhost:8080` | Prefix used to build `shortUrl` |
| `RATE_LIMIT_PER_MINUTE` | `30` | Create/delete requests per client per minute |

## Project Structure

```
src/main/java/com/likhith/snaplink/
├── config/        # Typed properties, Clock, OpenAPI, interceptor registration
├── domain/        # JPA entity
├── repository/    # Spring Data repository (atomic click counter)
├── service/       # Business logic, cache-aside, code generation
├── ratelimit/     # Redis fixed-window rate limiter + MVC interceptor
└── web/           # REST controllers, DTOs, RFC 7807 error handling
src/main/resources/db/migration/   # Flyway SQL migrations
k8s/               # Kustomize-ready Kubernetes manifests
monitoring/        # Prometheus + Grafana config for docker-compose
```

## Roadmap

- [ ] Batch click updates through Redis to cut DB writes under heavy traffic
- [ ] Per-link analytics (referrer, country, device) with a time-series table
- [ ] API keys / JWT auth so users can manage their own links
- [ ] Sliding-window rate limiting with a Redis Lua script
- [ ] Helm chart and Argo CD GitOps deployment

## License

MIT

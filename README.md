# Pulse — AI-Powered Incident Diagnosis Platform

A standalone enterprise SRE / operations intelligence portfolio project, separate from the Healthcare platform and Atlas knowledge assistant. All incident and historical case data is fictional.

**Java 21 · Spring Boot · Kafka KRaft · Python 3.12 · optional OpenAI API · agentic workflows · human approval**

Pulse ingests structured incidents, retrieves authorized historical cases, ranks competing root-cause hypotheses, recommends reviewable remediation, and records a human decision. It does not connect to production systems or execute remediation.

## Architecture

```mermaid
flowchart LR
  U[Incident workspace] -->|JWT / structured incident| G[Spring Boot gateway]
  G -->|Atomic transaction| D[(Incident, outbox, audit)]
  D --> O[Outbox publisher]
  O --> K[(Kafka intake)]
  K --> W[Python worker]
  W --> T[Triage]
  T --> H[Historical context]
  H --> R[Hypothesis ranking]
  R --> P[Remediation planner]
  P --> C[Evidence critic]
  C -. optional advisory review .-> L[LLM API]
  C --> S[(Result and budget ledger)]
  S --> Q[(Kafka diagnosis)]
  Q --> G
  G --> A[Human review gate]
  A --> D
  K -. invalid envelope .-> DL[(Dead-letter topics)]
  Q -. invalid result .-> DL
```

| Capability | Implementation |
|---|---|
| Incident ingestion | Authenticated, bounded REST DTO; tenant + external ID unique; conflicting replay returns 409. |
| Kafka integration | Atomic incident/outbox transaction, at-least-once publish, keyed events, separate diagnosis and dead-letter topics. |
| Historical context | Tenant-scoped case retrieval by signal overlap and service; exact evidence IDs and excerpts. |
| Agentic workflow | Six bounded stages: triage, retrieval, hypothesis ranking, remediation planning, evidence critique, human gate. |
| Confidence | Transparent heuristic score, matched and missing signals, alternate hypotheses, conservative ambiguity gate. Not calibrated probability. |
| LLM API | Optional OpenAI Chat Completions. Advisory verdict and exact quote validation; uncertainty may downgrade the gate, but cannot raise confidence, approve or execute. |
| Human approval | Reviewer permission, versioned approve/reject, mandatory reason, terminal decision, audit. Approval is not execution. |
| Reliability | Durable SQLite result cache, broker confirmation before manual offset commit, Java state CAS. |
| Security | JWT, server-derived tenant/role, strict DTOs, separate Java policy gate, no raw incident summary to LLM. |
| Cost | Atomic global daily estimated cost and call reservations, usage reconciliation, token cap, fallback. |
| Operations | State counts, outbox backlog, audit, structured logs, health, tests, CI and evaluation. |

## Quick start (Windows PowerShell)

Prerequisites: Docker Desktop with Compose v2, Python 3.12, Git, internet for container images/dependencies. Suggested 6 GB free RAM and 4 GB disk. No paid model key is needed for local mode.

From the extracted project folder:

```powershell
py scripts/setup_env.py
docker compose up --build -d
docker compose ps
docker compose logs -f gateway worker
```

Wait for the gateway to start; Ctrl+C exits the log view without stopping containers.

```powershell
py scripts/seed.py
py scripts/smoke.py
```

Open **http://localhost:8091**. This is independent of projects using ports 8080 and 8090. Read the generated .env locally for the corresponding password; do not share or commit credentials.

| Account | Tenant | Role |
|---|---|---|
| alpha-operator | Alpha | Submit and browse; cannot approve |
| alpha-reviewer | Alpha | Submit, browse and approve/reject |
| beta-reviewer | Beta | Reviewer capability, Beta-only scope |

### Demo walkthrough

1. Sign in as alpha-operator. Open DEMO-101: connection pool exhaustion is the leading hypothesis (92 heuristic points), with prior case ALPHA-2025-041, supporting signals, proposed plan, verification and rollback review.
2. Open DEMO-107 (database and dependency signals). A tie between competing causes withholds a plan.
3. Open DEMO-108 (one signal). Evidence is insufficient for approval.
4. Sign in as alpha-reviewer, open DEMO-101, enter a rationale, approve or reject. The audit trail and NOT EXECUTED indicator show the decision.
5. Sign in as beta-reviewer. DEMO-109 cannot retrieve Alpha's pool history; DEMO-110 retrieves Beta's partner timeout history.
6. Select Ingest incident, choose a sample or enter a fictional scenario, then watch the queued record transition through Kafka.

Use a new external ID for a fresh decision. Seed replays identical external IDs instead of resetting reviews.

### Optional live LLM review

Use synthetic data only. The model receives computed hypotheses, matched structured signals and authorized synthetic history excerpts, not the user-entered summary. Configure the ignored .env:

```dotenv
DIAGNOSIS_MODE=openai
OPENAI_API_KEY=your-own-key
OPENAI_MODEL=gpt-4o-mini
LLM_INPUT_USD_PER_M=your-current-positive-price
LLM_OUTPUT_USD_PER_M=your-current-positive-price
LLM_DAILY_BUDGET_USD=1
LLM_DAILY_CALLS=50
```

Replace all placeholders. Confirm the chosen model supports JSON Chat Completions and your API account has access. Consult [current provider pricing](https://platform.openai.com/pricing/) in USD per million tokens and [API contract](https://platform.openai.com/docs/api-reference/chat/create). A missing key/invalid price blocks live startup. Estimated cost is not the provider invoice. The single worker uses one global daily budget.

```powershell
docker compose up -d --force-recreate worker
```

Create a **new** incident to exercise the adapter. Diagnosed incidents are replay-safe and will not be re-inferred. Invalid provider quotes, errors or quota denial fall back to local evidence. A valid UNCERTAIN verdict can withhold a plan; SUPPORTED cannot bypass local policy. No tool, shell or change-management integrations are exposed to the LLM.

## REST API

All /api endpoints except login require authenticated bearer JWT. Caller cannot provide tenant or role.

| Method | Path | Result |
|---|---|---|
| POST | /api/auth/login | JWT (15 minutes), resolved actor |
| GET | /api/me | Actor |
| POST | /api/incidents | 202 queued, 200 exact replay, 409 conflicting ID |
| GET | /api/incidents | Latest 100 tenant incidents |
| GET | /api/incidents/{id} | Tenant-scoped diagnosis, version and decision |
| GET | /api/incidents/{id}/audit | Tenant-scoped ordered timeline |
| POST | /api/incidents/{id}/decision | Reviewer-only revision-checked decision |
| GET | /api/stats | Tenant state counts and outbox backlog |
| GET | /actuator/health | Generic health |

Sample incident body:
```json
{"externalId":"INC-101","service":"payments-api","severity":"P1","summary":"Synthetic latency spike","signals":["db_pool_wait","db_pool_exhausted","db_latency"]}
```
Decision body with version from incident detail:
```json
{"version":2,"decision":"APPROVE","reason":"Reviewed evidence; plan requires external change control."}
```

## Test and evaluation

Java 21 and Maven:
```powershell
cd gateway
mvn -B -ntp verify
cd ..
py -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install -r worker/requirements-test.txt
$env:PYTHONPATH="worker"
python -m pytest worker/tests -q
python eval/run.py
```

Java tests run a real embedded Kafka KRaft server and H2. Python tests exercise real SQLite, synthetic history and simulated provider HTTP. Controlled evaluation covers strong, ambiguous, weak, unknown and foreign-tenant scenarios.

[Measured validation](docs/VALIDATION.md) · [Architecture decisions](docs/ARCHITECTURE.md) · [Security and threat model](docs/SECURITY.md) · [Operations runbook](docs/RUNBOOK.md)

Optional browser smoke against the running local stack:

    python -m pip install playwright==1.66.1
    python -m playwright install chromium
    python scripts/browser_smoke.py

Use local/free mode for the browser and API smoke scripts.

## Repository and deployment

- gateway/: Java gateway, SQL schema, browser frontend, embedded Kafka integration tests.
- worker/: Python workflow, Kafka consumer/producer, constrained LLM adapter and tests.
- samples/: fictional history and ten labelled scenarios.
- scripts/: private config generation, idempotent seeding, full-stack smoke.
- eval/: evaluation runner, measured JSON evidence.
- compose.yml: single-node Kafka, gateway and worker, named volumes, loopback-only public gateway.
- .github/workflows/ci.yml: Java, Python/evaluation, Compose smoke jobs.

**Scope:** runnable reference implementation, not a production-certified operations platform. H2 and SQLite are zero-setup single-node persistence, not distributed state. Kafka replication factor is 1. Production requires PostgreSQL with transactional outbox claims, shared durable worker/result/budget store, managed Kafka with TLS/SASL/ACLs, identity provider, managed secrets, telemetry admission, retention controls, independent evaluation and external change management. No automated remediation actions are supported.

# Validation — 19 December 2026

## Actual execution
- Java 21.0.13.1, Spring Boot 3.5.16, Spring Kafka 3.3.16, Kafka 3.9.2 KRaft (actual embedded broker).
- Python 3.12.16, confluent-kafka 2.12.2 and httpx 0.28.1.
- Java Maven verify: **5 integration tests passed**, exercising actual Kafka, JWT, strict DTO, intake idempotency, tenant isolation, outbox delivery, diagnosis result, review role and version guard, audit, duplicate result and invalid result DLT.
- Python pytest: **19 passed** including ten parametrized scenarios, envelope validation, SQLite dedupe, reservations/reconciliation, mocked LLM API contract, quote validation, provider failures, quota and uncertainty veto.
- Full-stack direct-process smoke: **13 checks passed** with the packaged Spring Boot application, real Kafka 3.9.2 broker and Python worker. Seeded ten incidents and seeded them again; all ten were recognized as existing. Approval and rejection were validated; approval recorded NOT_EXECUTED. Cross-tenant details and history were denied. The first live run exposed an HTTP error-dispatch security mismatch (409 returned 403); permitting only servlet ERROR dispatch corrected it and full smoke passed on rerun.
- Browser smoke via headless Chromium: sign in as operator, submit scenario, check hypothesis/history and blocked reviewer controls, sign in as reviewer, approve and inspect decision/audit.
- Node JavaScript syntax checked. Configuration and Python source parsed.

## Controlled evaluation

| Metric | Observed |
|---|---:|
| Leading cause or no cause matches expected | 10/10 |
| Human gate outcome matches expected | 10/10 |
| Tenant-specific historical evidence | 10/10 |
| All returned hypothesis citations resolve | 10/10 |
| Full-stack sequential smoke | 13/13 checks |

See [local evaluation](../eval/evidence/local.json) and [full-stack report](../eval/evidence/full-stack.json) for precise measurements and case-level outcomes. Full-stack smoke elapsed 5,452.84 ms for 13 sequential checks/five submitted incidents including polling; it is not a throughput or per-incident production latency benchmark. Local pipeline latency is bounded in-process synthetic history matching, not Kafka or provider latency.

## Limitations
The ten cases are development fixtures derived from synthetic history, not an independent accuracy benchmark. Confidence is a deterministic heuristic, not a calibrated probability. No live paid LLM call: HTTP response/usage contract was mocked. Local mode is deterministic, not a generative AI model. Docker was unavailable; Compose was configured/parsed, direct Java/Python processes and a real Kafka broker verified equivalently. Compose CI job has not been run remotely. No production actions, external IdP, encryption of local volumes, multibroker resilience, independent red-team evaluation, load test or production SLA.

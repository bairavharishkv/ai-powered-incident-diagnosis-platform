# Architectural decisions

## Boundaries
- **Java** owns authentication, request validation, transactions, domain state, reviewer authorization, version CAS and audit.
- **Kafka** carries pulse.incidents.v1 and pulse.diagnoses.v1; their DLT topics contain invalid records. Three partitions, incident UUID key, at-least-once delivery. One broker with replication factor one is not fault tolerant.
- **Python** owns historic matching, heuristic confidence, plan mapping, optional model review and result cache. No production tools or action execution.
- **Browser** uses same origin, in-memory bearer, periodic polling and evidence display.

```mermaid
stateDiagram-v2
  [*] --> QUEUED: Intake transaction
  QUEUED --> AWAITING_APPROVAL: Evidence and plan eligible
  QUEUED --> NEEDS_INVESTIGATION: Weak, ambiguous, unknown or LLM uncertainty
  QUEUED --> FAILED: Reserved terminal failure contract
  AWAITING_APPROVAL --> APPROVED: Reviewer and version match
  AWAITING_APPROVAL --> REJECTED: Reviewer and version match
  APPROVED --> [*]
  REJECTED --> [*]
  NEEDS_INVESTIGATION --> [*]
  FAILED --> [*]
```

## Diagnosis scoring and workflow
1. Triage: validate bounded event and observed signal identifiers.
2. Retrieve: first filter by tenant; compare patterns by overlap.
3. Rank: score = min(92, round(30 + 50 × matches / historical pattern length + 12 if same service)). Fewer than two matches caps score at 59. Keep top three distinct causes, stable tie-break by evidence ID.
4. Plan: map cause to a fixed catalogue of reviewable procedure, verification and rollback review. No executable commands.
5. Critic: require score ≥65, at least two matching signals and ≥12-point lead. Optional LLM reviews only computed hypotheses and history; exact quotes validated. UNCERTAIN may veto a plan, SUPPORTED cannot bypass policy. Invalid response uses local policy.
6. Gate: Java validates tenant evidence prefix, evidence references, observed-signal subset, threshold/margin and allowlisted plan ID. Only an authorized reviewer can make a terminal decision.

Score is a heuristic ranking, not a verified cause or probability. History may be incomplete; confirm actual telemetry and change owner review. The summary is stored/displayed but not used for inference.

## Failure and replay
Incident + outbox + audit commit atomically. Publisher retries indefinitely with exponential 1–60s backoff. A crash between Kafka acknowledgement and DB update can deliver a duplicate. Worker persists result using tenant+incident ID and immutable envelope digest, publishes to Kafka, flushes then commits offset. A crash before cache persistence can repeat an LLM billable attempt; reservation remains. A crash after result publish but before offset commit results in replay; gateway CAS only transitions QUEUED once. Conflicting replay and malformed intake are quarantined; invalid diagnosis retry twice before DLT. Unexpected storage or broker failures stop the worker without committing, allowing restart and replay. QUEUED records may require manual investigation; no retry/reopen endpoint. A new external ID starts a new review.

## Scale
Use PostgreSQL with INSERT ON CONFLICT and row claims or CDC, shared dedupe/lease and budget stores, replicated Kafka, managed IdP, service identities/ACLs, TLS, independent evaluation, tracing, retention, disaster recovery and change-control. Single-gateway and single-worker demo assumptions are explicit.

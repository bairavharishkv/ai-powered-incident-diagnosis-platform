# Threat model and controls

Only fictional incidents and synthetic runbooks belong in this platform. Do not upload real employer summaries, credentials, logs or personal data.

| Threat | Implemented | Production gap |
|---|---|---|
| Unauthorized access | Expiring signed JWT, issuer validation, BCrypt demo accounts, bounded login throttle | OIDC, revocation, key rotation, rate limits |
| Cross-tenant access | Server account mapping, tenant-qualified SQL, tenant-filtered history, strict DTOs | Dynamic tenant provisioning, broker ACLs |
| Unauthorized or stale review | Reviewer-only, atomic version/status CAS and audit | Separation of duties, append-only external audit, external change ticket |
| Prompt injection | No user free text to model, exact quote and verdict validation, no tools | Adversarial independent evaluation, input classification/redaction |
| Forged results | Private broker, envelope and key checks, source prefix and plan validation | TLS/SASL/producer ACL, stronger service identity and signed provenance |
| Duplicate events | Unique external ID, durable result cache and CAS | Shared caches/leases under multi-replica deployment |
| Cost | Daily atomic reservation, token cap, known prices, no automatic paid retries | Shared budget, actual invoice reconciliation |
| Browser injection | textContent, CSP, no persisted bearer | HTTPS and additional browser security assessment |
| Secrets | Generated environment credentials, ignored .env | Managed secret rotation |
| Retention | Worker DLT metadata only; bounded summary | Encryption, deletion and access policy for result DLT, retention controls |

Compose Kafka is private plaintext; gateway is loopback-bound. Do not expose publicly. Result DLT may hold diagnostic data. Approval is neither action execution nor proof of root cause.

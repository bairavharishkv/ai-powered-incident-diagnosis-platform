# Local runbook

Start with setup_env.py, Docker Compose, seed.py, and smoke.py as in README.

- **Login:** Use the chosen account's generated local .env password. JWT expires after 15 minutes.
- **Kafka unavailable:** inspect Kafka health and gateway outbox retry logs. Unpublished rows persist and retry when broker recovers.
- **Queued incident:** inspect worker logs, consumer group lag, dead-letter metadata and outbox backlog. Never force approval or directly edit incident state.
- **Worker exits:** docker compose restart worker. Uncommitted messages replay; persisted results are idempotent. A duplicate external ID returns old record.
- **LLM problems:** verify API key, supported model/prices, account permissions, and budget. Local mode is free. Valid UNCERTAIN may block a plan.
- **Reviewer can't decide:** only tenant's reviewer can act on AWAITING_APPROVAL, at current version. Refresh.
- **Port conflict:** change host port mapping and set PULSE_URL for scripts.

Inspect local broker:
```powershell
docker compose logs --tail=100 gateway worker kafka
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list
docker compose exec kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group pulse-worker-v1
docker compose exec kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group pulse-gateway-v1
```

Stop containers with docker compose down while retaining volumes. **Destructive local synthetic reset:** docker compose down -v deletes data, Kafka topics, results and review history. Never do this for real data.

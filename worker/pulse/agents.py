"""Pure, bounded workflow. Evidence and policy, not model output, control the gate."""
import json
from pathlib import Path
from time import perf_counter

ACTIONS = {
    "db_pool_exhaustion": ("REVIEW_DB_POOL", "Review connection pool and DB health",
        "Inspect pool wait, active/idle slots and database saturation. Ask the DB owner to review a bounded configuration change in staging.",
        "Confirm acquisition latency and error rate recover within agreed SLO.", "Restore the previous reviewed configuration if error rate or DB load rises."),
    "consumer_lag": ("REVIEW_CONSUMER_CAPACITY", "Review consumer capacity and dependencies",
        "Check partition distribution, processing latency and downstream health. Propose a controlled capacity change to the service owner.",
        "Check lag trend, throughput and duplicate-processing metrics.", "Return to the prior approved capacity if processing quality deteriorates."),
    "release_regression": ("REVIEW_RELEASE_ROLLBACK", "Review release rollback with release owner",
        "Compare old and new revision metrics. Confirm compatibility and have the release owner review the documented rollback plan.",
        "Check version-specific errors, latency and health during a controlled rollout.", "Use the release owner's documented reversal plan if rollback is incompatible."),
    "downstream_timeout": ("REVIEW_DEPENDENCY", "Review downstream timeout and retry policy",
        "Validate dependency health and retry amplification. Ask the dependency owner to review circuit-breaker settings.",
        "Confirm timeouts, retry rates and downstream errors improve.", "Revert only the reviewed policy change if service reliability worsens."),
    "cache_pressure": ("REVIEW_CACHE", "Review cache memory and cardinality",
        "Inspect eviction rate, memory usage and key cardinality. Propose a bounded cache policy change in staging.",
        "Confirm hit rate, evictions and backing datastore load recover.", "Restore the previous reviewed cache settings if load or error rate increases.")
}
LABELS = {"db_pool_exhaustion":"Database connection pool exhaustion","consumer_lag":"Consumer processing bottleneck",
          "release_regression":"Recent release regression","downstream_timeout":"Downstream dependency timeout",
          "cache_pressure":"Cache memory pressure"}
TRACE = ["TRIAGE", "HISTORY_RETRIEVAL", "HYPOTHESIS_RANKING", "REMEDIATION_PLANNING", "EVIDENCE_CRITIC", "HUMAN_GATE"]


def load_history(path):
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    assert all(c["cause"] in ACTIONS and c["tenant"] in ("alpha","beta") and len(c["signals"]) >= 2 for c in data)
    assert len({c["id"] for c in data}) == len(data)
    return data


def retrieve(tenant, incident, history):
    observed = set(incident["signals"])
    ranked = []
    for item in history:
        if item["tenant"] != tenant:
            continue
        overlap = observed.intersection(item["signals"])
        if not overlap:
            continue
        # Historical analogy is not a confirmed cause. Score is transparent and not a probability.
        coverage = len(overlap) / len(item["signals"])
        score = min(92, round(30 + 50 * coverage + (12 if item["service"] == incident["service"] else 0)))
        if len(overlap) < 2:
            score = min(score, 59)
        ranked.append((score, len(overlap), item["id"], item, sorted(overlap)))
    ranked.sort(key=lambda x: (-x[0], -x[1], x[2]))
    seen = set()
    unique = []
    for score, _, _, case, matched in ranked:
        if case["cause"] in seen:
            continue
        seen.add(case["cause"])
        unique.append((score, case, matched))
    return unique[:3]


def diagnose(event, history, provider=None):
    start = perf_counter()
    incident = event["incident"]
    selected = retrieve(event["tenant"], incident, history)
    hypotheses, evidence = [], []
    for score, case, matched in selected:
        hypotheses.append({"cause":case["cause"],"title":LABELS[case["cause"]],"confidence":score,
                           "matchedSignals":matched,"missingSignals":sorted(set(case["signals"]) - set(matched)),
                           "evidenceIds":[case["id"]]})
        evidence.append({"id":case["id"],"title":case["title"],"excerpt":case["excerpt"]})
    # Evidence critic: require at least two corroborating observed signals plus clear lead.
    leader = hypotheses[0] if hypotheses else None
    margin = (leader["confidence"] - hypotheses[1]["confidence"]) if len(hypotheses)>1 else 100
    eligible = bool(leader and leader["confidence"] >= 65 and len(leader["matchedSignals"]) >= 2 and margin >= 12)
    recommendation = None
    if eligible:
        aid,title,procedure,verification,rollback = ACTIONS[leader["cause"]]
        recommendation = dict(actionId=aid,title=title,procedure=procedure,verification=verification,
                              rollback=rollback,policy="REVIEW_REQUIRED")
        rationale = f"{leader['title']} is the leading hypothesis: {len(leader['matchedSignals'])} matching signals and authorized historical evidence. Verify current telemetry before action."
    elif leader:
        rationale = "Evidence is weak or competing causes are too close. Collect more telemetry and involve the on-call engineer; no remediation is eligible for approval."
    else:
        rationale = "No matching authorized historical evidence. Collect telemetry and investigate manually; no remediation is eligible for approval."
    mode,note = "local",None
    if provider is not None and evidence:
        mode,note,verdict = provider.explain(event["tenant"], hypotheses, evidence)
        if verdict == "UNCERTAIN" and eligible:
            eligible=False
            recommendation=None
            rationale="Historical evidence suggests a leading cause, but the advisory LLM review expressed uncertainty. Collect more telemetry and involve an on-call engineer; no remediation is eligible for approval."
    return dict(outcome="AWAITING_APPROVAL" if eligible else "NEEDS_INVESTIGATION",
                hypotheses=hypotheses,evidence=evidence,recommendation=recommendation,
                rationale=rationale,trace=TRACE,mode=mode,llmNote=note,
                durationMs=round((perf_counter()-start)*1000))


def failure():
    return dict(outcome="FAILED", hypotheses=[], evidence=[], recommendation=None,
                rationale="Diagnosis could not complete. Review the worker dead-letter topic and investigate manually.",
                trace=["TRIAGE"], mode="fallback", llmNote=None, durationMs=0)

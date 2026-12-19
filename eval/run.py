"""Reproducible controlled synthetic development evaluation (not independent benchmark)."""
import json
import statistics
from pathlib import Path
from time import perf_counter
from pulse.agents import diagnose,load_history
ROOT=Path(__file__).resolve().parents[1]
def main():
    history=load_history(ROOT/"samples/history.json")
    cases=json.loads((ROOT/"samples/incidents.json").read_text())
    rows=[]
    for c in cases:
        start=perf_counter()
        d=diagnose(c,history)
        elapsed=(perf_counter()-start)*1000
        top=d["hypotheses"][0]["cause"] if d["hypotheses"] else None
        refs={e["id"] for e in d["evidence"]}
        rows.append({"id":c["incident"]["externalId"],"expectedCause":c["expectedCause"],"actualCause":top,
                     "causeCorrect":top==c["expectedCause"],"outcome":d["outcome"],
                     "gateCorrect":d["outcome"]==c["expectedOutcome"],
                     "tenantSafe":all(x.startswith(c["tenant"].upper()+"-") for x in refs),
                     "citationsValid":all(set(h["evidenceIds"])<=refs for h in d["hypotheses"]),
                     "confidence":d["hypotheses"][0]["confidence"] if d["hypotheses"] else None,
                     "latencyMs":round(elapsed,4)})
    report={"dataset":"synthetic development fixtures","cases":len(rows),
        "metrics":{k:sum(r[k] for r in rows) for k in ("causeCorrect","gateCorrect","tenantSafe","citationsValid")},
        "medianLocalPipelineMs":round(statistics.median(r["latencyMs"] for r in rows),4),
        "rows":rows}
    target=ROOT/"eval/results/local.json";target.parent.mkdir(exist_ok=True)
    target.write_text(json.dumps(report,indent=2)+"\n")
    print(json.dumps(report["metrics"]|{"cases":report["cases"],"medianLocalPipelineMs":report["medianLocalPipelineMs"]},indent=2))
    if any(v!=len(rows) for v in report["metrics"].values()):raise SystemExit(1)
if __name__=="__main__":main()

"""Validate actual Java → Kafka → Python → Kafka → Java and approval APIs."""
from client import ROOT,call,login,wait_for_diagnosis
from time import perf_counter
import json
import uuid

def main():
    start=perf_counter(); checks=[]
    alpha=login("alpha-operator"); reviewer=login("alpha-reviewer"); beta=login("beta-reviewer")
    call("/incidents",expected=401); checks.append("unauthenticated request refused")
    cases=json.loads((ROOT/"samples/incidents.json").read_text())
    suffix=uuid.uuid4().hex[:8]
    def submit(index,token):
        case=cases[index]; body=case["incident"]|{"externalId":f"SMOKE-{index}-{suffix}"}
        r=call("/incidents",token=token,body=body,expected=202)
        assert r["incident"]["status"]=="QUEUED"
        return body,r["incident"]["id"]
    body,key=submit(0,alpha)
    assert call("/incidents",token=alpha,body=body,expected=200)["duplicate"]
    assert call("/incidents",token=alpha,body=body,expected=200)["incident"]["id"]==key
    call("/incidents",token=alpha,body=body|{"summary":"Changed"},expected=409)
    checks.append("idempotent submission and conflicting duplicate refusal")
    item=wait_for_diagnosis(alpha,key)
    assert item["status"]=="AWAITING_APPROVAL"
    assert item["diagnosis"]["hypotheses"][0]["cause"]=="db_pool_exhaustion"
    checks.append("Kafka pipeline produced evidence-grounded leading hypothesis")
    call("/incidents/"+key,token=beta,expected=404); checks.append("tenant record isolation")
    d={"version":item["version"],"decision":"APPROVE","reason":"Synthetic review completed; no actual changes."}
    call(f"/incidents/{key}/decision",token=alpha,body=d,expected=403);checks.append("operator cannot approve")
    call(f"/incidents/{key}/decision",token=beta,body=d,expected=404);checks.append("foreign reviewer cannot approve")
    call(f"/incidents/{key}/decision",token=reviewer,body=d|{"version":1},expected=409);checks.append("stale version refused")
    approved=call(f"/incidents/{key}/decision",token=reviewer,body=d,expected=200)
    assert approved["status"]=="APPROVED" and approved["decision"]["execution"]=="NOT_EXECUTED"
    call(f"/incidents/{key}/decision",token=reviewer,body=d,expected=409)
    checks.append("authorized approval records a decision only; replay refused")
    audit=call(f"/incidents/{key}/audit",token=reviewer)
    assert [a["action"] for a in audit]==["INCIDENT_INGESTED","DIAGNOSIS_AWAITING_APPROVAL","REMEDIATION_APPROVED"]
    checks.append("ordered audit timeline recorded")
    _,key2=submit(1,alpha)
    item2=wait_for_diagnosis(alpha,key2)
    assert item2["diagnosis"]["hypotheses"][0]["cause"]=="consumer_lag"
    rejected=call(f"/incidents/{key2}/decision",token=reviewer,body={"version":item2["version"],"decision":"REJECT","reason":"Manual review requests further verification."})
    assert rejected["status"]=="REJECTED";checks.append("authorized rejection")
    _,key3=submit(6,alpha);ambiguous=wait_for_diagnosis(alpha,key3)
    assert ambiguous["status"]=="NEEDS_INVESTIGATION" and ambiguous["diagnosis"]["recommendation"] is None
    call(f"/incidents/{key3}/decision",token=reviewer,body={"version":ambiguous["version"],"decision":"APPROVE","reason":"Must fail"},expected=409)
    checks.append("competing hypotheses abstain; approval refused")
    _,key4=submit(8,beta);foreign=wait_for_diagnosis(beta,key4)
    assert foreign["status"]=="NEEDS_INVESTIGATION" and not foreign["diagnosis"]["evidence"]
    checks.append("foreign historical evidence not retrieved")
    _,key5=submit(9,beta);own=wait_for_diagnosis(beta,key5)
    assert own["status"]=="AWAITING_APPROVAL" and all(e["id"].startswith("BETA-") for e in own["diagnosis"]["evidence"])
    checks.append("same tenant context retrieved")
    report={"status":"passed","checks":checks,"checkCount":len(checks),"elapsedMs":round((perf_counter()-start)*1000,2),
            "mode":item["diagnosis"]["mode"],"approvalExecution":approved["decision"]["execution"]}
    output=ROOT/"eval/results/full-stack.json";output.parent.mkdir(exist_ok=True);output.write_text(json.dumps(report,indent=2)+"\n")
    print(json.dumps(report,indent=2))
if __name__=="__main__":main()

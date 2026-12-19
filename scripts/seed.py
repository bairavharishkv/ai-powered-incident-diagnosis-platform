"""Seed independent, fictional incident scenarios; identical external IDs are idempotent."""
from client import ROOT, call, login,wait_for_diagnosis
import json

def main():
    tokens={"alpha":login("alpha-operator"),"beta":login("beta-reviewer")}
    items=json.loads((ROOT/"samples/incidents.json").read_text())
    pending=[]
    for item in items:
        token=tokens[item["tenant"]]
        result=call("/incidents",token=token,body=item["incident"])
        pending.append((token,result["incident"]["id"],item["incident"]["externalId"]))
        print(item["incident"]["externalId"],"existing" if result["duplicate"] else "queued")
    for token,key,external in pending:
        record=wait_for_diagnosis(token,key)
        print(external,record["status"])
if __name__=="__main__":main()

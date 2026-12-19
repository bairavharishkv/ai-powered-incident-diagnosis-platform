"""Local demonstration HTTP client, standard library only."""
from pathlib import Path
from urllib import request,error
import json
import os
import time

ROOT=Path(__file__).resolve().parents[1]

def settings():
    target=ROOT/".env"
    if not target.exists():raise SystemExit("Run py scripts/setup_env.py first.")
    return {line.split("=",1)[0]:line.split("=",1)[1] for line in target.read_text().splitlines()
            if "=" in line and not line.startswith("#")}

def call(path, *, token=None, body=None, expected=None):
    data=None if body is None else json.dumps(body).encode()
    headers={"Content-Type":"application/json"}
    if token:headers["Authorization"]="Bearer "+token
    base=os.getenv("PULSE_URL","http://localhost:8091")
    try:
        with request.urlopen(request.Request(base+"/api"+path,data=data,headers=headers),timeout=10) as res:
            status=res.status; value=json.loads(res.read())
    except error.HTTPError as e:
        status=e.code; value=None
    if expected is not None:
        assert status==expected,f"{path}: expected HTTP {expected}, got {status}"
    elif not 200<=status<300:raise RuntimeError(f"{path}: HTTP {status}")
    return value

def login(account):
    key={"alpha-operator":"OPERATOR_PASSWORD","alpha-reviewer":"REVIEWER_PASSWORD","beta-reviewer":"BETA_PASSWORD"}[account]
    return call("/auth/login",body={"username":account,"password":settings()[key]})["token"]

def wait_for_diagnosis(token,incident_id,timeout=60):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        item=call("/incidents/"+incident_id,token=token)
        if item["status"]!="QUEUED":return item
        time.sleep(.4)
    raise TimeoutError("Incident remains queued; inspect gateway, Kafka and worker logs")

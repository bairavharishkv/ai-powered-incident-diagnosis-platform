import json
import re
import uuid

def identifier(value):
    return isinstance(value, str) and re.fullmatch(r"[0-9a-f-]{36}", value) and str(uuid.UUID(value)) == value

def valid(pattern, value):
    return isinstance(value,str) and re.fullmatch(pattern,value) is not None

def parse(raw, key):
    if len(raw) > 16000:
        raise ValueError("message_too_large")
    e = json.loads(raw)
    if not isinstance(e,dict) or set(e) != {"schemaVersion","type","eventId","incidentId","tenant","incident"}:
        raise ValueError("invalid_envelope")
    if (type(e["schemaVersion"]) is not int or e["schemaVersion"] != 1 or e["type"] != "incident.ingested"
        or not identifier(e["eventId"]) or not identifier(e["incidentId"]) or e["incidentId"] != key
        or e["tenant"] not in ("alpha","beta")):
        raise ValueError("invalid_identity")
    i=e["incident"]
    if not isinstance(i,dict) or set(i)!={"externalId","service","severity","summary","signals"}:
        raise ValueError("invalid_incident")
    if (not valid(r"[a-zA-Z0-9._-]{1,80}",i["externalId"]) or not valid(r"[a-z0-9-]{1,64}",i["service"])
        or not valid(r"P[1-4]",i["severity"]) or not isinstance(i["summary"],str) or not 1<=len(i["summary"])<=300
        or not isinstance(i["signals"],list) or not 1<=len(i["signals"])<=12
        or not all(valid(r"[a-z0-9_]{1,64}",s) for s in i["signals"]) or len(set(i["signals"]))!=len(i["signals"])):
        raise ValueError("invalid_fields")
    return e

def response(event, diagnosis):
    return {"schemaVersion":1,"type":"incident.diagnosed","eventId":event["incidentId"],
            "incidentId":event["incidentId"],"tenant":event["tenant"],"diagnosis":diagnosis}

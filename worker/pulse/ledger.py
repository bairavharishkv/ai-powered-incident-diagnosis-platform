"""Single-worker durable result cache and bounded daily LLM accounting."""
import sqlite3
import json
import hashlib
from datetime import datetime, timezone
from decimal import Decimal, ROUND_UP

class Ledger:
    def __init__(self,path):
        self.db=sqlite3.connect(path, timeout=15, isolation_level=None)
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA synchronous=FULL")
        self.db.executescript("""
        CREATE TABLE IF NOT EXISTS results(tenant TEXT, incident_id TEXT, digest TEXT NOT NULL, payload TEXT NOT NULL,
             PRIMARY KEY(tenant,incident_id));
        CREATE TABLE IF NOT EXISTS budget(day TEXT PRIMARY KEY, calls INTEGER NOT NULL, micros INTEGER NOT NULL);
        """)
    @staticmethod
    def digest(event):
        return hashlib.sha256(json.dumps(event,sort_keys=True,separators=(",",":")).encode()).hexdigest()
    def cached(self,event):
        row=self.db.execute("SELECT digest,payload FROM results WHERE tenant=? AND incident_id=?",
                            (event["tenant"],event["incidentId"])).fetchone()
        if row is None:return None
        if row[0]!=self.digest(event):raise ValueError("conflicting_replay")
        return json.loads(row[1])
    def remember(self,event,result):
        self.db.execute("INSERT INTO results VALUES (?,?,?,?)",(event["tenant"],event["incidentId"],self.digest(event),
            json.dumps(result,separators=(",",":"))))
    @staticmethod
    def micros(value):
        return int((Decimal(str(value))*1_000_000).to_integral_value(rounding=ROUND_UP))
    def reserve(self, estimated_micros, max_micros, max_calls):
        day=datetime.now(timezone.utc).date().isoformat()
        self.db.execute("BEGIN IMMEDIATE")
        try:
            self.db.execute("INSERT OR IGNORE INTO budget VALUES (?,0,0)",(day,))
            calls,spent=self.db.execute("SELECT calls,micros FROM budget WHERE day=?",(day,)).fetchone()
            if calls>=max_calls or spent+estimated_micros>max_micros:
                self.db.execute("ROLLBACK")
                return None
            self.db.execute("UPDATE budget SET calls=calls+1,micros=micros+? WHERE day=?",(estimated_micros,day))
            self.db.execute("COMMIT")
            return day
        except Exception:
            self.db.execute("ROLLBACK")
            raise
    def reconcile(self,day,reserved,actual):
        self.db.execute("UPDATE budget SET micros=micros+? WHERE day=?",(actual-reserved,day))

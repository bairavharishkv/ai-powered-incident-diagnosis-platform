package com.portfolio.pulse;

import static com.portfolio.pulse.Contracts.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class Store {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    public Store(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}
    record Incident(String id,String tenant,String externalId,JsonNode request,String status,long version,
                    JsonNode diagnosis,JsonNode decision,OffsetDateTime createdAt,OffsetDateTime updatedAt){}
    record Pending(String eventId,String incidentId,String payload,int attempts){}
    record Created(Incident incident,boolean duplicate){}
    private static OffsetDateTime now(){return OffsetDateTime.now(java.time.ZoneOffset.UTC);}
    private String encode(Object obj){try{return json.writeValueAsString(obj);}catch(Exception e){throw new IllegalArgumentException("Invalid JSON",e);}}
    private JsonNode decode(String s){try{return s==null?null:json.readTree(s);}catch(Exception e){throw new IllegalStateException(e);}}
    private Incident row(java.sql.ResultSet r,int n)throws java.sql.SQLException{
        return new Incident(r.getString("id"),r.getString("tenant"),r.getString("external_id"),decode(r.getString("request_json")),
                r.getString("status"),r.getLong("version"),decode(r.getString("diagnosis_json")),decode(r.getString("decision_json")),
                r.getObject("created_at",OffsetDateTime.class),r.getObject("updated_at",OffsetDateTime.class));
    }
    private void audit(String id,String tenant,String actor,String action){
        db.update("INSERT INTO audit_events(incident_id,tenant,actor,action,event_time) VALUES(?,?,?,?,?)",id,tenant,actor,action,now());
    }
    Incident get(String tenant,String id){
        return db.query("SELECT * FROM incidents WHERE tenant=? AND id=?",this::row,tenant,id).stream().findFirst()
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
    List<Incident> list(String tenant){
        return db.query("SELECT * FROM incidents WHERE tenant=? ORDER BY created_at DESC LIMIT 100",this::row,tenant);
    }
    List<Map<String,Object>> audit(String tenant,String id){
        get(tenant,id);
        return db.query("SELECT actor,action,event_time FROM audit_events WHERE tenant=? AND incident_id=? ORDER BY id",
            (r,n)->Map.of("actor",r.getString(1),"action",r.getString(2),"time",r.getObject(3,OffsetDateTime.class)),tenant,id);
    }
    @Transactional
    public Created create(Actor actor,IncidentRequest request){
        if (new HashSet<>(request.signals()).size()!=request.signals().size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Duplicate signals");
        var clean=new IncidentRequest(request.externalId(),request.service(),request.severity(),request.summary().strip(),
            request.signals().stream().sorted().toList());
        String body=encode(clean), id=UUID.randomUUID().toString();
        try{
            db.update("INSERT INTO incidents(id,tenant,external_id,request_json,status,version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
                    id,actor.tenant(),clean.externalId(),body,"QUEUED",1,now(),now());
        }catch(DuplicateKeyException ex){
            Incident old=db.query("SELECT * FROM incidents WHERE tenant=? AND external_id=?",this::row,actor.tenant(),clean.externalId()).stream().findFirst().orElseThrow();
            if(!old.request().equals(decode(body))) throw new ResponseStatusException(HttpStatus.CONFLICT,"External ID already used with different payload");
            return new Created(old,true);
        }
        String event=UUID.randomUUID().toString();
        String eventBody=encode(Map.of("schemaVersion",1,"type","incident.ingested","eventId",event,
            "incidentId",id,"tenant",actor.tenant(),"incident",clean));
        db.update("INSERT INTO outbox(event_id,incident_id,payload,next_attempt) VALUES(?,?,?,?)",event,id,eventBody,now());
        audit(id,actor.tenant(),actor.user(),"INCIDENT_INGESTED");
        return new Created(get(actor.tenant(),id),false);
    }
    List<Pending> pending(){
        return db.query("SELECT event_id,incident_id,payload,attempts FROM outbox WHERE published_at IS NULL AND next_attempt<=? ORDER BY next_attempt LIMIT 10",
            (r,n)->new Pending(r.getString(1),r.getString(2),r.getString(3),r.getInt(4)),now());
    }
    @Transactional
    public void published(Pending p){
        db.update("UPDATE outbox SET published_at=? WHERE event_id=? AND published_at IS NULL",now(),p.eventId());
    }
    @Transactional
    public void retry(Pending p){
        db.update("UPDATE outbox SET attempts=attempts+1,next_attempt=? WHERE event_id=? AND published_at IS NULL",
            now().plusSeconds(Math.min(60,1L<<Math.min(p.attempts(),6))),p.eventId());
    }
    @Transactional
    public boolean result(DiagnosisEvent event){
        var d=event.diagnosis();
        if (!event.eventId().equals(event.incidentId())) throw new IllegalArgumentException("Unexpected result id");
        Incident i=get(event.tenant(),event.incidentId());
        if(!i.status().equals("QUEUED")) return false;
        if ((d.outcome().equals("AWAITING_APPROVAL")) != (d.recommendation()!=null)) throw new IllegalArgumentException("Invalid approval state");
        Set<String> evidence=new HashSet<>();
        for(var e:d.evidence()) if(!e.id().startsWith(event.tenant().toUpperCase(Locale.ROOT)+"-") || !evidence.add(e.id())) throw new IllegalArgumentException("Duplicate evidence");
        Set<String> observed=new HashSet<>();
        i.request().get("signals").forEach(signal->observed.add(signal.asText()));
        int previous=101;
        for(var h:d.hypotheses()){
            if(h.confidence()>previous || !evidence.containsAll(h.evidenceIds()) || h.evidenceIds().isEmpty() || !observed.containsAll(h.matchedSignals()) || h.matchedSignals().stream().distinct().count()!=h.matchedSignals().size())
                throw new IllegalArgumentException("Invalid hypothesis");
            previous=h.confidence();
        }
        if(d.recommendation()!=null){
            Map<String,String> allowed=Map.of("db_pool_exhaustion","REVIEW_DB_POOL","consumer_lag","REVIEW_CONSUMER_CAPACITY",
                "release_regression","REVIEW_RELEASE_ROLLBACK","downstream_timeout","REVIEW_DEPENDENCY","cache_pressure","REVIEW_CACHE");
            if(d.hypotheses().isEmpty()) throw new IllegalArgumentException("Missing hypothesis");
            var top=d.hypotheses().getFirst();
            if(top.confidence()<65 || top.matchedSignals().size()<2 ||
               (d.hypotheses().size()>1 && top.confidence()-d.hypotheses().get(1).confidence()<12) ||
               !d.recommendation().actionId().equals(allowed.get(top.cause())))
                throw new IllegalArgumentException("Recommendation not sufficiently supported");
        }
        int updated=db.update("UPDATE incidents SET diagnosis_json=?,status=?,version=version+1,updated_at=? WHERE id=? AND tenant=? AND status='QUEUED'",
                encode(d),d.outcome(),now(),event.incidentId(),event.tenant());
        if(updated==1) audit(event.incidentId(),event.tenant(),"diagnosis-worker","DIAGNOSIS_"+d.outcome());
        return updated==1;
    }
    @Transactional
    public Incident decision(Actor actor,String id,DecisionRequest request){
        if(request.reason().isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if(!actor.role().equals("REVIEWER")) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        get(actor.tenant(),id);
        String state=request.decision().equals("APPROVE")?"APPROVED":"REJECTED";
        Map<String,Object> detail=Map.of("reviewer",actor.user(),"decision",request.decision(),"reason",request.reason().strip(),
            "time",now(),"execution","NOT_EXECUTED");
        int updated=db.update("UPDATE incidents SET decision_json=?,status=?,version=version+1,updated_at=? WHERE tenant=? AND id=? AND status='AWAITING_APPROVAL' AND version=?",
            encode(detail),state,now(),actor.tenant(),id,request.version());
        if(updated!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"Incident changed or not awaiting review");
        audit(id,actor.tenant(),actor.user(),"REMEDIATION_"+state);
        return get(actor.tenant(),id);
    }
    Map<String,Object> stats(String tenant){
        var counts=db.query("SELECT status,COUNT(*) FROM incidents WHERE tenant=? GROUP BY status",(r,n)->Map.entry(r.getString(1),r.getLong(2)),tenant);
        Map<String,Long> result=new TreeMap<>();
        counts.forEach(e->result.put(e.getKey(),e.getValue()));
        Long pending=db.queryForObject("SELECT COUNT(*) FROM outbox o JOIN incidents i ON o.incident_id=i.id WHERE i.tenant=? AND o.published_at IS NULL",Long.class,tenant);
        return Map.of("states",result,"outboxPending",pending);
    }
}

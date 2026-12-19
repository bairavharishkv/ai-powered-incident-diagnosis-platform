package com.portfolio.pulse;

import com.fasterxml.jackson.databind.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.web.servlet.*;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:pulse-test;DB_CLOSE_DELAY=-1",
    "pulse.jwt-secret=synthetic-test-not-deployment-secret-123456789",
    "pulse.operator-password=operator-test-only-123",
    "pulse.reviewer-password=reviewer-test-only-123",
    "pulse.beta-password=beta-reviewer-test-123",
    "pulse.outbox-delay=50"
})
@AutoConfigureMockMvc
@EmbeddedKafka(kraft=true,partitions=3,topics={KafkaConfig.IN,KafkaConfig.OUT,KafkaConfig.DEAD,KafkaConfig.WORKER_DEAD},bootstrapServersProperty="spring.kafka.bootstrap-servers")
class PlatformTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired KafkaTemplate<String,String> kafka;
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired Store store;

    String token(String user,String pass)throws Exception{
        return json.readTree(mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("username",user,"password",pass))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }
    String operator()throws Exception{return token("alpha-operator","operator-test-only-123");}
    String reviewer()throws Exception{return token("alpha-reviewer","reviewer-test-only-123");}
    String beta()throws Exception{return token("beta-reviewer","beta-reviewer-test-123");}

    String request(String external){
        return "{\"externalId\":\""+external+"\",\"service\":\"payments-api\",\"severity\":\"P1\",\"summary\":\"Payment latency\",\"signals\":[\"db_pool_wait\",\"db_pool_exhausted\",\"db_latency\"]}";
    }
    JsonNode newIncident(String auth,String req,int expected)throws Exception{
        return json.readTree(mvc.perform(post("/api/incidents").header("Authorization","Bearer "+auth)
            .contentType("application/json").content(req)).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
    JsonNode getIncident(String id,String auth)throws Exception{
        return json.readTree(mvc.perform(get("/api/incidents/"+id).header("Authorization","Bearer "+auth))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    JsonNode until(String id,String auth,String expected)throws Exception{
        for(int n=0;n<100;n++){
            JsonNode current=getIncident(id,auth);
            if(current.get("status").asText().equals(expected)) return current;
            Thread.sleep(100);
        }
        fail("Timed out waiting for "+expected);
        return null;
    }
    Map<String,Object> result(String id,String tenant){
        Map<String,Object> d=new LinkedHashMap<>();
        d.put("outcome","AWAITING_APPROVAL");
        d.put("hypotheses",List.of(Map.of("cause","db_pool_exhaustion","title","Pool exhaustion","confidence",92,"matchedSignals",List.of("db_pool_wait","db_pool_exhausted"),"missingSignals",List.of("db_latency"),"evidenceIds",List.of("ALPHA-001"))));
        d.put("evidence",List.of(Map.of("id","ALPHA-001","title","Prior incident","excerpt","Connection pool exhausted.")));
        d.put("recommendation",Map.of("actionId","REVIEW_DB_POOL","title","Review pool","procedure","Review data","verification","Check metrics","rollback","Review revert","policy","REVIEW_REQUIRED"));
        d.put("rationale","Synthetic result");d.put("trace",List.of("TRIAGE","HUMAN_GATE"));d.put("mode","local");d.put("durationMs",1);
        return Map.of("schemaVersion",1,"type","incident.diagnosed","eventId",id,"incidentId",id,"tenant",tenant,"diagnosis",d);
    }
    @Test void authenticationAndStrictDto()throws Exception{
        mvc.perform(get("/api/incidents")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/incidents").header("Authorization","Bearer forged")).andExpect(status().isUnauthorized());
        String auth=operator();
        mvc.perform(post("/api/incidents").header("Authorization","Bearer "+auth).contentType("application/json")
            .content(request("BAD-1").replace("\"severity\"","\"tenant\":\"beta\",\"severity\""))).andExpect(status().isBadRequest());
        mvc.perform(get("/").header("Authorization","Bearer "+auth)).andExpect(status().isOk())
            .andExpect(header().exists("Content-Security-Policy"));
    }
    @Test void idempotentIntakeAndTenantIsolation()throws Exception{
        String a=operator(), b=beta();
        var one=newIncident(a,request("IDEMPOTENT"),202);
        var two=newIncident(a,request("IDEMPOTENT"),200);
        assertTrue(two.get("duplicate").asBoolean());
        String id=one.get("incident").get("id").asText();
        assertEquals(id,two.get("incident").get("id").asText());
        newIncident(a,request("IDEMPOTENT").replace("Payment latency","Changed"),409);
        mvc.perform(get("/api/incidents/"+id).header("Authorization","Bearer "+b)).andExpect(status().isNotFound());
        newIncident(b,request("IDEMPOTENT"),202);
    }
    @Test void realKafkaWorkflowAndApproval()throws Exception{
        String a=operator(),r=reviewer(),b=beta();
        String id=newIncident(a,request("KAFKA-FLOW"),202).get("incident").get("id").asText();
        Map<String,Object> props=KafkaTestUtils.consumerProps("intake-proof-"+UUID.randomUUID(),"false",broker);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");
        try(var consumer=new KafkaConsumer<String,String>(props,new StringDeserializer(),new StringDeserializer())){
            consumer.subscribe(List.of(KafkaConfig.IN));
            boolean found=false;
            long deadline=System.currentTimeMillis()+15000;
            while(!found && System.currentTimeMillis()<deadline) for(var message:consumer.poll(Duration.ofMillis(300))){
                if(id.equals(message.key())){
                    var event=json.readTree(message.value());
                    assertEquals(id,event.get("incidentId").asText());
                    assertEquals("alpha",event.get("tenant").asText());
                    found=true;
                }
            }
            assertTrue(found,"outbox did not reach actual Kafka broker");
        }
        kafka.send(KafkaConfig.OUT,id,json.writeValueAsString(result(id,"alpha"))).get();
        var diagnosed=until(id,a,"AWAITING_APPROVAL");
        assertEquals(2,diagnosed.get("version").asInt());
        String decision="{\"version\":2,\"decision\":\"APPROVE\",\"reason\":\"Reviewed in change meeting\"}";
        mvc.perform(post("/api/incidents/"+id+"/decision").header("Authorization","Bearer "+a).contentType("application/json").content(decision)).andExpect(status().isForbidden());
        mvc.perform(post("/api/incidents/"+id+"/decision").header("Authorization","Bearer "+b).contentType("application/json").content(decision)).andExpect(status().isNotFound());
        mvc.perform(post("/api/incidents/"+id+"/decision").header("Authorization","Bearer "+r).contentType("application/json").content(decision.replace("2","1"))).andExpect(status().isConflict());
        mvc.perform(post("/api/incidents/"+id+"/decision").header("Authorization","Bearer "+r).contentType("application/json").content(decision))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.decision.execution").value("NOT_EXECUTED"));
        kafka.send(KafkaConfig.OUT,id,json.writeValueAsString(result(id,"alpha"))).get();
        Thread.sleep(500);
        assertEquals(3,getIncident(id,r).get("version").asInt());
        mvc.perform(post("/api/incidents/"+id+"/decision").header("Authorization","Bearer "+r).contentType("application/json").content(decision)).andExpect(status().isConflict());
        mvc.perform(get("/api/incidents/"+id+"/audit").header("Authorization","Bearer "+r)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
    }
    @Test void invalidResultDeadLettered()throws Exception{
        String key=UUID.randomUUID().toString();
        kafka.send(KafkaConfig.OUT,key,"malformed-json").get();
        var props=KafkaTestUtils.consumerProps("dlt-proof-"+UUID.randomUUID(),"false",broker);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");
        try(var consumer=new KafkaConsumer<String,String>(props,new StringDeserializer(),new StringDeserializer())){
            consumer.subscribe(List.of(KafkaConfig.DEAD));
            boolean found=false;
            long end=System.currentTimeMillis()+15000;
            while(!found && System.currentTimeMillis()<end)
                for(var record:consumer.poll(Duration.ofMillis(300))) if(key.equals(record.key()))found=true;
            assertTrue(found,"Invalid result not routed to dead-letter topic");
        }
    }
    @Test void gateRejectsForgedConfidence()throws Exception{
        var id=newIncident(operator(),request("FORGED-GATE"),202).get("incident").get("id").asText();
        var node=(com.fasterxml.jackson.databind.node.ObjectNode)json.valueToTree(result(id,"alpha"));
        ((com.fasterxml.jackson.databind.node.ObjectNode)node.path("diagnosis").path("hypotheses").get(0)).put("confidence",40);
        var forged=json.treeToValue(node,Contracts.DiagnosisEvent.class);
        assertThrows(IllegalArgumentException.class,()->store.result(forged));
        assertEquals("QUEUED",getIncident(id,operator()).get("status").asText());
    }
}

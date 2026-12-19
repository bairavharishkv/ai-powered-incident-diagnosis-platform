package com.portfolio.pulse;
import static com.portfolio.pulse.Contracts.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.*;
import org.springframework.context.annotation.*;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import org.springframework.web.server.ResponseStatusException;
import java.util.concurrent.TimeUnit;

@Configuration
class KafkaConfig {
    static final String IN="pulse.incidents.v1", OUT="pulse.diagnoses.v1", DEAD="pulse.diagnoses.v1.DLT", WORKER_DEAD="pulse.incidents.v1.DLT";
    private NewTopic topic(String name){return TopicBuilder.name(name).partitions(3).replicas(1).build();}
    @Bean NewTopic intake(){return topic(IN);}
    @Bean NewTopic diagnoses(){return topic(OUT);}
    @Bean NewTopic resultDead(){return topic(DEAD);}
    @Bean NewTopic intakeDead(){return topic(WORKER_DEAD);}
    @Bean DefaultErrorHandler resultErrorHandler(KafkaTemplate<String,String> kafka){
        var recoverer=new DeadLetterPublishingRecoverer(kafka,(record,error)->new org.apache.kafka.common.TopicPartition(DEAD,record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        return new DefaultErrorHandler(recoverer,new FixedBackOff(1000,2));
    }
}
@Component
public class KafkaFlow {
    private static final Logger log=LoggerFactory.getLogger(KafkaFlow.class);
    private final KafkaTemplate<String,String> kafka;
    private final Store store;
    private final ObjectMapper json;
    private final Validator validator;
    public KafkaFlow(KafkaTemplate<String,String> kafka,Store store,ObjectMapper json,Validator validator){
        this.kafka=kafka;this.store=store;this.json=json;this.validator=validator;
    }
    @Scheduled(fixedDelayString="${pulse.outbox-delay}")
    public void publish(){
        for(var p:store.pending()){
            try{
                kafka.send(KafkaConfig.IN,p.incidentId(),p.payload()).get(12,TimeUnit.SECONDS);
                store.published(p);
            }catch(Exception ex){
                store.retry(p);
                log.warn("outbox_retry eventId={} attempts={} error={}",p.eventId(),p.attempts()+1,ex.getClass().getSimpleName());
                if(ex instanceof InterruptedException){Thread.currentThread().interrupt();break;}
            }
        }
    }
    @KafkaListener(topics=KafkaConfig.OUT)
    public void onResult(ConsumerRecord<String,String> record)throws Exception{
        DiagnosisEvent event=json.readValue(record.value(),DiagnosisEvent.class);
        if(!validator.validate(event).isEmpty() || !event.incidentId().equals(record.key()))
            throw new IllegalArgumentException("Invalid diagnosis event");
        store.result(event);
        log.info("diagnosis_received incidentId={}",event.incidentId());
    }
}

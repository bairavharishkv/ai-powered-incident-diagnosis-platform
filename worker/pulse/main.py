"""Kafka consumer: durable replay cache, broker-confirmed result, then offset commit."""
import json
import logging
import os
from pathlib import Path
from confluent_kafka import Consumer, Producer
from .agents import diagnose, load_history
from .contracts import parse, response
from .ledger import Ledger
from .provider import OpenAI

IN="pulse.incidents.v1"
OUT="pulse.diagnoses.v1"
DEAD="pulse.incidents.v1.DLT"
log=logging.getLogger("pulse")

def publish(producer,topic,key,payload):
    errors=[]
    producer.produce(topic,key=key,value=json.dumps(payload,ensure_ascii=True,separators=(",",":")).encode(),
        on_delivery=lambda err,msg: errors.append(err) if err else None)
    pending=producer.flush(15)
    if pending or errors:
        raise RuntimeError("Broker did not confirm result")

def process(event,ledger,history,provider):
    cached=ledger.cached(event)
    if cached is not None:return cached
    value=response(event,diagnose(event,history,provider))
    ledger.remember(event,value)
    return value

def run():
    logging.basicConfig(level=logging.INFO,format="%(asctime)s %(levelname)s %(message)s")
    bootstrap=os.getenv("KAFKA_BOOTSTRAP","localhost:9092")
    path=Path(os.getenv("WORKER_DB","data/worker.sqlite"))
    path.parent.mkdir(parents=True,exist_ok=True)
    ledger=Ledger(path)
    history=load_history(os.getenv("HISTORY_PATH","samples/history.json"))
    mode=os.getenv("DIAGNOSIS_MODE","local")
    if mode not in ("local","openai"):raise ValueError("DIAGNOSIS_MODE must be local or openai")
    provider=OpenAI(ledger) if mode=="openai" else None
    consumer=Consumer({"bootstrap.servers":bootstrap,"group.id":"pulse-worker-v1","auto.offset.reset":"earliest",
        "enable.auto.commit":False,"enable.auto.offset.store":False,"max.poll.interval.ms":180000})
    producer=Producer({"bootstrap.servers":bootstrap,"enable.idempotence":True,"acks":"all","delivery.timeout.ms":12000})
    consumer.subscribe([IN])
    log.info("worker_started mode=%s",mode)
    try:
        while True:
            message=consumer.poll(1.0)
            if message is None:continue
            if message.error():
                log.warning("consumer_error code=%s",message.error().code())
                continue
            try:
                event=parse(message.value() or b"", (message.key() or b"").decode())
            except (ValueError,TypeError,UnicodeError):
                publish(producer,DEAD,message.key(),{"reason":"invalid_envelope","topic":message.topic(),"partition":message.partition(),"offset":message.offset()})
                consumer.commit(message=message,asynchronous=False)
                continue
            try:
                value=process(event,ledger,history,provider)
            except ValueError:
                publish(producer,DEAD,message.key(),{"reason":"conflicting_replay","incidentId":event["incidentId"],"offset":message.offset()})
                consumer.commit(message=message,asynchronous=False)
                continue
            # Unexpected storage/system failures deliberately stop the process without committing.
            # A restart replays from Kafka; cached result prevents repeated LLM calls after persistence.
            publish(producer,OUT,message.key(),value)
            consumer.commit(message=message,asynchronous=False)
            log.info("diagnosis_published incidentId=%s outcome=%s durationMs=%s",event["incidentId"],value["diagnosis"]["outcome"],value["diagnosis"]["durationMs"])
    finally:
        consumer.close()
        ledger.db.close()

if __name__=="__main__":
    run()

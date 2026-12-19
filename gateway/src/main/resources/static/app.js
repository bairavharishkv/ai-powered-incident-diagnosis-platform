"use strict";
const $=id=>document.getElementById(id);
const create=(tag,cls,txt)=>{const el=document.createElement(tag);if(cls)el.className=cls;if(txt!==undefined)el.textContent=txt;return el;};
const set=(id,txt)=>{$(id).textContent=txt??"";};
const statusText=s=>s.toLowerCase().replaceAll("_"," ").replace(/^./,c=>c.toUpperCase());
const stateBadge=(node,s)=>{node.className="badge "+s.toLowerCase();node.textContent=statusText(s);};
const date=s=>new Date(s).toLocaleString(undefined,{month:"short",day:"numeric",hour:"2-digit",minute:"2-digit"});
let token=null,actor=null,incidents=[],selected=null,current=null,filter="ALL",generation=0,refreshing=false;
async function api(path,options={}){
  const headers={"Content-Type":"application/json",...(token?{Authorization:"Bearer "+token}:{}),...options.headers};
  const res=await fetch("/api"+path,{...options,headers,cache:"no-store"});
  if(!res.ok){if(res.status===401&&token)signOut();throw new Error(({400:"Invalid request. Check the input.",401:"Invalid credentials or expired session.",403:"You do not have permission.",404:"Incident not found.",409:"The record changed or the ID is already used.",429:"Too many attempts. Try again shortly."})[res.status]||"Service unavailable. Try again.");}
  return res.json();
}
function signOut(){generation++;token=null;actor=null;incidents=[];selected=null;current=null;filter="ALL";$("workspace").hidden=true;$("login").hidden=false;$("password").value="";set("login-error","");set("review-error","");set("global-error","");}
$("logout").addEventListener("click",signOut);
$("login-form").addEventListener("submit",async e=>{
  e.preventDefault();set("login-error","");try{
    const result=await api("/auth/login",{method:"POST",body:JSON.stringify({username:$("username").value,password:$("password").value})});
    token=result.token;actor=result.actor;generation++;
    $("password").value="";$("login").hidden=true;$("workspace").hidden=false;
    set("tenant",actor.tenant.charAt(0).toUpperCase()+actor.tenant.slice(1)+" workspace");set("role",statusText(actor.role));set("user",actor.user);set("initials",actor.user.charAt(0).toUpperCase());
    showQueue();await refresh();
  }catch(err){set("login-error",err.message);}
});
function showQueue(){$("queue-view").hidden=false;$("new-view").hidden=true;set("page-title","Incident queue");$("nav-queue").classList.add("active");$("nav-new").classList.remove("active");}
function showNew(){$("queue-view").hidden=true;$("new-view").hidden=false;set("page-title","Ingest incident");$("nav-new").classList.add("active");$("nav-queue").classList.remove("active");set("create-error","");}
$("nav-queue").onclick=showQueue;$("nav-new").onclick=showNew;$("new-button").onclick=showNew;$("cancel-new").onclick=showQueue;
document.querySelectorAll(".stat").forEach(b=>b.addEventListener("click",()=>{filter=b.dataset.filter;document.querySelectorAll(".stat").forEach(x=>x.classList.toggle("active",x===b));renderQueue();}));
$("refresh").addEventListener("click",refresh);
async function refresh(){
  if(!token||refreshing)return;refreshing=true;const epoch=generation;
  try{
    const [list,stats]=await Promise.all([api("/incidents"),api("/stats")]);
    if(epoch!==generation)return;
    incidents=list;const counts=stats.states;set("stat-total",Object.values(counts).reduce((a,b)=>a+b,0));set("stat-review",counts.AWAITING_APPROVAL||0);set("stat-investigate",counts.NEEDS_INVESTIGATION||0);set("stat-approved",counts.APPROVED||0);
    if(!selected&&incidents.length)selected=incidents[0].id;
    renderQueue();if(selected)await loadDetail(selected,epoch);else{$("empty").hidden=false;$("detail-body").hidden=true;}
    set("global-error","");
  }catch(err){if(epoch===generation)set("global-error",err.message);}finally{refreshing=false;}
}
function renderQueue(){
  const shown=filter==="ALL"?incidents:incidents.filter(i=>i.status===filter);
  set("queue-count",shown.length+" in view");const list=$("queue-list");list.replaceChildren();
  if(!shown.length){list.append(create("div","empty","No incidents in this view."));return;}
  for(const i of shown){
    const b=create("button","incident-row"+(i.id===selected?" selected":""));b.type="button";b.setAttribute("aria-pressed",String(i.id===selected));
    const top=create("div","row-top");top.append(create("span","mono muted",i.externalId),create("span","muted",date(i.createdAt)));
    const bottom=create("div","row-bottom"), sev=create("span","badge "+i.request.severity.toLowerCase(),i.request.severity),state=create("span");stateBadge(state,i.status);
    bottom.append(sev,state,create("span","muted",i.request.service));b.append(top,create("div","row-title",i.request.summary),bottom);
    b.addEventListener("click",()=>{selected=i.id;current=null;$("review-reason").value="";set("review-error","");renderQueue();loadDetail(i.id,generation).catch(e=>set("global-error",e.message));});list.append(b);
  }
}
async function loadDetail(id,epoch){
  const [incident,audit]=await Promise.all([api("/incidents/"+encodeURIComponent(id)),api("/incidents/"+encodeURIComponent(id)+"/audit")]);
  if(epoch!==generation||selected!==id)return;current=incident;renderDetail(incident,audit);
}
function renderDetail(i,audit){
  $("empty").hidden=true;$("detail-body").hidden=false;set("incident-external",i.externalId);set("incident-summary",i.request.summary);
  $("incident-severity").className="badge "+i.request.severity.toLowerCase();set("incident-severity",i.request.severity);
  stateBadge($("incident-state"),i.status);set("incident-meta",i.request.service+" · "+date(i.createdAt)+" · v"+i.version);
  $("signals").replaceChildren(...i.request.signals.map(s=>create("span","chip",s)));
  const d=i.diagnosis;$("pending-section").hidden=!!d;$("diagnosis").hidden=!d;
  if(d){
    stateBadge($("mode"),d.mode);$("trace").replaceChildren(...d.trace.map(s=>create("span","trace-step","✓ "+statusText(s))));
    set("rationale",d.rationale+" ("+d.durationMs+" ms worker pipeline)");
    const hypotheses=$("hypotheses");hypotheses.replaceChildren();
    if(!d.hypotheses.length)hypotheses.append(create("p","muted","No supported hypotheses."));
    for(const h of d.hypotheses){
      const card=create("div","hypothesis"),head=create("div","hypothesis-top"),meter=create("div","meter"),progress=create("progress");
      progress.max=100;progress.value=h.confidence;progress.setAttribute("aria-label",h.title+" heuristic confidence");
      meter.append(progress);head.append(create("strong","",h.title),create("span","confidence",h.confidence+"%"));
      card.append(head,meter,create("p","hypothesis-meta","Matched: "+h.matchedSignals.join(", ")),create("p","hypothesis-meta","Missing: "+(h.missingSignals.join(", ")||"None in historical pattern")),create("p","hypothesis-meta","Evidence: "+h.evidenceIds.join(", ")));hypotheses.append(card);
    }
    set("evidence-count",d.evidence.length+" sources");$("evidence").replaceChildren();
    if(!d.evidence.length)$("evidence").append(create("p","muted","No matching tenant-authorized historical records."));
    for(const e of d.evidence){const card=create("div","evidence-card");card.append(create("strong","",e.id+" · "+e.title),create("p","",e.excerpt));$("evidence").append(card);}
    $("llm-note").hidden=!d.llmNote;set("llm-note",d.llmNote||"");
    $("remediation-section").hidden=!d.recommendation;const plan=$("remediation");plan.replaceChildren();
    if(d.recommendation){const r=d.recommendation;plan.append(create("div","plan-title",r.title));for(const [label,txt] of [["Procedure",r.procedure],["Verification",r.verification],["Rollback",r.rollback]]){const row=create("div","plan-item");row.append(create("strong","",label),create("span","",txt));plan.append(row);}}
    $("review").hidden=i.status!=="AWAITING_APPROVAL";
    const allowed=actor.role==="REVIEWER";$("review-form").hidden=!allowed;set("review-note",allowed?"":"A reviewer must sign in to record an approval or rejection.");
    $("decision-section").hidden=!i.decision;
    if(i.decision){$("decision").replaceChildren(create("strong","",statusText(i.decision.decision)+" by "+i.decision.reviewer),create("p","",i.decision.reason),create("p","muted",date(i.decision.time)+" · NOT EXECUTED"));}
  }
  $("timeline").replaceChildren(...audit.map(a=>{const row=create("div","timeline-entry");const text=create("div");text.append(create("strong","",statusText(a.action)),create("small","",a.actor));row.append(create("span","dot"),text,create("small","",date(a.time)));return row;}));
}
async function decide(decision){
  if(!current||!$("review-reason").reportValidity())return;
  const id=current.id,version=current.version;set("review-error","");
  $("approve").disabled=true;$("reject").disabled=true;
  try{await api("/incidents/"+encodeURIComponent(id)+"/decision",{method:"POST",body:JSON.stringify({version,decision,reason:$("review-reason").value})});$("review-reason").value="";await refresh();}
  catch(err){set("review-error",err.message);}
  finally{$("approve").disabled=false;$("reject").disabled=false;}
}
$("review-form").addEventListener("submit",e=>{e.preventDefault();decide("APPROVE");});$("reject").addEventListener("click",()=>decide("REJECT"));
const templates={
  pool:["payments-api","P1","Payment requests time out during peak traffic","db_pool_wait, db_pool_exhausted, db_latency"],
  lag:["orders-consumer","P2","Order processing backlog grows","kafka_lag, consumer_slow, queue_growth"],
  release:["checkout-api","P2","Checkout errors rise on the new release","recent_release, error_spike, version_skew"],
  ambiguous:["payments-api","P1","Database saturation and provider timeout observed","db_pool_wait, db_pool_exhausted, db_latency, upstream_timeout, dependency_errors, retry_spike"],
  unknown:["billing-api","P3","Unexpected DNS failure","dns_failure"]
};
$("template").addEventListener("change",()=>{
  const t=templates[$("template").value];if(!t)return;
  $("external").value="INC-"+Date.now().toString(36);["service","severity","summary","signal-input"].forEach((id,index)=>$(id).value=t[index]);
});
$("incident-form").addEventListener("submit",async e=>{
  e.preventDefault();set("create-error","");$("submit-incident").disabled=true;
  try{
    const body={externalId:$("external").value.trim(),service:$("service").value.trim(),severity:$("severity").value,summary:$("summary").value.trim(),signals:$("signal-input").value.split(",").map(x=>x.trim()).filter(Boolean)};
    if(!body.signals.length||body.signals.length>12||body.signals.some(s=>!/^[a-z0-9_]{1,64}$/.test(s)))throw new Error("Enter 1–12 valid signal identifiers.");
    const r=await api("/incidents",{method:"POST",body:JSON.stringify(body)});selected=r.incident.id;filter="ALL";document.querySelectorAll(".stat").forEach(b=>b.classList.toggle("active",b.dataset.filter==="ALL"));
    $("incident-form").reset();showQueue();await refresh();
  }catch(err){set("create-error",err.message);}finally{$("submit-incident").disabled=false;}
});
setInterval(()=>{if(token&&!$("queue-view").hidden)refresh();},3000);

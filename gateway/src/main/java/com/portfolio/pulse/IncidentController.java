package com.portfolio.pulse;
import static com.portfolio.pulse.Contracts.*;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api")
public class IncidentController {
    private final Store store;
    private final IdentityDirectory identities;
    public IncidentController(Store store,IdentityDirectory identities){this.store=store;this.identities=identities;}
    private Actor actor(Jwt jwt){return identities.actor(jwt.getSubject());}
    @GetMapping("/me") Actor me(@AuthenticationPrincipal Jwt jwt){return actor(jwt);}
    @GetMapping("/incidents") List<Store.Incident> list(@AuthenticationPrincipal Jwt jwt){return store.list(actor(jwt).tenant());}
    @GetMapping("/incidents/{id}") Store.Incident get(@AuthenticationPrincipal Jwt jwt,@PathVariable String id){return store.get(actor(jwt).tenant(),id);}
    @GetMapping("/incidents/{id}/audit") List<Map<String,Object>> audit(@AuthenticationPrincipal Jwt jwt,@PathVariable String id){return store.audit(actor(jwt).tenant(),id);}
    @PostMapping("/incidents") ResponseEntity<Store.Created> create(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody IncidentRequest request){
        var result=store.create(actor(jwt),request);
        return ResponseEntity.status(result.duplicate()?HttpStatus.OK:HttpStatus.ACCEPTED).body(result);
    }
    @PostMapping("/incidents/{id}/decision") Store.Incident decide(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@Valid @RequestBody DecisionRequest request){
        return store.decision(actor(jwt),id,request);
    }
    @GetMapping("/stats") Map<String,Object> stats(@AuthenticationPrincipal Jwt jwt){return store.stats(actor(jwt).tenant());}
}

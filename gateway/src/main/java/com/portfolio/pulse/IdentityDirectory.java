package com.portfolio.pulse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

@Component
public class IdentityDirectory {
    private record Account(Actor actor,String hash) {}
    private final BCryptPasswordEncoder bcrypt=new BCryptPasswordEncoder(10);
    private final String unknownHash=bcrypt.encode(UUID.randomUUID().toString());
    private final Map<String,Account> accounts;
    public IdentityDirectory(@Value("${pulse.operator-password}") String operator,
                             @Value("${pulse.reviewer-password}") String reviewer,
                             @Value("${pulse.beta-password}") String beta) {
        if (new HashSet<>(List.of(operator,reviewer,beta)).size()!=3 ||
            List.of(operator,reviewer,beta).stream().anyMatch(p->p.length()<12 || p.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72))
            throw new IllegalStateException("Three distinct demo passwords of 12+ characters required");
        accounts=Map.of("alpha-operator", account("alpha","alpha-operator","OPERATOR",operator),
            "alpha-reviewer",account("alpha","alpha-reviewer","REVIEWER",reviewer),
            "beta-reviewer",account("beta","beta-reviewer","REVIEWER",beta));
    }
    private Account account(String tenant,String user,String role,String password) {
        return new Account(new Actor(tenant,user,role),bcrypt.encode(password));
    }
    public Actor authenticate(String name,String password) {
        Account a=accounts.get(name);
        boolean ok=bcrypt.matches(password,a==null?unknownHash:a.hash());
        if(a==null || !ok) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid credentials");
        return a.actor();
    }
    public Actor actor(String subject) {
        Account a=accounts.get(subject);
        if(a==null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return a.actor();
    }
}

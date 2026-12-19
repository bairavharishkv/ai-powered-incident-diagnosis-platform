package com.portfolio.pulse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    record Login(@NotBlank @Size(max=48) String username,
                 @NotBlank @Size(max=72) String password) {}
    private final IdentityDirectory directory;
    private final JwtEncoder encoder;
    private long minute=-1; private int attempts=0;

    public AuthController(IdentityDirectory directory,JwtEncoder encoder) {
        this.directory=directory; this.encoder=encoder;
    }

    // Global bounded login throttle for the synthetic demo. Production should use IdP / per-client limits.
    synchronized void throttle() {
        long now=Instant.now().getEpochSecond()/60;
        if (minute!=now) { minute=now; attempts=0; }
        if (++attempts>60) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Login rate limit reached");
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String,Object>> login(@Valid @RequestBody Login request) {
        throttle();
        if (request.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid credentials");
        Actor actor=directory.authenticate(request.username(),request.password());
        Instant now=Instant.now();
        JwtClaimsSet claims=JwtClaimsSet.builder().issuer(SecurityConfig.ISSUER).subject(actor.user())
            .issuedAt(now).expiresAt(now.plusSeconds(900)).build();
        String token=encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims)).getTokenValue();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("token",token,"expires_in",900,"actor",actor));
    }
}

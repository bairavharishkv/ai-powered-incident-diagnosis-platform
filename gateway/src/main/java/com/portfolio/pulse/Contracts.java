package com.portfolio.pulse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public final class Contracts {
    private Contracts() {}
    public record IncidentRequest(
        @NotBlank @Pattern(regexp="[a-zA-Z0-9._-]{1,80}") String externalId,
        @NotBlank @Pattern(regexp="[a-z0-9-]{1,64}") String service,
        @NotBlank @Pattern(regexp="P[1-4]") String severity,
        @NotBlank @Size(max=300) String summary,
        @NotEmpty @Size(max=12) List<@NotBlank @Pattern(regexp="[a-z0-9_]{1,64}") String> signals) {}
    public record DecisionRequest(@NotNull @Positive Long version,
        @NotBlank @Pattern(regexp="APPROVE|REJECT") String decision,
        @NotBlank @Size(max=300) String reason) {}
    public record Evidence(@NotBlank @Size(max=80) String id,
        @NotBlank @Size(max=160) String title,
        @NotBlank @Size(max=500) String excerpt) {}
    public record Hypothesis(@NotBlank @Size(max=64) String cause,
        @NotBlank @Size(max=180) String title,
        @Min(0) @Max(100) int confidence,
        @Size(max=12) @NotNull List<@NotBlank String> matchedSignals,
        @Size(max=12) @NotNull List<@NotBlank String> missingSignals,
        @Size(max=10) @NotNull List<@NotBlank String> evidenceIds) {}
    public record Recommendation(@NotBlank @Size(max=64) String actionId,
        @NotBlank @Size(max=200) String title, @NotBlank @Size(max=400) String procedure,
        @NotBlank @Size(max=200) String verification, @NotBlank @Size(max=200) String rollback,
        @NotBlank @Pattern(regexp="REVIEW_REQUIRED") String policy) {}
    public record Diagnosis(@NotBlank @Pattern(regexp="AWAITING_APPROVAL|NEEDS_INVESTIGATION|FAILED") String outcome,
        @NotNull @Size(max=5) List<@Valid Hypothesis> hypotheses,
        @NotNull @Size(max=10) List<@Valid Evidence> evidence,
        @Valid Recommendation recommendation,
        @NotBlank @Size(max=500) String rationale,
        @NotNull @Size(max=6) List<@NotBlank @Size(max=40) String> trace,
        @NotBlank @Pattern(regexp="local|openai|fallback") String mode,
        @Size(max=700) String llmNote,
        @NotNull @Min(0) Long durationMs) {}
    public record DiagnosisEvent(@Min(1) @Max(1) int schemaVersion,
        @NotBlank @Pattern(regexp="incident.diagnosed") String type,
        @NotBlank @Pattern(regexp="[0-9a-f-]{36}") String eventId,
        @NotBlank @Pattern(regexp="[0-9a-f-]{36}") String incidentId,
        @NotBlank @Pattern(regexp="alpha|beta") String tenant,
        @NotNull @Valid Diagnosis diagnosis) {}
}

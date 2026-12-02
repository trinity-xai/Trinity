package edu.jhuapl.trinity.data.messages.llm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * LLM proposals for review of already-extracted, ID-addressed source claims.
 * An action is not an independent source fact or human approval. The engine
 * validates proposals before application and retains its audit trail.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SourceSemanticReviewResponse(
        @JsonProperty("actions") List<Action> actions) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Action(
            @JsonProperty("claimId") String claimId,
            @JsonProperty("action") String action,
            @JsonProperty("subject") String subject,
            @JsonProperty("subjectKind") String subjectKind,
            @JsonProperty("predicate") String predicate,
            @JsonProperty("object") String object,
            @JsonProperty("objectKind") String objectKind,
            @JsonProperty("evidenceWindowId") String evidenceWindowId,
            @JsonProperty("evidencePassageId") String evidencePassageId,
            @JsonProperty("evidenceQuote") String evidenceQuote,
            @JsonProperty("reason") String reason,
            @JsonProperty("entityName") String entityName,
            @JsonProperty("canonicalName") String canonicalName,
            @JsonProperty("entityKind") String entityKind) { }
}

package edu.jhuapl.trinity.data.messages.llm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Occurrence-pair proposals, never graph IDs or new factual relationships. */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SourceSemanticLateIdentityResponse(@JsonProperty("actions") List<Action> actions) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Action(@JsonProperty("pairId") String pairId,
                         @JsonProperty("action") String action,
                         @JsonProperty("leftRef") String leftRef,
                         @JsonProperty("rightRef") String rightRef,
                         @JsonProperty("leftQuote") String leftQuote,
                         @JsonProperty("rightQuote") String rightQuote,
                         @JsonProperty("leftScope") String leftScope,
                         @JsonProperty("rightScope") String rightScope,
                         @JsonProperty("reason") String reason) { }
}

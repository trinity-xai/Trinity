package edu.jhuapl.trinity.data.messages.llm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Typed LLM suggestion payload. Every alias requires independently verified source evidence. */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SourceSemanticIdentityResponse(
        @JsonProperty("aliases") List<Alias> aliases) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Alias(
            @JsonProperty("alias") String alias,
            @JsonProperty("canonical") String canonical,
            @JsonProperty("kind") String kind,
            @JsonProperty("windowId") String windowId,
            @JsonProperty("quote") String quote) { }
}

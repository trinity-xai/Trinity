package edu.jhuapl.trinity.data.messages.llm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Typed response contract for one chat-based semantic extraction window.
 * The prompt/schema describe the desired output; the extraction engine still
 * validates supported predicates and entity kinds. The quote is an
 * LLM-reported excerpt, not a separately verified exact source span.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SourceSemanticExtractionResponse(
        @JsonProperty("entities") List<Entity> entities,
        @JsonProperty("relations") List<Relation> relations) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Entity(
            @JsonProperty("name") String name,
            @JsonProperty("kind") String kind,
            @JsonProperty("windowId") String windowId,
            @JsonProperty("passageId") String passageId,
            @JsonProperty("blockId") String blockId,
            @JsonProperty("quote") String quote) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Relation(
            @JsonProperty("subject") String subject,
            @JsonProperty("subjectKind") String subjectKind,
            @JsonProperty("predicate") String predicate,
            @JsonProperty("object") String object,
            @JsonProperty("objectKind") String objectKind,
            @JsonProperty("windowId") String windowId,
            @JsonProperty("passageId") String passageId,
            @JsonProperty("blockId") String blockId,
            @JsonProperty("quote") String quote) { }
}

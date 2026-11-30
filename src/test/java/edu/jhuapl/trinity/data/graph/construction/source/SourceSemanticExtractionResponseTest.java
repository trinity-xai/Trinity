package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.messages.llm.SourceSemanticExtractionResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Jackson DTO contract checks; no REST or other external service use. */
class SourceSemanticExtractionResponseTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void annotatedResponseReadsEntitiesAndRelations() throws Exception {
        String payload = """
            {"entities":[{"name":"Station Vega","kind":"SYSTEM","windowId":"w1",
              "quote":"Station Vega supports Mission Alpha."}],
             "relations":[{"subject":"Station Vega","subjectKind":"SYSTEM",
              "predicate":"SUPPORTS","object":"Mission Alpha","objectKind":"EVENT",
              "windowId":"w1","quote":"Station Vega supports Mission Alpha."}]}
            """;
        SourceSemanticExtractionResponse response =
            mapper.readValue(payload, SourceSemanticExtractionResponse.class);
        assertEquals(1, response.entities().size());
        assertEquals("Station Vega", response.entities().get(0).name());
        assertNull(response.entities().get(0).passageId());
        assertEquals("SUPPORTS", response.relations().get(0).predicate());
    }

    @Test void emptyResponseAndUnknownFieldsRemainCompatible() throws Exception {
        String payload = """
            {"entities":[],"relations":[],"futureProperty":false}
            """;
        SourceSemanticExtractionResponse response =
            mapper.readValue(payload, SourceSemanticExtractionResponse.class);
        assertTrue(response.entities().isEmpty());
        assertTrue(response.relations().isEmpty());
    }
}

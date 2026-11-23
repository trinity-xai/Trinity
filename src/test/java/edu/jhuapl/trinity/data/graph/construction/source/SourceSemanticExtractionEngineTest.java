package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphEdge;
import edu.jhuapl.trinity.data.graph.semantics.GraphHierarchyIndex;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticValidator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Offline contract tests; responses emulate what the configured chat service returns. */
class SourceSemanticExtractionEngineTest {
    private static final String TEXT = "A Helix sensor is a field sensor. "
        + "A Helix sensor is also a network sensor. "
        + "The Helix sensor supports Mission Atlas.";

    private static SourceDocumentSnapshot source(String text) {
        String id = SourceDocumentIdentity.documentId("semantic-document://example");
        String revision = SourceDocumentIdentity.revision(text);
        var passage = new SourceDocumentSnapshot.Passage(
            SourceDocumentIdentity.passageId(id, revision, 0, text),
            0, text, "Sample", Map.of(), 0, text.length(), null);
        return new SourceDocumentSnapshot(id, revision, "narrative.txt", null,
            "TEXT_UTF8", text, List.of(), List.of(passage), Map.of());
    }

    private static String response(String passageId) {
        return """
            {"entities": [
              {"name":"Helix sensor","kind":"CLASS","passageId":"%s","quote":"Helix sensor is also a network"},
              {"name":"Mission Atlas","kind":"EVENT","passageId":"%s","quote":"Mission Atlas"}
            ],"relations": [
              {"subject":"Helix sensor","subjectKind":"CLASS","predicate":"SUBCLASS_OF",
               "object":"field sensor","objectKind":"CLASS","passageId":"%s",
               "quote":"A Helix sensor is a field sensor."},
              {"subject":"Helix sensor","subjectKind":"CLASS","predicate":"SUBCLASS_OF",
               "object":"network sensor","objectKind":"CLASS","passageId":"%s",
               "quote":"A Helix sensor is also a network sensor."},
              {"subject":"Helix sensor","subjectKind":"CLASS","predicate":"SUPPORTS",
               "object":"Mission Atlas","objectKind":"EVENT","passageId":"%s",
               "quote":"The Helix sensor supports Mission Atlas."}
            ]}
            """.formatted(passageId, passageId, passageId, passageId, passageId);
    }

    @Test void ordinaryProseProducesTypedEvidenceBackedMultiParentGraphWithoutSourceNodes() throws Exception {
        var source = source(TEXT);
        var result = SourceSemanticExtractionEngine.extract(source, "local-chat-model",
            prompt -> {
                assertTrue(prompt.contains("A Helix sensor is a field sensor."));
                return response(source.passages().get(0).passageId());
            }, () -> false, null);
        GraphDirectedCollection graph = result.graph();
        assertEquals(4, graph.getNodes().size());
        assertEquals(3, graph.getEdges().size());
        assertTrue(graph.getNodes().stream().noneMatch(n -> "PASSAGE".equals(n.getNodeKind())
            || "DOCUMENT".equals(n.getNodeKind())));
        assertEquals(3, result.extractedClaims());
        assertTrue(GraphSemanticValidator.validate(graph, GraphSemanticValidator.Mode.STRICT_TYPED).isValid());
        var hierarchy = GraphHierarchyIndex.build(graph).hierarchy(
            "extracted-taxonomy:" + source.documentId(), "SUBCLASS_OF");
        String helixId = graph.getNodes().stream().filter(n -> "Helix sensor".equals(n.getProperties().get("name")))
            .findFirst().orElseThrow().getEntityID();
        assertEquals(2, hierarchy.immediateParents(helixId).size());
        assertEquals(5, graph.getEvidenceRecords().size());
        assertTrue(graph.getEvidenceRecords().stream().allMatch(ev -> "UNREVIEWED".equals(ev.getReviewStatus())));
        assertTrue(graph.getNodes().stream().allMatch(n -> n.getVector() != null && n.getVector().size() == 3));
    }

    @Test void exactQuoteOffsetsPointIntoCanonicalImportedTextAndRemainStable() throws Exception {
        var source = source(TEXT);
        String pid = source.passages().get(0).passageId();
        var first = SourceSemanticExtractionEngine.extract(source, "local-chat-model",
            prompt -> response(pid), () -> false, null).graph();
        var second = SourceSemanticExtractionEngine.extract(source, "local-chat-model",
            prompt -> response(pid), () -> false, null).graph();
        assertEquals(first.getGraphId(), second.getGraphId());
        assertEquals(first.getEdges().stream().map(GraphEdge::getEdgeId).toList(),
            second.getEdges().stream().map(GraphEdge::getEdgeId).toList());
        for (var ev : first.getEvidenceRecords()) {
            assertEquals(ev.getQuote(), source.canonicalText().substring(
                ev.getStartOffset().intValue(), ev.getEndOffset().intValue()));
            assertEquals(SourceDocumentSnapshot.SPAN_COORDINATE_SYSTEM, ev.getSpanCoordinateSystem());
            assertEquals(pid, ev.getPassageId());
        }
    }

    @Test void fabricatedQuoteAndUnregisteredSourcePassageAreRejectedNotManufactured() throws Exception {
        var source = source(TEXT);
        String pid = source.passages().get(0).passageId();
        String bad = """
            {"entities":[],"relations":[
              {"subject":"Helix sensor","subjectKind":"CLASS","predicate":"SUPPORTS",
               "object":"Mission Atlas","objectKind":"EVENT","passageId":"%s",
               "quote":"The Helix sensor supports Mission Atlas."},
              {"subject":"Ghost","subjectKind":"OTHER","predicate":"TARGETS",
               "object":"Alpha","objectKind":"OTHER","passageId":"%s",
               "quote":"Ghost targets Alpha."},
              {"subject":"Ghost","subjectKind":"OTHER","predicate":"TARGETS",
               "object":"Alpha","objectKind":"OTHER","passageId":"not-supplied",
               "quote":"The Helix sensor supports Mission Atlas."}
            ]}
            """.formatted(pid, pid);
        var result = SourceSemanticExtractionEngine.extract(source, "model",
            prompt -> bad, () -> false, null);
        assertEquals(2, result.rejectedRecords());
        assertEquals(1, result.graph().getEdges().size());
        assertEquals(2, result.graph().getNodes().size());
    }

    @Test void repeatedNamesAreReconciledButIndependentClaimsRetainParallelEvidence() throws Exception {
        String content = "System A maintains Device B. System A maintains Device B in a second report.";
        var source = source(content);
        String pid = source.passages().get(0).passageId();
        String json = """
            {"entities":[],"relations":[
              {"subject":"System A","subjectKind":"SYSTEM","predicate":"MAINTAINS",
               "object":"Device B","objectKind":"SYSTEM","passageId":"%s",
               "quote":"System A maintains Device B."},
              {"subject":"system a","subjectKind":"SYSTEM","predicate":"MAINTAINS",
               "object":"Device B","objectKind":"SYSTEM","passageId":"%s",
               "quote":"System A maintains Device B in a second report."}
            ]}
            """.formatted(pid, pid);
        var graph = SourceSemanticExtractionEngine.extract(source, "local-model",
            prompt -> json, () -> false, null).graph();
        assertEquals(2, graph.getNodes().size());
        assertEquals(2, graph.getEdges().size());
        assertNotEquals(graph.getEdges().get(0).getEdgeId(), graph.getEdges().get(1).getEdgeId());
    }

    @Test void cancelledRequestNeverCallsModelAndOversizedTextCreatesBoundedWindows() {
        String large = "A sensor observes a target. ".repeat(500);
        var source = source(large);
        assertTrue(SourceSemanticExtractionEngine.requestCount(source) >= 2);
        assertThrows(CancellationException.class, () ->
            SourceSemanticExtractionEngine.extract(source, "test", prompt -> {
                fail("The cancelled extraction must not make a model call");
                return null;
            }, () -> true, null));
    }

    @Test void pdfSourcePageAndUtf16QuoteSpanAreNotInvented() throws Exception {
        String text = "Orbit-7 tracks Target-9 on page one.\n";
        String id = SourceDocumentIdentity.documentId("pdf://orbit");
        String rev = SourceDocumentIdentity.revision(text);
        var p = new SourceDocumentSnapshot.Passage(
            SourceDocumentIdentity.passageId(id, rev, 0, text), 0, text, "PDF",
            Map.of(), 0, text.length(), 1);
        var source = new SourceDocumentSnapshot(id, rev, "orbit.pdf", null,
            "PDFBOX_PER_PAGE", text,
            List.of(new SourceDocumentSnapshot.PageSpan(1, 0, text.length())), List.of(p), Map.of());
        String json = """
            {"entities":[],"relations":[
              {"subject":"Orbit-7","subjectKind":"SYSTEM","predicate":"TRACKS",
               "object":"Target-9","objectKind":"SYSTEM","passageId":"%s",
               "quote":"Orbit-7 tracks Target-9 on page one."}
            ]}
            """.formatted(p.passageId());
        var graph = SourceSemanticExtractionEngine.extract(source, "model", prompt -> json,
            () -> false, null).graph();
        assertEquals(1, graph.getEvidenceRecords().size());
        var ev = graph.getEvidenceRecords().get(0);
        assertEquals(1, ev.getPageNumber());
        assertEquals("Orbit-7 tracks Target-9 on page one.",
            text.substring(ev.getStartOffset().intValue(), ev.getEndOffset().intValue()));
    }

    @Test void customPredicateAndContradictoryEvidenceRemainDistinctClaims() throws Exception {
        String text = "Orion operates Relay A. A later assessment says Orion does not operate Relay A.";
        var source = source(text);
        String id = source.passages().get(0).passageId();
        String json = """
            {"entities":[],"relations":[
              {"subject":"Orion","subjectKind":"SYSTEM","predicate":"OPERATES",
               "object":"Relay A","objectKind":"SYSTEM","passageId":"%s",
               "quote":"Orion operates Relay A."},
              {"subject":"Orion","subjectKind":"SYSTEM","predicate":"DOES_NOT_OPERATE",
               "object":"Relay A","objectKind":"SYSTEM","passageId":"%s",
               "quote":"Orion does not operate Relay A."}
            ]}
            """.formatted(id, id);
        var graph = SourceSemanticExtractionEngine.extract(source, "model", prompt -> json,
            () -> false, null).graph();
        assertEquals(2, graph.getEdges().size());
        assertEquals(2, graph.getPredicateDefinitions().size());
        assertEquals(2, graph.getEvidenceRecords().size());
        assertTrue(GraphSemanticValidator.validate(graph, GraphSemanticValidator.Mode.STRICT_TYPED).isValid());
    }

    @Test void conflictingTaxonomyCycleIsRetainedForReviewRatherThanDropped() throws Exception {
        String prose = "Class A is a type of Class B. Class B is a type of Class A.";
        var source = source(prose);
        String id = source.passages().get(0).passageId();
        String json = """
            {"entities":[],"relations":[
              {"subject":"Class A","subjectKind":"CLASS","predicate":"SUBCLASS_OF",
               "object":"Class B","objectKind":"CLASS","passageId":"%s",
               "quote":"Class A is a type of Class B."},
              {"subject":"Class B","subjectKind":"CLASS","predicate":"SUBCLASS_OF",
               "object":"Class A","objectKind":"CLASS","passageId":"%s",
               "quote":"Class B is a type of Class A."}
            ]}
            """.formatted(id, id);
        var graph = SourceSemanticExtractionEngine.extract(source, "model", prompt -> json,
            () -> false, null).graph();
        assertEquals(2, graph.getEdges().size());
        assertNotNull(graph.getRunProvenance().getParameters().get("hierarchyCycleWarnings"));
    }

    @Test void emptyOutputDoesNotCreateMisleading3DGraph() {
        var source = source(TEXT);
        assertThrows(IllegalStateException.class, () ->
            SourceSemanticExtractionEngine.extract(source, "test",
                prompt -> "{\"entities\":[],\"relations\":[]}", () -> false, null));
    }

    @Test void modelFailureIsPropagatedRatherThanReturningPartialMisleadingGraph() {
        var source = source(TEXT);
        assertThrows(IllegalStateException.class, () ->
            SourceSemanticExtractionEngine.extract(source, "test", prompt -> {
                throw new IllegalStateException("Model is unavailable");
            }, () -> false, null));
    }
}

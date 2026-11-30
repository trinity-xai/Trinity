package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticValidator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Fully offline tests: fixed in-memory text and deterministic simulated replies. */
class SourceSemanticAdaptiveExtractionTest {
    private static final String QUOTE =
        "Orion platform transmits status to Station Vega during synchronization.";

    private static SourceDocumentSnapshot document(List<String> chunks, boolean withPages) {
        String whole = String.join("", chunks);
        String id = SourceDocumentIdentity.documentId("in-memory-knowledge-test");
        String rev = SourceDocumentIdentity.revision(whole);
        List<SourceDocumentSnapshot.Passage> passages = new ArrayList<>();
        List<SourceDocumentSnapshot.PageSpan> pages = new ArrayList<>();
        int offset = 0;
        for (int i = 0; i < chunks.size(); i++) {
            String chunk = chunks.get(i);
            passages.add(new SourceDocumentSnapshot.Passage(
                SourceDocumentIdentity.passageId(id, rev, i, chunk), i,
                chunk, "Plain prose", Map.of(), offset, offset + chunk.length(),
                withPages ? i + 1 : null));
            if (withPages) pages.add(new SourceDocumentSnapshot.PageSpan(i + 1,
                offset, offset + chunk.length()));
            offset += chunk.length();
        }
        return new SourceDocumentSnapshot(id, rev, "synthetic.txt", null,
            "TEXT_UTF8", whole, pages, passages, Map.of());
    }

    private static String windowId(String prompt) {
        String key = "\"windowId\":\"";
        int start = prompt.lastIndexOf(key);
        assertTrue(start >= 0);
        start += key.length();
        return prompt.substring(start, prompt.indexOf('"', start));
    }

    private static String claim(String windowId) {
        return "{\"entities\":[],\"relations\":[{"
            + "\"subject\":\"Orion platform\",\"subjectKind\":\"SYSTEM\","
            + "\"predicate\":\"TRANSMITS_TO\","
            + "\"object\":\"Station Vega\",\"objectKind\":\"SYSTEM\","
            + "\"windowId\":\"" + windowId + "\",\"quote\":\"" + QUOTE + "\"}]}";
    }

    @Test void contiguousOriginalPassagesProvideExactMultiPassageEvidence() throws Exception {
        int midpoint = QUOTE.indexOf("Station Vega");
        String prefix = "Technical findings. ";
        var source = document(List.of(prefix + QUOTE.substring(0, midpoint),
            QUOTE.substring(midpoint) + " Additional analysis follows.",
            " A final passage contains unrelated material."), false);
        assertEquals(3, source.passages().size());
        var candidates = SourceSemanticExtractionEngine.batches(source);
        assertTrue(candidates.stream().flatMap(List::stream).anyMatch(w ->
            w.text().contains(QUOTE) && w.segments().size() >= 2));
        var result = SourceSemanticExtractionEngine.extract(source, "offline-model", prompt ->
            prompt.contains(QUOTE) ? claim(windowId(prompt)) : "{\"entities\":[],\"relations\":[]}",
            () -> false, null);
        GraphDirectedCollection graph = result.graph();
        assertEquals(1, graph.getEdges().size());
        assertEquals(2, graph.getEvidenceRecords().size());
        assertEquals(2, graph.getEdges().get(0).getRelationship()
            .getSemantics().getEvidenceIds().size());
        StringBuilder full = new StringBuilder();
        for (int i = 0; i < graph.getEvidenceRecords().size(); i++) {
            var evidence = graph.getEvidenceRecords().get(i);
            assertEquals(source.passages().get(i).passageId(), evidence.getPassageId());
            assertEquals(evidence.getQuote(), source.canonicalText().substring(
                evidence.getStartOffset().intValue(), evidence.getEndOffset().intValue()));
            full.append(evidence.getQuote());
        }
        assertEquals(QUOTE, full.toString());
        assertTrue(GraphSemanticValidator.validate(graph,
            GraphSemanticValidator.Mode.STRICT_TYPED).isValid());
    }

    @Test void quoteCrossingDocumentPageBoundaryRetainsBothPageNumbers() throws Exception {
        int at = QUOTE.indexOf("Station Vega");
        var source = document(List.of(QUOTE.substring(0, at), QUOTE.substring(at)), true);
        var graph = SourceSemanticExtractionEngine.extract(source, "offline-model",
            prompt -> claim(windowId(prompt)), () -> false, null).graph();
        assertEquals(List.of(1, 2), graph.getEvidenceRecords().stream()
            .map(ev -> ev.getPageNumber()).toList());
        assertTrue(graph.getEvidenceRecords().stream().allMatch(ev ->
            SourceDocumentSnapshot.SPAN_COORDINATE_SYSTEM.equals(ev.getSpanCoordinateSystem())));
    }

    @Test void truncatedResponseIsRecoveredBySplittingOnlyFailedWindow() throws Exception {
        var source = document(List.of("Intro material. " + QUOTE + " Another finding. "
            + "Further paragraphs of ordinary technical narrative. ".repeat(35)), false);
        int initial = SourceSemanticExtractionEngine.requestCount(source);
        AtomicInteger invoked = new AtomicInteger();
        List<int[]> updates = new ArrayList<>();
        var result = SourceSemanticExtractionEngine.extract(source, "offline-model", prompt -> {
            invoked.incrementAndGet();
            if ("w1".equals(windowId(prompt))) {
                throw new SourceSemanticExtractionEngine.OutputTruncatedException();
            }
            return prompt.contains(QUOTE) ? claim(windowId(prompt))
                : "{\"entities\":[],\"relations\":[]}";
        }, () -> false, (done, total) -> updates.add(new int[] { done, total }));
        assertTrue(result.requests() > initial);
        assertEquals(result.requests(), invoked.get());
        assertEquals(1, result.graph().getEdges().size());
        assertEquals(result.requests(), updates.get(updates.size() - 1)[0]);
        assertEquals(result.requests(), updates.get(updates.size() - 1)[1]);
    }

    @Test void permanentTruncationFailsAfterBoundedAttemptsWithoutProducingGraph() {
        var source = document(List.of("Detailed technical prose. ".repeat(92)), false);
        AtomicInteger invoked = new AtomicInteger();
        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
            SourceSemanticExtractionEngine.extract(source, "offline-model", prompt -> {
                invoked.incrementAndGet();
                throw new SourceSemanticExtractionEngine.OutputTruncatedException();
            }, () -> false, null));
        assertTrue(error.getMessage().contains("remains truncated"));
        assertTrue(invoked.get() <= 12, "Recovery must remain bounded");
    }

    @Test void noncontiguousOrDerivedPassagesAreNeverArtificiallyJoined() {
        String first = "Orion platform transmits status to ";
        String second = "Station Vega during synchronization.";
        String whole = first + "  " + second;
        String id = SourceDocumentIdentity.documentId("gap-source");
        String revision = SourceDocumentIdentity.revision(whole);
        var source = new SourceDocumentSnapshot(id, revision, "report.txt", null,
            "TEXT_UTF8", whole, List.of(), List.of(
                new SourceDocumentSnapshot.Passage(
                    SourceDocumentIdentity.passageId(id, revision, 0, first), 0,
                    first, "a", Map.of(), 0, first.length(), null),
                new SourceDocumentSnapshot.Passage(
                    SourceDocumentIdentity.passageId(id, revision, 1, second), 1,
                    second, "b", Map.of(), first.length() + 2, whole.length(), null)), Map.of());
        assertTrue(SourceSemanticExtractionEngine.batches(source).stream()
            .flatMap(List::stream).noneMatch(w -> w.segments().size() > 1));
        var derived = new SourceDocumentSnapshot(id, revision, "derived.txt", null,
            "DERIVED", "", List.of(), List.of(
                new SourceDocumentSnapshot.Passage("derived-a", 0, first, "a", Map.of(), null, null, null),
                new SourceDocumentSnapshot.Passage("derived-b", 1, second, "b", Map.of(), null, null, null)), Map.of());
        assertTrue(SourceSemanticExtractionEngine.batches(derived).stream()
            .flatMap(List::stream).noneMatch(w -> w.text().contains(QUOTE)));
    }

    @Test void threeLargeImportedChunksAllowBoundaryContextWithoutRechunking() {
        String before = "Orion platform transmits status to ";
        String after = "Station Vega during synchronization.";
        String first = "x".repeat(16384 - before.length()) + before;
        String second = after + "y".repeat(16384 - after.length());
        String third = "z".repeat(12000);
        var source = document(List.of(first, second, third), false);
        assertEquals(3, source.passages().size());
        assertTrue(SourceSemanticExtractionEngine.batches(source).stream()
            .flatMap(List::stream).anyMatch(w -> w.text().contains(QUOTE)
                && w.segments().stream().map(SourceSemanticExtractionEngine.Segment::passageId)
                    .distinct().count() == 2));
        assertTrue(SourceSemanticExtractionEngine.requestCount(source) >= 15);
    }

    @Test void overlappingExtractionWindowsDoNotDuplicateOneSourceAssertion() throws Exception {
        // Place one full statement in the shared overlap of two adjacent windows.
        String prefix = "f".repeat(2130);
        var source = document(List.of(prefix + QUOTE + " More narrative." + "g".repeat(2700)), false);
        assertTrue(SourceSemanticExtractionEngine.batches(source).stream()
            .flatMap(List::stream).filter(w -> w.text().contains(QUOTE)).count() >= 2);
        var graph = SourceSemanticExtractionEngine.extract(source, "offline-model", prompt ->
            prompt.contains(QUOTE) ? claim(windowId(prompt))
                : "{\"entities\":[],\"relations\":[]}", () -> false, null).graph();
        assertEquals(1, graph.getEdges().size());
        assertEquals(1, graph.getEvidenceRecords().size());
    }

    @Test void malformedJsonResponseAlsoSplitsFailedWindow() throws Exception {
        var source = document(List.of("Intro. " + QUOTE + " Miscellaneous prose. "
            + "Additional technical notes are included. ".repeat(40)), false);
        var result = SourceSemanticExtractionEngine.extract(source, "offline-model", prompt -> {
            if ("w1".equals(windowId(prompt))) return "{\"entities\":[";
            return prompt.contains(QUOTE) ? claim(windowId(prompt))
                : "{\"entities\":[],\"relations\":[]}";
        }, () -> false, null);
        assertEquals(1, result.graph().getEdges().size());
        assertTrue(result.requests() > SourceSemanticExtractionEngine.requestCount(source));
    }

    @Test void cancellationBeforeFirstWindowAvoidsResponderInvocation() {
        var source = document(List.of("Orion platform transmits status to Station Vega."), false);
        AtomicInteger called = new AtomicInteger();
        assertThrows(CancellationException.class, () -> SourceSemanticExtractionEngine.extract(
            source, "offline-model", prompt -> {
                called.incrementAndGet();
                return "{\"entities\":[],\"relations\":[]}";
            }, () -> true, null));
        assertEquals(0, called.get());
    }
}

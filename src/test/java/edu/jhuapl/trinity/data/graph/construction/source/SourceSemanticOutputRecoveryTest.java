package edu.jhuapl.trinity.data.graph.construction.source;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Isolated in-memory tests. No external service or transport is constructed. */
class SourceSemanticOutputRecoveryTest {
    private static final String QUOTE =
        "Orion platform transmits status to Station Vega during synchronization.";

    private static SourceDocumentSnapshot document(List<String> chunks) {
        String all = String.join("", chunks);
        String id = SourceDocumentIdentity.documentId("offline-source");
        String revision = SourceDocumentIdentity.revision(all);
        List<SourceDocumentSnapshot.Passage> passages = new ArrayList<>();
        int offset = 0;
        for (int i = 0; i < chunks.size(); i++) {
            String part = chunks.get(i);
            passages.add(new SourceDocumentSnapshot.Passage(
                SourceDocumentIdentity.passageId(id, revision, i, part), i,
                part, "Ordinary prose", Map.of(), offset, offset + part.length(), null));
            offset += part.length();
        }
        return new SourceDocumentSnapshot(id, revision, "offline.txt", null,
            "TEXT_UTF8", all, List.of(), passages, Map.of());
    }

    private static String windowId(String prompt) {
        String key = "\"windowId\":\"";
        int from = prompt.lastIndexOf(key);
        assertTrue(from >= 0);
        from += key.length();
        return prompt.substring(from, prompt.indexOf('"', from));
    }

    private static String claim(String window) {
        return "{\"entities\":[],\"relations\":[{"
            + "\"subject\":\"Orion platform\",\"subjectKind\":\"SYSTEM\","
            + "\"predicate\":\"TRANSMITS_TO\","
            + "\"object\":\"Station Vega\",\"objectKind\":\"SYSTEM\","
            + "\"windowId\":\"" + window + "\",\"quote\":\"" + QUOTE + "\"}]}";
    }

    @Test void outputLengthRetriesSameTextWithLargerBudgetBeforeSplitting() throws Exception {
        var source = document(List.of("The technical report states: " + QUOTE));
        List<Integer> budgets = new ArrayList<>();
        List<String> prompts = new ArrayList<>();
        List<int[]> progress = new ArrayList<>();
        var result = SourceSemanticExtractionEngine.extract(source, "offline-model", (prompt, budget) -> {
            prompts.add(prompt);
            budgets.add(budget);
            if (budgets.size() == 1) throw new SourceSemanticExtractionEngine.OutputTruncatedException();
            return claim(windowId(prompt));
        }, () -> false, (done, total) -> progress.add(new int[] {done, total}));
        assertEquals(List.of(SourceSemanticExtractionEngine.INITIAL_OUTPUT_TOKENS,
            SourceSemanticExtractionEngine.RECOVERY_OUTPUT_TOKENS), budgets);
        assertTrue(prompts.get(1).contains("RECOVERY:"));
        assertTrue(prompts.get(0).contains(QUOTE) && prompts.get(1).contains(QUOTE));
        assertEquals(2, result.requests());
        assertEquals(1, result.graph().getEdges().size());
        assertEquals(2, progress.get(progress.size() - 1)[0]);
        assertEquals(2, progress.get(progress.size() - 1)[1]);
    }

    @Test void malformedResponseRetriesWithCompactJsonContract() throws Exception {
        var source = document(List.of(QUOTE));
        AtomicInteger calls = new AtomicInteger();
        var graph = SourceSemanticExtractionEngine.extract(source, "offline-model", (prompt, budget) -> {
            if (calls.incrementAndGet() == 1) return "{\"entities\":[";
            assertEquals(SourceSemanticExtractionEngine.RECOVERY_OUTPUT_TOKENS, budget);
            return claim(windowId(prompt));
        }, () -> false, null).graph();
        assertEquals(2, calls.get());
        assertEquals(1, graph.getEdges().size());
    }

    @Test void persistentTruncationHasHardPerOriginalWindowRequestLimit() {
        var source = document(List.of("Detailed ordinary prose. ".repeat(105)));
        AtomicInteger calls = new AtomicInteger();
        var ex = assertThrows(IllegalStateException.class, () ->
            SourceSemanticExtractionEngine.extract(source, "offline-model", (prompt, budget) -> {
                calls.incrementAndGet();
                throw new SourceSemanticExtractionEngine.OutputTruncatedException();
            }, () -> false, null));
        assertTrue(ex.getMessage().contains("bounded attempts")
            || ex.getMessage().contains("output tokens"));
        assertTrue(calls.get() <= 12, "Must not repeatedly call the model without a bound");
    }

    @Test void threeImportedChunksContinuePastThirdWindowWithLengthRecovery() throws Exception {
        String filler = "Technical discussion and observations. ";
        String whole = QUOTE + filler.repeat(1250);
        var source = document(List.of(whole.substring(0, 16384),
            whole.substring(16384, 32768), whole.substring(32768)));
        int planned = SourceSemanticExtractionEngine.requestCount(source);
        assertTrue(planned > 18);
        List<int[]> progress = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        var result = SourceSemanticExtractionEngine.extract(source, "offline-model", (prompt, budget) -> {
            calls.incrementAndGet();
            if (windowId(prompt).equals("w3") && budget == SourceSemanticExtractionEngine.INITIAL_OUTPUT_TOKENS) {
                throw new SourceSemanticExtractionEngine.OutputTruncatedException();
            }
            return prompt.contains(QUOTE) ? claim(windowId(prompt))
                : "{\"entities\":[],\"relations\":[]}";
        }, () -> false, (done, total) -> progress.add(new int[]{done, total}));
        assertEquals(planned + 1, result.requests());
        assertEquals(result.requests(), calls.get());
        assertEquals(1, result.graph().getEdges().size());
        assertEquals(result.requests(), progress.get(progress.size() - 1)[0]);
        assertEquals(result.requests(), progress.get(progress.size() - 1)[1]);
    }

    @Test void cancellationStopsBeforeAnyRecoveryCall() {
        var source = document(List.of(QUOTE));
        AtomicBoolean stop = new AtomicBoolean();
        AtomicInteger calls = new AtomicInteger();
        assertThrows(CancellationException.class, () -> SourceSemanticExtractionEngine.extract(
            source, "offline-model", (prompt, budget) -> {
                calls.incrementAndGet();
                stop.set(true);
                throw new SourceSemanticExtractionEngine.OutputTruncatedException();
            }, stop::get, null));
        assertEquals(1, calls.get());
    }

    @Test void compactRetryPreservesEvidenceAcrossOriginalPassages() throws Exception {
        int cut = QUOTE.indexOf("Station Vega");
        var source = document(List.of("Source. " + QUOTE.substring(0, cut),
            QUOTE.substring(cut) + " Further details."));
        AtomicInteger calls = new AtomicInteger();
        var result = SourceSemanticExtractionEngine.extract(source, "offline-model", (prompt, budget) -> {
            if (calls.incrementAndGet() == 1) throw new SourceSemanticExtractionEngine.OutputTruncatedException();
            return claim(windowId(prompt));
        }, () -> false, null);
        assertEquals(2, result.graph().getEvidenceRecords().size());
        assertEquals(2, result.graph().getEdges().get(0).getRelationship()
            .getSemantics().getEvidenceIds().size());
        for (var evidence : result.graph().getEvidenceRecords()) {
            assertEquals(evidence.getQuote(), source.canonicalText().substring(
                evidence.getStartOffset().intValue(), evidence.getEndOffset().intValue()));
        }
    }
}

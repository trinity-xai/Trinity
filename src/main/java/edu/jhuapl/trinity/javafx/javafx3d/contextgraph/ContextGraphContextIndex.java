package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphNode;
import edu.jhuapl.trinity.data.graph.semantics.GraphEvidence;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Source-qualified mention and lexical index. Only the affinity builder owns this workspace. */
final class ContextGraphContextIndex {
    static final int MAX_POSTING = 512;
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Set<String> STOP = Set.of("a", "an", "and", "are", "as", "at", "be",
        "been", "by", "for", "from", "has", "have", "in", "is", "it", "its", "of", "on",
        "or", "that", "the", "their", "this", "to", "was", "were", "which", "with", "will");

    // A window ID is scoped to its extraction run, a block to its passage.
    // A missing document/revision is not a wildcard.
    record SourceKey(ContextGraphAffinityModel.SourceKind kind, String documentId, String revision,
                     String passageId, String blockId, String runId, String windowId) {
        static final Comparator<SourceKey> ORDER = Comparator.comparing(SourceKey::kind)
            .thenComparing(SourceKey::documentId).thenComparing(SourceKey::revision)
            .thenComparing(SourceKey::passageId).thenComparing(SourceKey::blockId)
            .thenComparing(SourceKey::runId).thenComparing(SourceKey::windowId);
    }

    record Profile(Map<String, Double> terms, List<SourceKey> sources) { }

    final List<Profile> profiles;
    final Map<String, List<Integer>> termPostings = new HashMap<>();
    final Map<SourceKey, List<Integer>> sourcePostings = new HashMap<>();
    final int missingEvidenceReferences;
    final int ambiguousEvidenceIds;
    final int nodesWithMentionEvidence;
    final int nodesWithQualifiedSource;
    final int nodesWithLexicalTerms;
    final int ignoredCommonTerms;
    final int broadSourceGroups;
    final int unqualifiedEvidenceReferences;

    ContextGraphContextIndex(GraphDirectedCollection graph, List<GraphNode> nodes,
                             BooleanSupplier cancelled) {
        Map<String, GraphEvidence> evidence = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        if (graph.getEvidenceRecords() != null) {
            for (GraphEvidence item : graph.getEvidenceRecords()) {
                ContextGraphAffinityModel.checkCancelled(cancelled);
                if (item == null || blank(item.getEvidenceId())) continue;
                String id = item.getEvidenceId();
                if (ambiguous.contains(id)) continue;
                if (evidence.putIfAbsent(id, item) != null) {
                    evidence.remove(id);
                    ambiguous.add(id);
                }
            }
        }
        ambiguousEvidenceIds = ambiguous.size();
        int missing = 0, unqualified = 0, withEvidence = 0, withSource = 0;
        List<Map<String, Double>> rawTerms = new ArrayList<>(nodes.size());
        List<List<SourceKey>> sources = new ArrayList<>(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            ContextGraphAffinityModel.checkCancelled(cancelled);
            Map<String, Object> properties = nodes.get(i).getProperties();
            if (properties == null) properties = Map.of();
            // Binary per-field weights: repeated names/quotes never inflate a term.
            Map<String, Double> terms = new TreeMap<>();
            for (String key : List.of("name", "displayName", "title", "observedNames",
                "sourceVerifiedAliases", "aliases", "alias", "alternativeNames", "alternative_names")) {
                for (String text : strings(properties.get(key))) addTerms(terms, text, 1.5);
            }
            for (String text : strings(properties.get("description"))) addTerms(terms, text, 1.0);
            Set<SourceKey> keys = new TreeSet<>(SourceKey.ORDER);
            boolean resolved = false;
            for (String id : strings(properties.get("mentionEvidenceIds"))) {
                ContextGraphAffinityModel.checkCancelled(cancelled);
                GraphEvidence item = evidence.get(id);
                if (item == null) {
                    missing++;
                    continue;
                }
                // Do not revive explicitly rejected evidence. Unreviewed reported quotations
                // are usable as lexical hints, never treated as verified facts.
                if ("REJECTED".equalsIgnoreCase(item.getReviewStatus())) continue;
                resolved = true;
                addTerms(terms, item.getQuote(), 1.0);
                List<SourceKey> qualified = sourceKeys(item);
                if (qualified.isEmpty()) unqualified++;
                keys.addAll(qualified);
            }
            if (resolved) withEvidence++;
            if (!keys.isEmpty()) withSource++;
            List<SourceKey> sortedKeys = List.copyOf(keys);
            sources.add(sortedKeys);
            for (SourceKey key : sortedKeys)
                sourcePostings.computeIfAbsent(key, ignored -> new ArrayList<>()).add(i);
            for (String term : terms.keySet())
                termPostings.computeIfAbsent(term, ignored -> new ArrayList<>()).add(i);
            rawTerms.add(terms);
        }
        missingEvidenceReferences = missing;
        unqualifiedEvidenceReferences = unqualified;
        nodesWithMentionEvidence = withEvidence;
        nodesWithQualifiedSource = withSource;

        // Exclude extremely common words from both ranking and candidate generation.
        // No random sampling or arbitrary truncation of a posting list.
        int termLimit = Math.min(MAX_POSTING, Math.max(32, (int) Math.ceil(nodes.size() * 0.15)));
        int originalTermCount = termPostings.size();
        termPostings.entrySet().removeIf(entry -> entry.getValue().size() > termLimit);
        ignoredCommonTerms = originalTermCount - termPostings.size();
        broadSourceGroups = (int) sourcePostings.values().stream()
            .filter(posting -> posting.size() > MAX_POSTING).count();
        List<Profile> built = new ArrayList<>(nodes.size());
        int lexicalNodes = 0;
        for (int i = 0; i < nodes.size(); i++) {
            ContextGraphAffinityModel.checkCancelled(cancelled);
            Map<String, Double> weighted = new TreeMap<>();
            double squared = 0.0;
            for (var entry : rawTerms.get(i).entrySet()) {
                List<Integer> posting = termPostings.get(entry.getKey());
                if (posting == null) continue;
                double weight = entry.getValue() * (1.0 + Math.log((nodes.size() + 1.0) / (posting.size() + 1.0)));
                weighted.put(entry.getKey(), weight);
                squared += weight * weight;
            }
            if (squared > 0.0) {
                double norm = Math.sqrt(squared);
                weighted.replaceAll((term, weight) -> weight / norm);
                lexicalNodes++;
            }
            built.add(new Profile(java.util.Collections.unmodifiableMap(weighted), sources.get(i)));
        }
        profiles = List.copyOf(built);
        nodesWithLexicalTerms = lexicalNodes;
    }

    private static List<SourceKey> sourceKeys(GraphEvidence item) {
        String doc = item.getDocumentId(), revision = item.getDocumentRevision();
        if (blank(doc) || blank(revision)) return List.of();
        List<SourceKey> keys = new ArrayList<>(3);
        if (!blank(item.getPassageId())) {
            keys.add(new SourceKey(ContextGraphAffinityModel.SourceKind.PASSAGE, doc, revision,
                item.getPassageId(), "", "", ""));
            if (!blank(item.getSourceBlockId()))
                keys.add(new SourceKey(ContextGraphAffinityModel.SourceKind.BLOCK, doc, revision,
                    item.getPassageId(), item.getSourceBlockId(), "", ""));
        }
        if (!blank(item.getExtractionRunId()) && !blank(item.getSourceWindowId()))
            keys.add(new SourceKey(ContextGraphAffinityModel.SourceKind.WINDOW, doc, revision,
                "", "", item.getExtractionRunId(), item.getSourceWindowId()));
        return keys;
    }

    private static void addTerms(Map<String, Double> result, String value, double weight) {
        if (blank(value)) return;
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        var matcher = WORD.matcher(normalized);
        while (matcher.find()) {
            String token = matcher.group();
            if (token.codePointCount(0, token.length()) < 2 || STOP.contains(token)
                || token.codePoints().noneMatch(Character::isLetter)) continue;
            result.merge(token, weight, Math::max);
        }
    }

    private static Set<String> strings(Object value) {
        Set<String> values = new TreeSet<>();
        if (value instanceof String text && !text.isBlank()) values.add(text);
        else if (value instanceof Iterable<?> iterable) {
            for (Object item : iterable)
                if (item instanceof String text && !text.isBlank()) values.add(text);
        }
        return values;
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}

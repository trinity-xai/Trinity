package edu.jhuapl.trinity.data.graph.construction.source;

import java.util.List;
import java.util.Map;

/** Run-local identity overlay; graph names remain display names, not identifiers. */
public final class LateSemanticIdentityResolution {
    public record OccurrenceKey(String name, String kind, String window, String passage, String quote) { }
    public record Identity(String name, String kind, String discriminator, boolean reviewRecommended,
                    String scope, boolean provisional) {
        Identity(String name, String kind, String discriminator, boolean reviewRecommended) {
            this(name, kind, discriminator, reviewRecommended, null, false);
        }
        String key() {
            String base = SourceSemanticGraphBuilder.nameKey(name, kind);
            return discriminator == null ? base : base + "\u0000" + discriminator;
        }
    }
    public record DecisionEvidence(String leftRef, String rightRef, String action,
                            List<SourceSemanticGraphBuilder.QuotePart> leftParts,
                            List<SourceSemanticGraphBuilder.QuotePart> rightParts) { }

    static final LateSemanticIdentityResolution EMPTY = new LateSemanticIdentityResolution(
        Map.of(), Map.of(), List.of(), List.of(), Map.of());
    final Map<OccurrenceKey, Identity> assignments;
    final Map<String, Identity> refs;
    final List<DecisionEvidence> evidence;
    final List<Map<String, Object>> audit;
    final Map<String, Object> metrics;

    LateSemanticIdentityResolution(Map<OccurrenceKey, Identity> assignments, Map<String, Identity> refs,
            List<DecisionEvidence> evidence, List<Map<String, Object>> audit, Map<String, Object> metrics) {
        this.assignments = Map.copyOf(assignments);
        this.refs = Map.copyOf(refs);
        this.evidence = List.copyOf(evidence);
        this.audit = List.copyOf(audit);
        this.metrics = Map.copyOf(metrics);
    }
    static OccurrenceKey key(String name, String kind, String window, String passage, String quote) {
        return new OccurrenceKey(SourceSemanticGraphBuilder.normalizeName(name), kind,
            window, passage, quote == null ? "" : quote);
    }
    Identity identity(String name, String kind, String window, String passage, String quote,
                      Map<String, String> aliases) {
        Identity resolved = assignments.get(key(name, kind, window, passage, quote));
        return resolved != null ? resolved : new Identity(aliases.getOrDefault(
            SourceSemanticGraphBuilder.nameKey(name, kind), name), kind, null, false);
    }
}

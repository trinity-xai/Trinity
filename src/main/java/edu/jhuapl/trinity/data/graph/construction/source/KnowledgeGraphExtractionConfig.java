package edu.jhuapl.trinity.data.graph.construction.source;

/** Immutable, per-run options for source-grounded knowledge graph extraction.
 * maxEntities/maxRelations are prompt targets, NOT parser acceptance limits. */
public record KnowledgeGraphExtractionConfig(
        WindowStrategy windowStrategy,
        int maxWindowCharacters,
        int overlapCharacters,
        int maxEntities,
        int maxRelations,
        boolean initialIdentityReconciliation,
        boolean documentLinking,
        boolean semanticReview,
        boolean hierarchyEnrichment,
        boolean lateIdentityReconciliation) {

    public enum WindowStrategy { SEMANTIC, FIXED }

    public static KnowledgeGraphExtractionConfig defaults() {
        return new KnowledgeGraphExtractionConfig(WindowStrategy.SEMANTIC, 6000, 600, 40, 40,
            true, true, true, true, true);
    }

    /** Preserves existing source integrations using the original five-argument constructor. */
    public KnowledgeGraphExtractionConfig(WindowStrategy strategy, int windowChars,
            int overlap, int entities, int relations) {
        this(strategy, windowChars, overlap, entities, relations, true, true, true, true, false);
    }

    /** Keep existing six-argument UI and integration callers source-compatible. */
    public KnowledgeGraphExtractionConfig(WindowStrategy strategy, int windowChars,
            int overlap, int entities, int relations, boolean documentWide) {
        this(strategy, windowChars, overlap, entities, relations, documentWide,
            documentWide, documentWide, documentWide, false);
    }

    /** Compatibility for the previous independent review/enrichment options. */
    public KnowledgeGraphExtractionConfig(WindowStrategy strategy, int windowChars,
            int overlap, int entities, int relations, boolean documentWide,
            boolean semanticReview, boolean hierarchyEnrichment) {
        this(strategy, windowChars, overlap, entities, relations, documentWide, documentWide,
            semanticReview, hierarchyEnrichment, false);
    }

    /** Legacy aggregate accessor; execution uses the individual phase flags. */
    public boolean documentWideAnalysis() {
        return initialIdentityReconciliation || documentLinking;
    }

    public KnowledgeGraphExtractionConfig {
        if (windowStrategy == null) throw new IllegalArgumentException("Window strategy is required");
        if (maxWindowCharacters < 512 || maxWindowCharacters > 40000) {
            throw new IllegalArgumentException("Window characters must be between 512 and 40,000");
        }
        if (overlapCharacters < 0 || overlapCharacters >= maxWindowCharacters / 2) {
            throw new IllegalArgumentException("Overlap must be nonnegative and less than half the window size");
        }
        if (maxEntities < 1 || maxEntities > 500 || maxRelations < 1 || maxRelations > 500) {
            throw new IllegalArgumentException("Entity and relationship targets must be between 1 and 500");
        }
    }
}

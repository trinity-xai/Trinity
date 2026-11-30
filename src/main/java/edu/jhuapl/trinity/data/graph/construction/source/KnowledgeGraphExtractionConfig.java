package edu.jhuapl.trinity.data.graph.construction.source;

/** Immutable, per-run options for source-grounded knowledge graph extraction. */
public record KnowledgeGraphExtractionConfig(
        WindowStrategy windowStrategy,
        int maxWindowCharacters,
        int overlapCharacters,
        int maxEntities,
        int maxRelations,
        boolean documentWideAnalysis) {

    public enum WindowStrategy { SEMANTIC, FIXED }

    public static KnowledgeGraphExtractionConfig defaults() {
        return new KnowledgeGraphExtractionConfig(WindowStrategy.SEMANTIC, 6000, 600, 20, 18, true);
    }

    /** Preserves existing source integrations using the original five-argument constructor. */
    public KnowledgeGraphExtractionConfig(WindowStrategy strategy, int windowChars,
            int overlap, int entities, int relations) {
        this(strategy, windowChars, overlap, entities, relations, true);
    }

    public KnowledgeGraphExtractionConfig {
        if (windowStrategy == null) throw new IllegalArgumentException("Window strategy is required");
        if (maxWindowCharacters < 512 || maxWindowCharacters > 40000) {
            throw new IllegalArgumentException("Window characters must be between 512 and 40,000");
        }
        if (overlapCharacters < 0 || overlapCharacters >= maxWindowCharacters / 2) {
            throw new IllegalArgumentException("Overlap must be nonnegative and less than half the window size");
        }
        if (maxEntities < 1 || maxEntities > 40 || maxRelations < 1 || maxRelations > 40) {
            throw new IllegalArgumentException("Entity and relationship limits must be between 1 and 40");
        }
    }
}

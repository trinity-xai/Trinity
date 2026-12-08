package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import java.util.Locale;

/** Aggregate in-memory observations, not semantic quality or probability estimates. */
public record ContextGraphAffinityDiagnostics(
    int entityCount, long explicitNeighborPairs, int componentCount, int largestComponentSize,
    int nodesWithMentionEvidence, int nodesWithQualifiedSource, int nodesWithLexicalTerms,
    int missingEvidenceReferences, int ambiguousEvidenceIds, int unqualifiedEvidenceReferences,
    int ignoredInvalidNodes, int ignoredInvalidOrSelfEdges,
    int ignoredCommonTerms, int broadSourceGroups, int broadStructuralHubs,
    long evaluatedDirectedPairs, long retainedDirectedCandidates, long retainedAnchorCandidates,
    long retainedCrossComponentAnchors,
    Coverage all, Coverage isolates, Coverage degreeOne, Coverage outsideLargestComponent,
    int componentsWithCrossComponentAnchor, int componentsWithAnchorPathToLargest, long elapsedNanos) {

    public record Coverage(int entities, int withCandidates, int withAnchorCandidates,
                           int withCrossComponentAnchor, int withAnchorToLargestComponent) { }

    public String summary() {
        return String.format(Locale.ROOT,
            "Context affinity: %d entities, %d explicit neighbor pairs, %d components (largest %d)%n"
            + "Mention evidence=%d, qualified source=%d, lexical terms=%d; missing refs=%d, ambiguous evidence IDs=%d, unqualified refs=%d%n"
            + "Ignored invalid nodes=%d, invalid/self edges=%d, common terms=%d, broad source postings=%d, broad structural hubs=%d%n"
            + "Evaluated directed pairs=%d; retained=%d (anchor candidates=%d), separate cross-component anchors=%d%n"
            + "Coverage (any / anchor / cross-component anchor / cross-anchor to largest): all %s; isolated %s; degree one %s; outside largest %s%n"
            + "Components with cross-component anchor=%d/%d; directed anchor path to largest=%d/%d; elapsed=%.1f ms",
            entityCount, explicitNeighborPairs, componentCount, largestComponentSize,
            nodesWithMentionEvidence, nodesWithQualifiedSource, nodesWithLexicalTerms,
            missingEvidenceReferences, ambiguousEvidenceIds, unqualifiedEvidenceReferences,
            ignoredInvalidNodes, ignoredInvalidOrSelfEdges, ignoredCommonTerms, broadSourceGroups, broadStructuralHubs,
            evaluatedDirectedPairs, retainedDirectedCandidates, retainedAnchorCandidates, retainedCrossComponentAnchors,
            coverage(all), coverage(isolates), coverage(degreeOne), coverage(outsideLargestComponent),
            componentsWithCrossComponentAnchor, componentCount, componentsWithAnchorPathToLargest, componentCount, elapsedNanos / 1_000_000.0);
    }

    private static String coverage(Coverage coverage) {
        return coverage.withCandidates() + "/" + coverage.withAnchorCandidates() + "/"
            + coverage.withCrossComponentAnchor() + "/" + coverage.withAnchorToLargestComponent()
            + " of " + coverage.entities();
    }
}

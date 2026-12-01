package edu.jhuapl.trinity.data.graph.semantics;

/** Source-extraction families and legacy/system families. Old serialized IDs remain readable. */
public enum GraphPredicateFamily {
    STRUCTURAL,
    FUNCTIONAL_CONTEXTUAL,
    DEPENDENCIES_OUTCOMES,
    // Historic graph-defined families remain deserializable.
    TAXONOMY,
    CLASSIFICATION,
    PART_WHOLE,
    MEMBERSHIP,
    SOURCE_STRUCTURE,
    SOURCE_REFERENCE,
    PROVENANCE,
    DOMAIN_ASSERTION,
    DERIVED_ASSOCIATION,
    UNCLASSIFIED
}

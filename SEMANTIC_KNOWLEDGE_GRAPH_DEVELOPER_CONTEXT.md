# Semantic Knowledge Graph — Developer Context and Implementation Guide

**Project:** Trinity XAI — Java / JavaFX, Hyperdrive and Context Graph 3D  
**Audience:** Human developers and AI coding agents  
**Document status:** Living architectural guide; **canonical ontology design approved November 30, 2026; implementation pending**  
**Scope:** Source-grounded semantic extraction, canonical relationships, evidence, cross-document graph reconciliation, conceptual hierarchy, and 3D interpretation.

> **Read this distinction first:** This document defines an **approved design contract**, not a claim that the 12-predicate catalog, three-family coloring, or hierarchy-driven layout have already been implemented. Inspect the latest authoritative checkout and user-verified runtime behavior before changing code. Mark completed work and its verification status as implementation proceeds.

## 1. Mission and boundaries

Trinity must construct a **single, source-grounded semantic knowledge graph** from heterogeneous document collections, including text, Markdown, PDF-derived content, reports, tables, incident records, and technical specifications. Source documents need not share format, subject matter, or vocabulary.

The graph should answer:

- **What exists?** Entities, types, events, and activities identified in source material.
- **How is it organized?** Source-supported taxonomy, classification, composition, and membership hierarchies.
- **How does it work?** Functional, contextual, dependency, and outcome relationships.
- **Why should an analyst trust it?** Traceable assertions, exact evidence, original source identity, and review status.

Reuse the existing `GraphDirectedCollection`, `GraphNode`, `GraphEdge`, and `GraphRelationship` model. Visualization is an interpretation of that graph, **not** the authoritative data model. Do not substitute algorithmic community hierarchy for source-derived conceptual hierarchy.

### 1.1 The seven conceptual knowledge elements

| Element | Role in the model |
|---|---|
| Entity | Identifiable object, person, organization, system, place, concept, etc.; normally a graph node. |
| Entity Type | Classification or class, stored as metadata or as an explicit class node when relationally useful. |
| Relationship | Directed assertion between entities, typed by a **canonical predicate**. |
| Event / Activity | An occurring or performed entity, usually represented using an `EVENT` node kind and participant relationships. |
| Claim | An assertion about an entity or relationship, including its review state and origin. |
| Evidence | Specific source material supporting or disputing a claim, retained with exact source coordinates. |
| Source | Document, passage, table, or other source record; retained as provenance, not automatically shown as a semantic sphere. |

**These are seven modeling elements, not seven hierarchy levels.** Hierarchical levels come from specific, source-supported directed relationships.

## 2. Approved canonical relationship vocabulary — v1

**Decision (approved November 30, 2026):** New LLM-extracted source facts use **exactly 12 finite, canonical, domain-independent predicates**, organized into **three predicate families of four predicates each**. The number 12 is an explicit usability/visualization choice, not an invitation to create synonyms. New predicates require a reviewed, versioned ontology revision.

Terminology:

- **Predicate:** Precise type and direction of a graph relationship, e.g., `DEPENDS_ON`.
- **Predicate family:** Broader grouping of predicates for interpretation, filtering, and RGB visualization. **A family is metadata, not an edge or a hierarchy.**
- **Relationship:** A particular source/object assertion connecting two graph nodes, with a predicate and evidence.
- **Hierarchy behavior:** A distinct property of selected predicates; it is **not** inferred merely from family membership or display color.

### 2.1 Structural — GREEN (4 predicates)

Defines how entities are classified or structurally organized. **These four predicates are eligible for conceptual hierarchy navigation and layout.**

| Predicate | Subject -> Object meaning | Hierarchy interpretation |
|---|---|---|
| `SUBCLASS_OF` | **Subclass** is a specialized form of **superclass**. | Taxonomy: subclass -> superclass. |
| `INSTANCE_OF` | **Entity instance** belongs to **class/type**. | Classification: instance -> class; not interchangeable with subclassing. |
| `PART_OF` | **Component** is structurally part of **whole**. | Composition: part -> whole. |
| `MEMBER_OF` | **Member** belongs to **group/organization**. | Membership: member -> group. |

### 2.2 Functional & Contextual — BLUE (4 predicates)

Defines use, location, operational responsibility, and participation. These are generally **cross-cutting relationships**, not conceptual hierarchy edges.

| Predicate | Subject -> Object meaning |
|---|---|
| `USES` | **User/actor/system** uses **resource, system, or capability**. |
| `LOCATED_IN` | **Located entity** is at/in **physical or geographic location**. |
| `OPERATED_BY` | **System/process/asset** is operated or managed by **operator**. |
| `PARTICIPATES_IN` | **Participant** participates in **event or activity**. |

### 2.3 Dependencies & Outcomes — RED (4 predicates)

Defines required inputs, produced outputs, effects, and explicit causality. These are generally **cross-cutting relationships**, not conceptual hierarchy edges.

| Predicate | Subject -> Object meaning |
|---|---|
| `DEPENDS_ON` | **Dependent entity** requires **dependency** for the stated function or outcome. |
| `PRODUCES` | **Producer/actor/activity** creates **output or result**. |
| `AFFECTS` | **Influencing entity/event** has a stated impact on **affected entity/event**. |
| `CAUSES` | **Cause** is explicitly said to cause **effect/outcome**. |

**Semantic guardrails:** `DEPENDS_ON` is not automatically `CAUSES`; `AFFECTS` is not necessarily causal; `USES` does not imply ownership, operation, or dependency. `LOCATED_IN` does not become `PART_OF` merely because it sounds like containment. `OPERATED_BY` must not be used to encode ownership without evidence of operation. Avoid loose synonyms that erase these distinctions.

### 2.4 Approved family/color summary

| Family | Default visual identity | Predicates | Count |
|---|---|---|---:|
| **Structural** | **Green** | `SUBCLASS_OF`, `INSTANCE_OF`, `PART_OF`, `MEMBER_OF` | 4 |
| **Functional & Contextual** | **Blue** | `USES`, `LOCATED_IN`, `OPERATED_BY`, `PARTICIPATES_IN` | 4 |
| **Dependencies & Outcomes** | **Red** | `DEPENDS_ON`, `PRODUCES`, `AFFECTS`, `CAUSES` | 4 |
| **Total** | RGB | **12 canonical source-extractable predicates** | **12** |

The three colors are semantic defaults, **not** immutable RGB channel values. Colors should remain adjustable and legible on the chosen 3D background. Exact predicate identity must remain inspectable even when several edges share a family color.

## 3. Extraction rules — fixed ontology, not free-form edge invention

1. The LLM may discover **new entities, aliases, events, classes, and evidence**, but **must not define new predicate IDs**.
2. Provide the **full approved predicate catalog, its meanings, and subject/object roles** to extraction and linking prompts via Trinity's existing externally editable prompt mechanism.
3. Validate each proposed relationship against the fixed extraction allowlist **after parsing and before graph publication**. Do not rely on prompt compliance alone.
4. Normalize ordinary-language expressions and inverse grammar to an approved predicate **only when meaning and direction are justified**. Example: "Ground Segment contains Telemetry Processor" can be represented as `Telemetry Processor PART_OF Ground Segment` when the passage specifically describes structural composition.
5. If a relation cannot be expressed accurately, **do not force it into the nearest predicate**. Record a reviewable omission, proposed surface wording, source locator, and rejection reason. Never use `RELATED_TO` as a catchall.
6. Do not register custom `DOMAIN_ASSERTION` predicates from LLM-extracted statements. Preserve existing graph-specific/custom definitions only for historical/read compatibility or separately authorized non-extraction workflows.
7. Keep `IS_A` out of new extraction: it does not distinguish a class specialization (`SUBCLASS_OF`) from individual classification (`INSTANCE_OF`).
8. Keep evidence review state distinct from extraction acceptance. Source-anchored LLM assertions remain **`UNREVIEWED`** until independently reviewed.

**Example:**

```text
Source statement: "The telemetry processor depends on the satellite link."
Subject:          Telemetry Processor
Predicate:        DEPENDS_ON
Object:           Satellite Link
Family:           Dependencies & Outcomes (Red)
Evidence:         Exact source quote, passage/block identity, UTF-16 offsets
Review status:    UNREVIEWED
```

**Finite vocabulary does not guarantee identical LLM results.** Meaningful comparisons must also record corpus and document revisions, selected model, reasoning effort, prompts/configuration, reconciliation policy, and ontology version. Candidate implementation identifier: `TRINITY_SEMANTIC_PREDICATES_V1`; establish the exact persisted field/constant in the source change, rather than assuming it already exists.

### 3.1 System and provenance relationships are separate

Existing graph predicates such as `CONTAINS`, `MENTIONED_IN`, `DERIVED_FROM`, and `UMAP_FUZZY_ASSOCIATION` serve source structure, provenance, or derived analytical workflows. They are **not members of the 12 source-extractable predicates** and must not be offered as substitutes for source facts. Legacy `IS_A` may remain readable for compatibility.

The rule is **12 for new LLM source-fact extraction**, not "only 12 predicate strings can ever appear in any existing Trinity graph." Avoid breaking imports, existing graph metadata, or rendering of historically defined predicates. Differentiate source-asserted edges from algorithmically derived associations and system provenance.

## 4. Conceptual hierarchies: independent of family coloration

Build navigable hierarchy scopes over the **same underlying graph**; do not flatten them into a single artificial tree.

| Conceptual view | Source predicates | Required interpretation |
|---|---|---|
| Taxonomy | `SUBCLASS_OF` | Class -> superclass relationships. |
| Classification | `INSTANCE_OF`, with relevant `SUBCLASS_OF` | Instances attach to class nodes; class taxonomy can be navigated separately/alongside. |
| Composition | `PART_OF` | Components -> wholes. |
| Membership | `MEMBER_OF` | Members -> groups; preserve multi-parent memberships. |

All four canonical structural predicates use **subject as child/member and object as parent/class**. Respect predicate-specific typing and semantics: an instance is not a subclass; group membership is not automatically transitive; a navigable path does not by itself authorize asserting an additional factual edge. Validate/report cycles or inconsistent typing without silently deleting evidence or reparenting nodes. Preserve multiple parents and overlapping hierarchy membership.

`GraphHierarchyIndex` already indexes separate `(hierarchyScopeId, predicateId)` views. A classification viewer must explicitly compose relevant `INSTANCE_OF` and `SUBCLASS_OF` results rather than merely setting both to one undifferentiated hierarchy type. Current `INSTANCE_OF` metadata/indexing requires review during implementation.

**Critical distinction:** Source-derived hierarchy is established by asserted Structural edges. Relationship-aware or modularity-based **community hierarchy** is computed from topology; it remains useful but must not be shown or serialized as source-factual parentage. Cross-cutting Blue and Red edges stay available as lateral connections and **do not determine structural hierarchy levels**.

## 5. Evidence, claims, and multi-document identity

- Retain original source identity, document revision, passage IDs, exact source quotation, and **UTF-16 source offsets**. Preserve ingestion provenance through normalization and graph building.
- Use stable source-block identifiers (e.g., passage + paragraph/table-row + offsets) to disambiguate repeated quotations **without manufacturing locations**. Verify exact matches against original content.
- Distinguish primary extracted source text from AI-produced descriptions, summarizations, or `RELATIONSHIPS` commentary. Do not promote derivative text to original evidence without its own documented authority.
- Exact quote matching is **necessary but not sufficient** for factual entailment. The quotation must actually support the stated directed relationship.
- Preserve multiple supporting and conflicting claims/evidence; do not silently conflate contradictions or overwrite evidence.
- Reconcile entities across documents using supported identity evidence; **similarity, co-occurrence, and shared type are not identity**. Leave ambiguous possible merges reviewable.
- Treat a cross-document inferred relation as **derived** with traceable antecedent assertion IDs, never as a direct quotation from one source.
- Build one unified `GraphDirectedCollection` for a selected corpus while retaining per-document provenance and incremental merge history.

## 6. Planned 3D Context Graph behavior

The **same graph** must support alternate views without changing what its edges mean:

- **Color by Predicate Family:** three configurable broad RGB categories (Green/Blue/Red). This is the approved high-level visual approach.
- **Color by Predicate:** optionally distinguish all 12 exact types using the viewer's palette. Coloring must never alter the stored predicate or hierarchy membership.
- **Conceptual-hierarchy layout:** select taxonomy, classification, composition, membership, or an explicitly defined combined view. Compute visibly distinct spatial levels from actual directed Structural relationships, preserving multi-parent links and honest orphan/flat regions.
- **Community layouts:** retain topology-based alternatives, including the user-verified **Classic Poincare (4B-A) protected default**. Do not make conceptual hierarchy mode the automatic replacement.
- Preserve hover, selection, node/edge inspection, provenance display, style overrides, current shared-mesh/progressive attachment performance, and camera behavior.

UI controls should remain compact. Reuse the existing Context Graph control surfaces, legend, and predicate/type filtering rather than adding a separate inspector or many new spinners. Family coloration is a visual presentation choice; family membership itself is not evidence of hierarchy.

## 7. Source architecture and implementation touchpoints

Paths are relative to `src/main/java/edu/jhuapl/trinity/` unless otherwise noted. **Reinspect the current checkout** before deciding the patch.

| Component | Responsibility / intended work |
|---|---|
| `data/graph/GraphDirectedCollection.java`, `GraphNode.java`, `GraphEdge.java`, `GraphRelationship.java` | Preserve graph identities and typed directed edge representation. |
| `data/graph/semantics/GraphSemanticCatalog.java` | Enforce versioned, finite **extraction allowlist**, distinct from legacy/custom read compatibility. |
| `data/graph/semantics/GraphPredicateDefinition.java`, `GraphPredicateFamily.java` | Store exact predicate properties and the three approved source-extraction families; audit enum/serialization compatibility before changing older family values. |
| `data/graph/semantics/GraphRelationshipSemantics.java`, `GraphEvidence.java`, `GraphRunProvenance.java` | Predicate/origin, review/provenance, evidence and run metadata. |
| `data/graph/semantics/GraphHierarchyIndex.java`, `GraphHierarchy.java`, `GraphHierarchyKey.java`, `GraphSemanticValidator.java` | Indexed conceptual hierarchies, validation, multi-parent traversal and diagnostics. |
| `data/graph/construction/source/SourceSemanticExtractionEngine.java` | Request windows, response validation, exact evidence anchoring and rejection diagnostics. |
| `data/graph/construction/source/SourceSemanticGraphBuilder.java` | Canonical graph construction; remove automatic arbitrary LLM predicate registration. |
| `data/graph/construction/source/SourceDocumentSnapshot.java`, `SourceSupportedAssertionBuilder.java` | Preserve source identity and source-verified assertions. |
| `data/messages/llm/SourceSemanticExtractionResponse.java`, `SourceSemanticIdentityResponse.java` | Jackson-annotated LLM response contracts. **All LLM DTOs stay in `data.messages.llm`.** |
| `data/messages/llm/Prompts.java`, `ChatCompletionsInput.java` | Existing editable prompt and chat request mechanism. |
| `javafx/components/panes/KnowledgeGraphExtractionPane.java`, `HyperdrivePane.java` | Extraction workspace, progress/cancellation, model settings and graph publication. |
| `javafx/javafx3d/contextgraph/ContextGraph3DPane.java`, `ContextGraphController.java` | Layout selection, rendering, RGB family coloring, interaction and evidence inspection integration. |

**Prompt locations:** external editable templates under `services/` take precedence when present; bundled fallbacks are under `src/main/resources/edu/jhuapl/trinity/prompts/`. Existing template names include `knowledgeGraphExtractionPrompt.txt`, `knowledgeGraphExtractionRecoveryPrompt.txt`, `knowledgeGraphIdentityPrompt.txt`, and `knowledgeGraphLinkingPrompt.txt`. Do not embed editable prompt bodies in Java. Updated external prompt files must take effect for subsequent requests without recompilation.

Retain existing Hyperdrive model selection, reasoning effort, timeout, request batching, authentication/Portkey/API-key integration, cancellation, circular progress indicator, and terminal failure behavior. Do not publish a partial graph after terminal failure.

## 8. Implementation plan and status ledger

**As of November 30, 2026, the ontology/family DESIGN is approved; the source implementation is not yet claimed complete.** Work in small, build-checked deltas, then obtain real JavaFX runtime feedback.

| Milestone | Intent | Status on document creation |
|---|---|---|
| **0 — Audit and contract** | Inspect existing implementation, approve 12 predicates/3 families and hierarchy meanings. | **Design approved; implementation pending** |
| **1 — Predicate discipline, evidence, GUI** | Constrain prompts and validation; reject unapproved extraction predicates; add evidence block addressing; combine **Progress** and **Results** into one scrollable **Progress & Results** tab alongside **Configure**. | **Planned** |
| **2 — Corpus-wide reconciliation** | Unify identities and claims across multiple heterogeneous documents with stable evidence and incremental provenance. | **Planned** |
| **3 — Conceptual hierarchy indexing** | Make taxonomy, classification, composition, membership and polyhierarchy inspectable; integrate `INSTANCE_OF` correctly. | **Planned** |
| **4 — Hierarchy-aware 3D layout** | Add source-driven hierarchy mode and family/predicate coloring without changing the Classic Poincare default. | **Planned** |
| **5 — Comparison and validation** | Compare predicate coverage, evidence rejection, entity reconciliation, hierarchy depths, provenance and topology on real corpora. | **Planned** |

### Known gaps in the November 30 source baseline

The inspected `Trinity-src-GraphExtractionBaseline.zip` uses a **different**, older `GraphPredicateFamily` classification (taxonomy, classification, part-whole, membership, source/provenance, domain assertions, etc.). Its extraction prompt still permits arbitrary verb-based `UPPER_SNAKE_CASE` domain predicates and `SourceSemanticGraphBuilder` can register them as `DOMAIN_ASSERTION`; **that behavior must change** for new source extraction. The source has three workspace tabs (`Configure`, `Progress`, `Results`), not the approved two-tab arrangement. `INSTANCE_OF` exists but is not fully incorporated into classification hierarchy navigation. Existing layout approaches must not be confused with source-derived semantic hierarchy.

Older serialized graph definitions and families may already depend on the old enum; migration must preserve backward compatibility. Do **not** delete historical predicate definitions or blindly remap legacy edge evidence to the new ontology.

## 9. Verification, delivery, and agent checklist

For each accepted implementation delta:

1. Confirm the newest checkout and inspect the affected Java classes, resource paths, event contracts and serialized payloads before modifying them.
2. Verify every **newly extracted** source-fact predicate is one of the 12 approved IDs; all other suggestions are explicitly rejected/reviewable.
3. Verify direction normalization, evidence quotation/offset identity, and provenance for each accepted assertion; report ambiguous/missing quotes separately.
4. Verify hierarchy scopes, true instance/class links, multiple parents, cycles, roots, depths, and lateral edge handling; never fabricate links to improve connectivity.
5. Verify family/predicate colors survive graph loads, updates, filtering, selection, and layout changes; preserve known rendering/camera performance.
6. Distinguish source inspection, Java compilation, and **user-verified JavaFX runtime results**. Do not claim tests or runtime verification that did not occur.
7. Deliver **production-source/resource deltas only**, with matching project paths, `IMPLEMENTATION_NOTES.md`, and `DELETE_FILES.txt` (`NONE` if no deletions). No full-tree overwrite, unrelated config JSON, or unauthorized REST changes.
8. **Do not generate, modify, or include unit tests unless the user explicitly asks.** If separately requested, tests must be offline/deterministic with **no URL literals, HTTP/REST/network requests, gateway details, or credentials**. This requirement takes precedence for this effort over older generic test suggestions in other developer guides.
9. Update this guide's ledger, relevant Context Graph/Hyperdrive guides, and root `AGENTS.md` documentation index when behavior is actually accepted and verified.

## 10. Related repository documentation

- [`AGENTS.md`](AGENTS.md) — project-wide developer/agent entry point and change rules.
- [`CONTEXT_GRAPH_3D_DEVELOPER_CONTEXT.md`](CONTEXT_GRAPH_3D_DEVELOPER_CONTEXT.md) — Context Graph rendering, layouts, controls, and performance baselines.
- [`HYPERDRIVE_DEVELOPER_CONTEXT.md`](HYPERDRIVE_DEVELOPER_CONTEXT.md) — source ingestion, chat/embedding services, request management, and provenance conventions.
- [`HYPERDRIVE_ROADMAP.md`](HYPERDRIVE_ROADMAP.md) — broader Hyperdrive priorities; not a substitute for the semantic graph milestones above.
- [`README.md`](README.md) — product orientation and build entry points.

## 11. Decision and implementation history

| Date | Record | Verification |
|---|---|---|
| **2026-11-30** | Approved **12 canonical source-extractable predicates in three RGB families (four each)**, with Structural predicates reserved for conceptual hierarchy construction and other predicates for cross-cutting semantics. | **User-approved design; not yet implemented** |
| **2026-11-30** | Created this persistent source-repository developer context. | **Documentation only; no code modification/build/runtime validation claimed** |

**Maintenance rule:** Record future ontology revisions explicitly (version, added/removed/renamed predicates, migration behavior), and update milestones only after actual source implementation and reported verification. **Current source and user-observed runtime behavior remain authoritative.**

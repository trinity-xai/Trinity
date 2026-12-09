# Semantic Knowledge Graph — Developer Context and Implementation Guide

**Project:** Trinity XAI — Java / JavaFX, Hyperdrive and Context Graph 3D  
**Audience:** Human developers and AI coding agents  
**Document status:** Living architectural guide; **v2 ontology accepted and user-runtime-verified November 30, 2026; endpoint-completeness follow-up source delta prepared, pending integrated build/runtime verification.**  
**Scope:** Source-grounded semantic extraction, canonical relationships, evidence, cross-document graph reconciliation, conceptual hierarchy, and 3D interpretation.

> **Read this distinction first:** This document defines an **approved design contract**. The initial Milestone 1 changes, quotation-simplification follow-up and v2 catalog were applied and runtime-tested by the user. The endpoint-completeness follow-up is an additional source delta pending integration. Neither RGB family coloring in the 3D viewer nor hierarchy-driven 3D placement is implemented by these updates. Inspect the latest authoritative checkout and user-verified runtime behavior before changing code. Mark completed work and its verification status as implementation proceeds.

## Current extraction milestone status (December 4, 2026)

The Milestone 3.0/3A production-source delta dated December 4, 2026 implements independently selectable optional extraction phases and late identity reconciliation. Integration compilation and user runtime verification are pending. The previously proposed final post-enrichment semantic review (3B) is deferred; the existing optional pre-enrichment semantic review remains unchanged. Refer to `HYPERDRIVE_ROADMAP.md` and the current detailed semantic pipeline references for the newer extraction milestone numbering. Historical milestone numbers below describe the older ontology/visualization design track; they are not the current extraction schedule. The fixed V2 catalog and evidence distinction remain unchanged. Resolved contextual identity discriminators are internal to the source builder; public graph node IDs remain opaque. No visualization or transport changes were made.

**Current extraction verification:** Milestone 3.0 was user-runtime-verified for local-only and local-plus-late configurations; 3A candidate planning, request/response processing, flags and rejection handling executed successfully. Neither controlled example demonstrated an accepted merge or contextual distinction. M3C/M3D source delta prepared; integrated Java 25/JavaFX build, real Jackson serialization round-trip and user runtime verification remain pending.

## 1. Mission and boundaries

Trinity must construct a **single, source-grounded semantic knowledge graph** from heterogeneous document collections, including text, Markdown, PDF-derived content, reports, tables, incident records, and technical specifications. Source documents need not share format, subject matter, or vocabulary.

The graph should answer:

- **What exists?** Entities, types, events, and activities identified in source material.
- **How is it organized?** Source-supported taxonomy, classification, and combined composition/membership hierarchies.
- **How does it work?** Functional, contextual, dependency, and outcome relationships.
- **Why should an analyst trust it?** Document identity, model-reported quotations, and explicit review status.

Reuse the existing `GraphDirectedCollection`, `GraphNode`, `GraphEdge`, and `GraphRelationship` model. Visualization is an interpretation of that graph, **not** the authoritative data model. Do not substitute algorithmic community hierarchy for source-derived conceptual hierarchy.

### 1.1 The seven conceptual knowledge elements

| Element | Role in the model |
|---|---|
| Entity | Identifiable object, person, organization, system, place, concept, etc.; normally a graph node. |
| Entity Type | Classification or class, stored as metadata or as an explicit class node when relationally useful. |
| Relationship | Directed assertion between entities, typed by a **canonical predicate**. |
| Event / Activity | An occurring or performed entity, usually represented using an `EVENT` node kind and participant relationships. |
| Claim | An assertion about an entity or relationship, including its review state and origin. |
| Evidence | LLM-reported supporting excerpt and originating document; exact source offsets are **not** asserted for unverified quotes. |
| Source | Document, passage, table, or other source record; retained as provenance, not automatically shown as a semantic sphere. |

**These are seven modeling elements, not seven hierarchy levels.** Hierarchical levels come from specific, source-supported directed relationships.

## 2. Approved canonical relationship vocabulary — v2

**Revised decision (approved November 30, 2026):** New LLM-extracted source facts use **exactly 12 finite, canonical, domain-independent predicates**, in **three RGB predicate families of four each**. This v2 replaces the experimental v1 catalog: `MEMBER_OF` is consolidated into `PART_OF`, `CONNECTED_TO` is introduced, and `LOCATED_IN` moves from Blue to Green with expanded logical-location meaning. No v1 migration/read compatibility is required for the experimental extracted graphs; existing unrelated graph workflows must not be disrupted. The number 12 is a deliberate usability choice; further revisions require explicit review and a new version.

Terminology:

- **Predicate:** Precise type and direction of a graph relationship, e.g., `DEPENDS_ON`.
- **Predicate family:** Broader grouping of predicates for interpretation, filtering, and RGB visualization. **A family is metadata, not an edge or a hierarchy.**
- **Relationship:** A particular source/object assertion connecting two graph nodes, with a predicate and evidence.
- **Hierarchy behavior:** A distinct property of selected predicates; it is **not** inferred merely from family membership or display color.

### 2.1 Structural — GREEN (4 predicates)

Describes classification, structural inclusion, and physical/logical placement. **Family membership determines broad color, not hierarchy participation.** Only the three predicates specifically marked hierarchical below establish conceptual levels.

| Predicate | Subject -> Object meaning | Hierarchy interpretation |
|---|---|---|
| `SUBCLASS_OF` | **Subclass** is a specialized form of **superclass**. | Taxonomy: subclass -> superclass. |
| `INSTANCE_OF` | **Entity instance** belongs to **class/type**. | Classification: instance -> class; not interchangeable with subclassing. |
| `PART_OF` | **Component/constituent/member** belongs to **whole, group, organization, or network**. | Combined composition/membership: part/member -> whole/group. |
| `LOCATED_IN` | **Entity** is in a **physical, geographic, or logical place/environment** (including a cyber network). | **No automatic hierarchy**: placement is not composition. |

### 2.2 Functional & Contextual — BLUE (4 predicates)

Describes use, operational responsibility, event participation, and explicit physical/logical connections. These are **cross-cutting relationships**, not conceptual hierarchy edges.

| Predicate | Subject -> Object meaning |
|---|---|
| `USES` | **User/actor/system** uses **resource, system, or capability**. |
| `OPERATED_BY` | **System/process/asset** is operated or managed by **operator**. |
| `PARTICIPATES_IN` | **Participant** participates in **event or activity**. |
| `CONNECTED_TO` | **Network node or network** has an explicitly described **physical or logical connection** with another node/network. **Symmetric; not hierarchical.** |

### 2.3 Dependencies & Outcomes — RED (4 predicates)

Defines required inputs, produced outputs, effects, and explicit causality. These are generally **cross-cutting relationships**, not conceptual hierarchy edges.

| Predicate | Subject -> Object meaning |
|---|---|
| `DEPENDS_ON` | **Dependent entity** requires **dependency** for the stated function or outcome. |
| `PRODUCES` | **Producer/actor/activity** creates **output or result**. |
| `AFFECTS` | **Influencing entity/event** has a stated impact on **affected entity/event**. |
| `CAUSES` | **Cause** is explicitly said to cause **effect/outcome**. |

**Semantic guardrails:** `PART_OF` combines explicit composition and membership, including node-to-network and organizational membership; do not infer membership solely from location. `LOCATED_IN` describes physical/geographic/logical placement and **never creates hierarchy levels automatically**. `CONNECTED_TO` applies to node↔node and network↔network (and explicitly described node↔network connections); it is symmetric and must not be inferred merely from shared network membership or subnet placement. `DEPENDS_ON` is not automatically `CAUSES`; `AFFECTS` is not necessarily causal; `USES` does not imply ownership, operation, or dependency. `OPERATED_BY` must not be used to encode ownership without evidence of operation.

### 2.4 Approved family/color summary

| Family | Default visual identity | Predicates | Count |
|---|---|---|---:|
| **Structural** | **Green** | `SUBCLASS_OF`, `INSTANCE_OF`, `PART_OF`, `LOCATED_IN` | 4 |
| **Functional & Contextual** | **Blue** | `USES`, `OPERATED_BY`, `PARTICIPATES_IN`, `CONNECTED_TO` | 4 |
| **Dependencies & Outcomes** | **Red** | `DEPENDS_ON`, `PRODUCES`, `AFFECTS`, `CAUSES` | 4 |
| **Total** | RGB | **12 canonical source-extractable predicates** | **12** |

The three colors are semantic defaults, **not** immutable RGB channel values. Colors should remain adjustable and legible on the chosen 3D background. Exact predicate identity must remain inspectable even when several edges share a family color.

**Network examples (illustrative, not automatically inferred):**

| Statement / relationship | Canonical predicate | Meaning |
|---|---|---|
| A router belongs to an office LAN. | `Router PART_OF Office LAN` | Explicit network membership. |
| A workstation resides in a subnet. | `Workstation LOCATED_IN Subnet` | Logical placement; not proof of direct adjacency. |
| Router A has a physical link to Switch B. | `Router A CONNECTED_TO Switch B` | Symmetric device connectivity. |
| Office LAN is linked to Satellite WAN. | `Office LAN CONNECTED_TO Satellite WAN` | Symmetric network-to-network connectivity. |

`GraphDirectedCollection` continues to store a `GraphEdge` with subject and object endpoint identities. `CONNECTED_TO` sets `GraphPredicateDefinition.symmetric=true`: do not create an automatic reverse assertion. Connection media, interface, directionality of traffic, bandwidth and other properties can be modeled as evidence/attributes where supported; **connectivity itself does not establish data-flow direction**.

## 3. Extraction rules — fixed ontology, not free-form edge invention

1. The LLM may discover **new entities, aliases, events, classes, and evidence**, but **must not define new predicate IDs**.
2. Provide the **full approved predicate catalog, its meanings, and subject/object roles** to extraction and linking prompts via Trinity's existing externally editable prompt mechanism.
3. Validate each proposed relationship against the fixed extraction allowlist **after parsing and before graph publication**. Do not rely on prompt compliance alone.
4. Normalize ordinary-language expressions and inverse grammar to an approved predicate **only when meaning and direction are justified**. Example: "Ground Segment contains Telemetry Processor" can be represented as `Telemetry Processor PART_OF Ground Segment` when the passage describes composition; explicit membership in a network or organization also maps to `PART_OF`. Direct device/network links map to `CONNECTED_TO`, not to `USES` or `DEPENDS_ON`.
5. If a relation cannot be expressed accurately, **do not force it into the nearest predicate**. Record a reviewable omission, proposed surface wording, source locator, and rejection reason. Never use `RELATED_TO` as a catchall.
6. Do not register custom `DOMAIN_ASSERTION` predicates from LLM-extracted statements. Preserve existing graph-specific/custom definitions only for historical/read compatibility or separately authorized non-extraction workflows.
7. Keep `IS_A` out of new extraction: it does not distinguish a class specialization (`SUBCLASS_OF`) from individual classification (`INSTANCE_OF`).
8. Keep evidence review state distinct from extraction acceptance. Model-extracted assertions remain **`UNREVIEWED`** until independently reviewed.

**Example:**

```text
Source statement: "The telemetry processor depends on the satellite link."
Subject:          Telemetry Processor
Predicate:        DEPENDS_ON
Object:           Satellite Link
Family:           Dependencies & Outcomes (Red)
Evidence:         Model-reported quotation and known originating document (no verified text offsets)
Review status:    UNREVIEWED
```

**Finite vocabulary does not guarantee identical LLM results.** Meaningful comparisons must also record corpus and document revisions, selected model, reasoning effort, prompts/configuration, reconciliation policy, and ontology version. The revised source catalog uses `GraphSemanticCatalog.EXTRACTION_CATALOG_VERSION = TRINITY_SEMANTIC_PREDICATES_V2` and records it in run provenance. The user verified the preceding v1 single-document extraction workflow (68 entities, 54 claims, zero contract rejections); this does **not** verify the newly revised v2 catalog.

### 3.1 System and provenance relationships are separate

Existing graph predicates such as `CONTAINS`, `MENTIONED_IN`, `DERIVED_FROM`, and `UMAP_FUZZY_ASSOCIATION` serve source structure, provenance, or derived analytical workflows. They are **not members of the 12 source-extractable predicates** and must not be offered as substitutes for source facts. `IS_A` is not permitted for new source extraction. The experimental `MEMBER_OF` is **not** a v2 extraction predicate; its meaning is subsumed by `PART_OF`.

The rule is **12 for new LLM source-fact extraction**, not "only 12 predicate strings can appear in Trinity graph workflows." This v2 delta does not migrate or preserve prior experimental v1 extracted graphs; regenerate those runs. Preserve unrelated system-derived relationships and distinguish them from source-asserted edges.

## 4. Conceptual hierarchies: independent of family coloration

Build navigable hierarchy scopes over the **same underlying graph**; do not flatten them into a single artificial tree.

| Conceptual view | Source predicates | Required interpretation |
|---|---|---|
| Taxonomy | `SUBCLASS_OF` | Class -> superclass relationships. |
| Classification | `INSTANCE_OF`, with relevant `SUBCLASS_OF` | Instances attach to class nodes; class taxonomy can be navigated separately/alongside. |
| Composition and membership | `PART_OF` | Components/members -> wholes/groups/networks; preserve multi-parent membership. |
| Physical/logical placement | `LOCATED_IN` | **Not a hierarchy**; green family coloration does not define a parent level. |

The **three hierarchy predicates** use subject-as-child/member and object-as-parent/class orientation. `LOCATED_IN` also belongs to the green Structural family but has `hierarchy=false`: it must not automatically contribute levels. Respect typing distinctions (instance vs subclass, composition vs placement). Neither membership nor connection should be assumed transitive; a navigable path does not authorize additional source-factual edges. Report cycles and contradictory typing without silently reparenting nodes. Preserve multiple parents.

`GraphHierarchyIndex` already indexes separate `(hierarchyScopeId, predicateId)` views. A classification viewer must explicitly compose relevant `INSTANCE_OF` and `SUBCLASS_OF` results rather than merely setting both to one undifferentiated hierarchy type. In the Milestone 1 source delta `INSTANCE_OF` is marked hierarchy-eligible and indexed in a separate classification scope; a composite taxonomy+classification traversal remains Milestone 3 work.

**Critical distinction:** Source-derived hierarchy is established by asserted **hierarchy-enabled predicates** (`SUBCLASS_OF`, `INSTANCE_OF`, `PART_OF`), not every Structural-colored edge. Relationship-aware or modularity-based **community hierarchy** is computed from topology; it remains useful but must not be shown or serialized as source-factual parentage. Cross-cutting Blue and Red edges stay available as lateral connections and **do not determine structural hierarchy levels**.

## 5. Simplified evidence contract (approved November 30, 2026)

**Accepted change, implemented in the follow-up quote-simplification delta:**

1. Trinity already owns the source document and extraction windows it sent to the model. It does **not** need to find the model's quotation in the document again to accept an ordinary extracted entity or relationship.
2. The model returns entities, directed canonical predicates, and short supporting quotations. Trinity retains the reported quotation with the original document identity and revision.
3. **Do not reject ordinary entity or relationship records because a quotation does not match source text, spans blocks, is duplicated, or omits `blockId`/`windowId`.** Invalid JSON, invalid entity names, unknown predicates, and incompatible JSON field types still warrant rejection. Unrecognized or absent *textual* entity kinds should be reconciled from a uniquely matching known entity where possible; otherwise retain the entity with coarse kind `OTHER` for review, not discard its valid relationship.
4. A reported quotation is **not certified as verbatim source text**. Store `extractionMethod=LLM_REPORTED_QUOTE_UNVERIFIED`, keep `UNREVIEWED`, and **leave exact offsets/page/source-block IDs unset**. The associated passage ID is the extraction window's anchor, not a verified text location.
5. Do not claim evidence spans or source-verified quotations in the GUI, terminal messages, or developer documentation. Counts are reported evidence records and LLM-extracted claims.
6. **Keep conservative alias merging distinct:** identity reconciliation still source-validates explicit alias evidence because merging two entities has structural consequences. The simplified policy applies to ordinary entity/relationship extraction; revisiting alias verification belongs to the corpus-reconciliation milestone.
7. Preserve conflicting/unreviewed statements, document revision, model and catalog provenance. The finite predicate catalog still forbids arbitrary edge predicates.
8. Do not infer additional cross-document assertions as direct source facts. Derived relationships require separate provenance and explicit review design.

The exact source text remains the original imported document. Evidence display presents the quotation **reported by the model**; it is intended as context for analyst inspection, not a proof of factual correctness.

## 6. Planned 3D Context Graph behavior

The **same graph** must support alternate views without changing what its edges mean:

- **Color by Predicate Family:** three configurable broad RGB categories (Green/Blue/Red). This is the approved high-level visual approach.
- **Color by Predicate:** optionally distinguish all 12 exact types using the viewer's palette. Coloring must never alter the stored predicate or hierarchy membership.
- **Conceptual-hierarchy layout:** select taxonomy, classification, combined composition/membership, or an explicitly defined combined view. Compute visibly distinct spatial levels from actual hierarchy-enabled predicates (`SUBCLASS_OF`, `INSTANCE_OF`, `PART_OF`), preserving multi-parent links and honest orphan/flat regions; show `LOCATED_IN` laterally.
- **Community layouts:** retain topology-based alternatives, including the user-verified **Classic Poincare (4B-A) protected default**. Do not make conceptual hierarchy mode the automatic replacement.
- Preserve hover, selection, node/edge inspection, provenance display, style overrides, current shared-mesh/progressive attachment performance, and camera behavior.

UI controls should remain compact. Reuse the existing Context Graph control surfaces, legend, and predicate/type filtering rather than adding a separate inspector or many new spinners. Family coloration is a visual presentation choice; family membership itself is not evidence of hierarchy.

## 7. Source architecture and implementation touchpoints

Paths are relative to `src/main/java/edu/jhuapl/trinity/` unless otherwise noted. **Reinspect the current checkout** before deciding the patch.

| Component | Responsibility / intended work |
|---|---|
| `data/graph/GraphDirectedCollection.java`, `GraphNode.java`, `GraphEdge.java`, `GraphRelationship.java` | Preserve graph identities and typed directed edge representation. |
| `data/graph/semantics/GraphSemanticCatalog.java` | Enforce versioned, finite **extraction allowlist**, distinct from legacy/custom read compatibility. |
| `data/graph/semantics/GraphPredicateDefinition.java`, `GraphPredicateFamily.java` | Store exact predicate properties and the three approved source-extraction families; use `GraphPredicateDefinition.symmetric` for `CONNECTED_TO`; family and hierarchy metadata are separate. |
| `data/graph/semantics/GraphRelationshipSemantics.java`, `GraphEvidence.java`, `GraphRunProvenance.java` | Predicate/origin, review/provenance, evidence and run metadata. |
| `data/graph/semantics/GraphHierarchyIndex.java`, `GraphHierarchy.java`, `GraphHierarchyKey.java`, `GraphSemanticValidator.java` | Indexed conceptual hierarchies, validation, multi-parent traversal and diagnostics. |
| `data/graph/construction/source/SourceSemanticExtractionEngine.java` | Request windows, response and canonical predicate validation, LLM-reported quotations, and diagnostic counts. Exact quote anchoring remains only for conservative alias verification. |
| `data/graph/construction/source/SourceSemanticGraphBuilder.java` | Canonical graph construction; remove automatic arbitrary LLM predicate registration. |
| `data/graph/construction/source/SourceDocumentSnapshot.java`, `SourceSupportedAssertionBuilder.java` | Preserve source identity and source-verified assertions. |
| `data/messages/llm/SourceSemanticExtractionResponse.java`, `SourceSemanticIdentityResponse.java` | Jackson-annotated LLM response contracts. **All LLM DTOs stay in `data.messages.llm`.** |
| `data/messages/llm/Prompts.java`, `ChatCompletionsInput.java` | Existing editable prompt and chat request mechanism. |
| `javafx/components/panes/KnowledgeGraphExtractionPane.java`, `HyperdrivePane.java` | Extraction workspace, progress/cancellation, model settings and graph publication. |
| `javafx/javafx3d/contextgraph/ContextGraph3DPane.java`, `ContextGraphController.java` | Layout selection, rendering, RGB family coloring, interaction and evidence inspection integration. |

**Prompt locations:** external editable templates under `services/` take precedence when present; bundled fallbacks are under `src/main/resources/edu/jhuapl/trinity/prompts/`. Existing template names include `knowledgeGraphExtractionPrompt.txt`, `knowledgeGraphExtractionRecoveryPrompt.txt`, `knowledgeGraphIdentityPrompt.txt`, and `knowledgeGraphLinkingPrompt.txt`. Do not embed editable prompt bodies in Java. Updated external prompt files must take effect for subsequent requests without recompilation.

Retain existing Hyperdrive model selection, reasoning effort, timeout, request batching, authentication/Portkey/API-key integration, cancellation, circular progress indicator, and terminal failure behavior. Do not publish a partial graph after terminal failure.

## 8. Implementation plan and status ledger

**As of November 30, 2026, the user verified v1 single-document extraction (68 entities, 54 claims, 9 structural edges) and v2 single-document extraction at low reasoning (71 entities, 60 claims, 13 hierarchy edges, 6 `CONNECTED_TO` relationships, 2 rejected link endpoints). A second v2 run with reasoning disabled was substantially less connected (75 entities, 41 claims, 28 isolated entities and 15 rejections, including 11 invalid endpoint kinds). The endpoint-completeness delta was subsequently user-run on the same document: 105 entities, 87 claims, 40 new document-wide identities, 10 recovered endpoints and zero rejected records, but zero `INSTANCE_OF` and a smaller largest component than hoped. The follow-up classification/identity/export delta described below is not yet runtime-verified.** Preserve this distinction in future development updates.

| Milestone | Intent | Status on document creation |
|---|---|---|
| **0 — Audit and contract** | Inspect existing implementation, approve v2 12 predicates/3 families, network semantics and hierarchy meanings. | **Design and source audit completed** |
| **1 — Predicate discipline, evidence, GUI** | Constrain prompts and validation; reject unapproved extraction predicates; retain model-reported quotations without mandatory quote matching (follow-up delta supersedes block addressing); combine **Progress** and **Results** into one scrollable **Progress & Results** tab alongside **Configure**. | **v1, v2, and endpoint-reconciliation single-document runs user-verified; classification/identity/export follow-up pending build/runtime verification** |
| **2 — Corpus-wide reconciliation** | Unify identities and claims across multiple heterogeneous documents with stable evidence and incremental provenance. | **Planned; in-document endpoint completeness is a prerequisite, not completion of corpus reconciliation** |
| **3 — Conceptual hierarchy indexing** | Make taxonomy, classification, combined composition/membership and polyhierarchy inspectable; integrate `INSTANCE_OF` correctly. | **Planned** |
| **4 — Hierarchy-aware 3D layout** | Add source-driven hierarchy mode and family/predicate coloring without changing the Classic Poincare default. | **Planned** |
| **5 — Comparison and validation** | Compare predicate coverage, extraction contract rejection, entity reconciliation, hierarchy depths, provenance and topology on real corpora. | **Planned** |

### Known gaps in the November 30 source baseline

Historical context: the initial `Trinity-src-GraphExtractionBaseline.zip` predates the v1 Milestone 1 implementation. That historical tree admitted dynamically registered `DOMAIN_ASSERTION` predicates, had three extraction workspace tabs and lacked classification hierarchy indexing. The applied v1 delta replaced those behaviors. Always use the most recent checkout plus applied deltas; do not revert to that baseline. Current layout approaches still must not be confused with source-derived semantic hierarchy.

Compatibility decision (November 30): previous experimental v1 **extracted** graphs need not remain loadable under v2; regenerate them rather than silently relabeling old assertions. Do not break unrelated non-extraction system graphs or silently rewrite their source evidence.

## 9. Verification, delivery, and agent checklist

For each accepted implementation delta:

1. Confirm the newest checkout and inspect the affected Java classes, resource paths, event contracts and serialized payloads before modifying them.
2. Verify every **newly extracted** source-fact predicate is one of the 12 approved IDs; all other suggestions are explicitly rejected/reviewable.
3. Verify canonical predicate direction and document provenance for each accepted assertion; do not invent quotation offsets or reject ordinary extracted records based on text matching.
4. Verify hierarchy scopes, true instance/class links, combined composition/membership, multiple parents, cycles, roots, depths, green-but-nonhierarchical `LOCATED_IN`, and symmetric lateral `CONNECTED_TO`; never fabricate links to improve connectivity.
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
| **2026-11-30** | Approved initial 12-predicate v1 catalog and three RGB families; initial source delta implemented and subsequently validated by user in single-document diagnostic and full extraction. | **v1 runtime verified; ontology later superseded** |
| **2026-11-30** | Approved **v2**: remove `MEMBER_OF` (fold into `PART_OF`), add symmetric `CONNECTED_TO`, place expanded physical/logical `LOCATED_IN` in Structural but not in hierarchy indexing. Keep the 4/4/4 RGB balance. | **Approved and user-runtime-verified on single document** |
| **2026-11-30** | Created this persistent source-repository developer context. | **Documentation only; no code modification/build/runtime validation claimed** |

**Maintenance rule:** Record future ontology revisions explicitly (version, added/removed/renamed predicates, migration behavior), and update milestones only after actual source implementation and reported verification. **Current source and user-observed runtime behavior remain authoritative.**

### November 30, 2026 — Milestone 1 source delta candidate

The original Milestone 1 delta introduced an allowlisted 12-predicate v1 catalog; three new families while retaining historic enum values; strict rejection of out-of-catalog LLM predicates; run catalog-version metadata; optional source-block IDs with exact quote validation; dedicated structural hierarchy scopes; two-tab extraction workspace; externally editable bundled and `services/` prompts. **The later quote-simplification delta supersedes exact quote and block validation for ordinary extracted entities and relationships.** The user subsequently verified a successful diagnostic and full-document extraction using those v1 changes. The source ZIP contained only `src/`, so this assistant did not run a complete Maven build. No unit tests were created. RGB family-color rendering and hierarchy-aware 3D layout remain future milestones.

### Follow-up implementation: simplified quotations (November 30, 2026)

- Normal entity and relationship extraction no longer performs exact/whitespace quote matching or source block lookups.
- Reported quotations are retained without invented offsets or page numbers; no quote-based record rejection.
- The finite 12-predicate/3-family contract, cancellation and two-tab Progress & Results UI remain unchanged.
- Existing explicit alias merging retains its independent conservative evidence checks.
- **Verification:** source delta prepared, JavaFX/runtime and integrated build require checkout verification.

### November 30, 2026 — v2 network-aware predicate revision

- **Approved:** keep exactly 12 source-extractable predicates, split evenly across Structural/Green (`SUBCLASS_OF`, `INSTANCE_OF`, `PART_OF`, `LOCATED_IN`), Functional & Contextual/Blue (`USES`, `OPERATED_BY`, `PARTICIPATES_IN`, `CONNECTED_TO`), and Dependencies & Outcomes/Red (`DEPENDS_ON`, `PRODUCES`, `AFFECTS`, `CAUSES`).
- **Network coverage:** `PART_OF` handles explicit device/network membership or organizational membership; `LOCATED_IN` handles physical/geographic/logical placement; `CONNECTED_TO` handles direct physical/logical links between nodes or networks. Co-membership alone does not imply a link.
- **Indexing:** `LOCATED_IN` is green but nonhierarchical. `PART_OF` remains hierarchy-enabled; the extracted hierarchy scope is `extracted-structure:<documentId>`. `CONNECTED_TO` is symmetric and nonhierarchical.
- **Versioning:** use `TRINITY_SEMANTIC_PREDICATES_V2` in new extraction runs. The user does not require preserving the experimental v1 graph format; prior v1 graphs should be regenerated.
- **Implementation status:** source delta applied and user completed multiple v2 extractions. RGB-based **edge rendering** and semantic hierarchy-driven **3D layout** remain later work.


### November 30, 2026 — Entity completeness and relationship-endpoint reconciliation (source delta)

**Problem observed:** document-wide relationship discovery rejected source-named endpoints absent from an earlier bounded catalog; reasoning `none` produced eleven `relation: invalid endpoint kind` rejections. The catalog had been incorrectly treated as an exclusive whitelist, although later LLM passes can legitimately discover new entities.

**Approved design and source implementation:**

1. Retain joint entity and relationship extraction. Prompts should explicitly include **every relationship endpoint** in the `entities[]` response, using consistent name and kind, including physical devices, networks, groups, locations and activities. The model can introduce source-supported entities during document-wide linking.
2. The earlier entity catalog is context for entity reuse, **not an exclusive admission whitelist**. In the relationship pass, accept canonical-predicate claims with valid endpoint names even when an endpoint is new. Create new graph entities with LLM-reported evidence and the known document/window context. Do not force new entities onto an unrelated existing identity.
3. Resolve absent/invalid textual endpoint kinds using only an **unambiguous exact normalized entity name** with one previously known kind. If no unique kind exists, use the existing coarse `OTHER` kind and mark such nodes for review. Do not fabricate exact kinds or merge endpoints simply because their model/product names resemble one another.
4. If a later occurrence supplies a single unambiguous specific kind for an earlier `OTHER` entity with the exact normalized name, upgrade that `OTHER` occurrence. If two distinct explicit kinds exist, leave them separate and report the conflict. Model identity remains `document + canonical name + kind` until the full corpus-reconciliation design is implemented.
5. Accept the relationship's reported quotation as contextual evidence. Do **not** reintroduce exact quote matching or inferred character offsets. Accept only the 12 v2 canonical predicates; no custom LLM predicate registration.
6. Preserve verified explicit alias-merging rules; candidate aliases without sufficient evidence remain separate. Do not create new model-service requests, custom repository layers, UI panes, or unit tests as a shortcut.
7. Expose counts of relationship-discovered entity candidates, newly introduced document-wide entities, inferred/unresolved/upgraded kinds, and conflicting explicit kinds in the existing **Progress & Results** tab and run provenance. These metrics report recovery actions, **not guaranteed factual correctness or source validation**.

**Status:** This is a production source/resource/documentation delta prepared against the latest supplied complete source ZIP with Milestone 1, simplified quotations and network catalog V2 overlays. Java source syntax was parsed successfully. Full Maven compilation and user JavaFX/LLM runtime remain **unverified**. The workflow continues to produce one graph only on successful completion; conceptual hierarchy placement and RGB rendering remain future work.

**Runtime review:** repeat the same document with reasoning `low`, inspect recovered entity counts, remaining `OTHER` entities, kind conflicts, accepted linking relationships and the actual identities behind `CONNECTED_TO`/`PART_OF`/`INSTANCE_OF`. Do not use higher node or edge counts alone as proof of improved graph accuracy.


### November 30, 2026 — Classification, identity hygiene, and Graph JSON export follow-up

**Status: Source delta prepared; full Maven build and JavaFX/runtime verification pending.** This update addresses findings in the user-reported endpoint-completeness run (105 nodes, 87 claims, 40 new document-wide identities, 0 rejected records, 0 `INSTANCE_OF` relationships). No changes were made to the V2 12-predicate catalog or its three RGB families.

- **Classification semantics:** All accepted `INSTANCE_OF` relationships point to a `CLASS` node; both endpoints of `SUBCLASS_OF` are `CLASS`. The extraction engine corrects inconsistent LLM-reported endpoint kinds, conservatively promotes mentions of names used exclusively as class endpoints when they have no separate individual role, and preserves specific conflicting entity kinds for analyst review. The graph builder also enforces class-endpoint kinds when called independently of the extraction engine. **This does not create missing classification relationships**; if the model never emits them, counts legitimately remain zero.
- **Entity identity:** Name identity is still document-local with kind and normalized spelling. Compatible typographic variants (curly vs straight quotes, exterior quotation marks, whitespace) normalize to the same key; all observed spellings are retained in each node's `observedNames` metadata. Identical labels with different explicit kinds are **not silently merged**; they remain separate, marked `identityKindReviewRecommended`, and counted as `identityNamesWithConflictingKinds` in run provenance. Repeated device model names and organizational abbreviations are not treated as equivalent without evidence.
- **Prompts:** The external extraction, recovery, and linking prompts (and matching bundled fallbacks) now emphasize `INSTANCE_OF` versus `PART_OF`, class endpoint kinds, consistent entity names, and no fabricated taxonomies.
- **Diagnostics:** The existing Progress & Results summary reports `classificationEndpointKindsNormalized`, `identityNamesWithConflictingKinds`, and `identityFormattingVariantGroups` from run provenance. Do not interpret corrected kind labels as proof that an LLM claim is accurate.
- **Graph export GUI:** The existing Context Graph 3D right-click menu now includes **Export Graph JSON...**, enabled only when a graph is loaded. A native JavaFX save chooser selects the destination, and a background `Task` uses existing `GraphDirectedCollectionFile.writeContent()`. Success/failure is reported through the existing `CommandTerminalEvent` system. The exported file is the loaded `GraphDirectedCollection` (nodes, edges, graph semantics, source evidence, run provenance), **not** rendered 3D geometry or camera/layout state. This works independently of how the graph was loaded. The existing graph-file detector also recognizes the serializer's `"type"` field (while retaining the historical `"messageType"` check), allowing exported JSON files to pass the normal import type check.
- **Safeguards:** Preserve cancellation, source document identity, reported quotes (without invented offsets), the V2 catalog, model/transport settings, Classic Poincare layout and scene graph performance. No extra GUI pane, no network request, no unit tests or configuration JSON.

**Runtime acceptance checklist:** Re-run `concepcia_english.md` with previous window settings and `low` reasoning; inspect any `INSTANCE_OF` edges and `CLASS` node counts without requiring a nonzero taxonomy. Check formatting identity variants and kind conflicts, and confirm no distinct devices merge from shared model names. Open the resulting Context Graph and right-click → **Export Graph JSON...**; verify `.json` can be loaded by existing Trinity graph import, including `GraphEvidence` and provenance. Cancel the chooser and verify no file is created. Verify export disabled for an empty graph and no UI freeze for representative graph size.

## November 30, 2026 — Semantic Review and Enrichment Follow-up

**Implementation status:** Production source delta prepared; Java syntax checked, full JDK 25/JavaFX integration build and live Qwen runtime require confirmation in the user's checkout. This delta builds on the last Document Linking Response Contract fix (which the user subsequently verified by extracting 97 entities and 77 claims with 17 classifications).

The full pipeline is now:

1. Local entity+relationship extraction per source window.
2. Conservative source-checked explicit-alias pass when multiple source windows and Document-wide Analysis is enabled.
3. Document-wide linking per two windows, allowing source-supported endpoint entities.
4. **Semantic review** per two windows: IDs `c1`... are assigned to current claims. Return bounded `actions[]` (at most 40): `REMOVE`, `CORRECT`, `FLAG` and `MERGE_ENTITY`. The first two actions may edit claims only by existing stable claim IDs. Corrected endpoints must already be known identities and use the 12 finite canonical predicates; identity merge suggestions are **recorded but NOT automatically applied**. Removed claims and corrected claims are retained in `runProvenance.parameters.semanticReviewAudit`, including LLM rationale and the original reported quote. All remaining claims remain UNREVIEWED, never machine-certified as true.
5. **Hierarchy and semantic enrichment:** bounded windows are re-read with a compact graph catalog; the model may add missing source-supported `PART_OF`, `INSTANCE_OF`, `SUBCLASS_OF` and other approved relations, including `EVENT` projects and their planned `PRODUCES` deliverables when the original source supports them. Existing exact edge duplicates consolidate deterministically while retaining their distinct evidence IDs. Source window context is bounded to 52,000 characters per enrichment request, with additional batches if necessary; no window is silently dropped.
6. Kind reconciliation and class normalization, typed graph build, strict semantic validation, and single successful publication. Any malformed required stage or cancellation aborts publication.

The 3-window example is expected to make **9 requests**, not 6: three local, one alias, two linking, two review, one enrichment. Review/enrichment are enabled by the existing Document-wide Analysis selection (without adding more GUI controls). `KnowledgeGraphExtractionConfig` now carries additional booleans and retains its original 5- and 6-argument constructors.

New editable prompts: `services/knowledgeGraphReviewPrompt.txt` and `services/knowledgeGraphEnrichmentPrompt.txt`, with matching bundled fallbacks under `src/main/resources/edu/jhuapl/trinity/prompts/`. The existing linking prompt additionally cautions against creating cross-section location edges and treating pre-generated RELATIONSHIPS notes as primary source. All Jackson-annotated new LLM response DTOs remain in `edu.jhuapl.trinity.data.messages.llm`.

New diagnostic counters include review requests, review corrections, removed claims, flags, review-only merge suggestions, review claims omitted due to the 100-claim prompt cap, enrichment requests and candidates, and consolidated duplicate edges. Review change audit and counters appear in graph run provenance.

**Security/provenance:** the original source is supplied as untrusted data; no citation offset matching is reintroduced. Review and enrichment model output is not human verification. Automatically applied model corrections/removals can still be wrong; review the exported audit and source context. Identity merges are deliberately review-only. No new graph predicate, new JavaFX viewer controls, tests, test URLs, JSON config or external service calls were added.

**Outstanding runtime checks:** compile under current JDK 25 project and installed dependencies; verify response JSON for both new prompts at reasoning `low`, stage request counts, evidence preservation/deduplication, audit serialization and export/reimport. RGB rendering and source-derived hierarchy 3D layout are separate milestones.


---

## December 1, 2026 - Extraction count targets and Hyperdrive Text actions

- Entity and relationship count settings are **LLM output targets**, not hard response-validity limits. `KnowledgeGraphExtractionConfig` accepts 1..500 targets and defaults to 40/40; `KnowledgeGraphExtractionPane` names them "Target entities/relationships per request".
- `SourceSemanticExtractionEngine.parseBatch` accepts complete valid responses above the configured targets up to independent safety ceilings of 2,000 entity records and 2,000 relation records. Never truncate otherwise valid records just to fit the configured target. Existing canonical V2 predicate and identity validation still apply. Identity alias and review action arrays similarly have safety ceilings distinct from their existing 40-record prompt targets.
- Historical diagnostic implementation note (superseded): structured aggregate counts remain useful, but automatic snapshot creation and raw prompt/response tracing are prohibited. Current diagnostics must use sanitized logs, GUI or in-memory counters only, without unauthorized filesystem persistence. Follow `AGENTS.md`.
- Hyperdrive -> Text replaces the five bottom-row action buttons with a single `Text Actions` JavaFX MenuButton containing the same five action labels and handlers. The existing right-click menu, 3D graph workflow, and external prompt resources remain unchanged.
- Full Java/JavaFX runtime and Java 25 compile validation is pending in Trinity's actual build environment. No unit tests were generated.


## Existing graph refinement and phase checkpoints (Milestones 3C/3D)

Three input paths share the existing extraction engine, managed chat responder, selected phase switches and deterministic final graph builder:

| Input | Local extraction | Remaining processing |
|---|---|---|
| New source | Required | Existing five optional phases in their established order |
| Exported pre-late V2 source graph + matching source | Skipped | Reconstructed inventory; selected optional phases, late identity only by default |
| Saved semantic checkpoint | Skipped | Only phases strictly after the saved barrier; all optional phases may be disabled for a deterministic rebuild |

`SemanticGraphRefinement` reconstructs mentions from node evidence and one candidate claim per retained edge evidence record. The original graph must be a supported single-document source-asserted V2 export with the same source document ID, revision, passage/window manifest and original window configuration. It rejects incompatible or already late-reconciled graphs, which should use their exact checkpoints instead. Existing verified alias mappings are recovered only where the retained matched evidence supports the original mapping. It cannot reconstruct the original discarded candidates, occurrence spellings, contributor-stage associations or exact retired-assertion keys. Enabling enrichment on reconstructed graph input can therefore reintroduce an assertion removed by the parent execution. The imported graph is never modified. Reconstructed claims carry `IMPORTED_GRAPH_REFINEMENT` stage markers; inherited evidence retains original IDs and source attribution. Parent graph identity, original evidence associations, node/edge properties and run provenance are retained in lineage; reconstructed results may be larger. This is not exact pipeline replay.

`SemanticExtractionCheckpoint` is a distinct versioned typed JSON format (`TrinitySemanticExtractionCheckpoint`, version 1, canonical V2 catalog). It retains the immutable original source snapshot, literal planned windows, window configuration, ordered typed mention and claim candidates, verified aliases, review audit and retired keys, prior execution segments, and the serialized late identity overlay (when saved after late reconciliation). A graph-refinement checkpoint also retains the parent graph for lineage. A loaded checkpoint restores the saved window planning and disables earlier phases; targets and remaining phase choices can change. It stores validated state at complete phase barriers only, not individual in-flight requests or partially applied phases. Checkpoint resume uses the original candidate records rather than reconstructing them from final nodes/edges. Historical model/settings/request counts are separate from the new execution counters. A post-late checkpoint restores the identity overlay without another model request. Changing the model for an enabled later phase is permitted; historical and current contributors are not all attributed to the current model. Exact checkpoint input does not imply deterministic independent LLM output.

`KnowledgeGraphExtractionPane` provides the **Extraction Input** menu (new source, refine exported graph JSON, resume checkpoint), phase gating and a completed-phase checkpoint selector in Progress & Results. Native file choosers and background tasks perform explicit load/save. The source snapshot is embedded in checkpoint JSON; the file contains source text and must be handled as source data. No automatic files, diagnostic snapshots, checkpoint directories or raw-content logs are created. Completed barriers stay available in memory when a later phase fails/cancels; all-or-nothing graph publication remains. Checkpoints are not an alternative graph-import format. Use Hyperdrive's extraction workspace, not Context Graph drag-and-drop, to resume.

Manual acceptance: run a small local-only source; save the LOCAL checkpoint; reload it and disable all optional phases; verify zero new LLM requests, identical semantic nodes/edges/evidence associations for unchanged model/input, and no extra graph publication on failure. Reload the same checkpoint with only late identity enabled; compare against the zero-request control. Save/reload a late-identity checkpoint and confirm zero-request rebuild preserves contextual IDs and all retained decision evidence. For refinement, select the original source, load a matching pre-late graph, rebuild with all optional phases off first, then enable only late identity. Check parent evidence IDs, lineage, correct current request counts, rejection of a mismatched source, and preservation of the original graph. Checkpoint format/runtime serialization is not yet verified in the integrated build. No unit tests are supplied.

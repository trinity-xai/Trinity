# Trinity XAI — Semantic Predicate Design and Pipeline Integration

**Catalog:** `TRINITY_SEMANTIC_PREDICATES_V2`  
**Implementation:** Semantic extraction with typed Jackson response handling; M3.0/3A mechanically runtime exercised; M3C/M3D source delta prepared, integrated build/runtime pending; V2 catalog unchanged  
**Audience:** Developers implementing document extraction, semantic graph construction, graph analysis and Context Graph visualization.

## 1. Purpose and design principles

A predicate defines the meaning of a directed relationship between two graph entities. It is not merely an edge label or a measure of similarity. The fundamental assertion is **subject → predicate → object**, supported by source evidence.

The design uses a small, fixed, versioned, domain-independent ontology. The same relationship semantics apply across technical specifications, organizational documents, research reports and other heterogeneous source material. This makes extraction output comparable and supports meaningful graph traversal, filtering and hierarchy indexing without inventing a new relationship vocabulary for every document.

The approved catalog contains exactly twelve source-extractable predicates, divided into three families of four. These families provide an RGB visual convention and a useful analytical grouping. Family membership does not itself define hierarchy behavior.

Design invariants:

- Extract relationships supported by the supplied source, not relationships invented to improve graph connectivity or appearance.
- Use canonical predicate identifiers and documented endpoint direction. Inverse wording is expressed by reversing endpoints when the meaning is explicit, not by creating a new inverse predicate.
- Distinguish type taxonomy, individual classification, composition/membership, location, functional interaction and outcome semantics.
- Preserve source-derived hierarchies independently of UMAP similarity or algorithmic community hierarchies.
- Allow multiple parents in hierarchy relationships. Do not force a source graph into a single tree.
- Keep entity identity, entity kind, predicate, evidence and review status separate.
- Keep the source-extraction allowlist separate from the broader graph catalog used for imported, legacy and algorithm-derived graphs.
- Do not equate programmatic validation or LLM review with human verification of factual accuracy.

### V2 changes and boundaries

`PART_OF` covers both composition and explicit group/network/organizational membership. `MEMBER_OF` is not a separate V2 extraction predicate. `LOCATED_IN` belongs to the structural family but is not hierarchical. `CONNECTED_TO` is a functional/contextual predicate for explicitly connected endpoints, not a synonym for membership or generic association. No unrestricted `RELATED_TO` predicate is permitted.

## 2. Canonical predicate matrix

The definitions below are grounded in `GraphSemanticCatalog.EXTRACTION_MEANINGS`, `extractionCatalogInstructions()` and the current prompt contracts. All examples in this reference are synthetic, intended solely to illustrate predicate semantics and data contracts.

| Family / color | Predicate | Subject → object | Hierarchy | Symmetric | Acyclic required | Transitive metadata |
|---|---|---|---|---|---|---|
| Structural / green | `SUBCLASS_OF` | Class → broader superclass | Yes | No | Yes | Yes |
| Structural / green | `INSTANCE_OF` | Individual instance → class/type | Yes | No | No | No |
| Structural / green | `PART_OF` | Component, constituent or member → whole or group | Yes | No | No | No |
| Structural / green | `LOCATED_IN` | Located entity → physical, geographic or logical environment | No | No | No | No |
| Functional & Contextual / blue | `USES` | User, actor or system → used resource or capability | No | No | No | No |
| Functional & Contextual / blue | `OPERATED_BY` | Operated system, process or asset → operator | No | No | No | No |
| Functional & Contextual / blue | `PARTICIPATES_IN` | Participant → event or activity | No | No | No | No |
| Functional & Contextual / blue | `CONNECTED_TO` | Connected node/network → explicitly connected node/network | No | Yes | No | No |
| Dependencies & Outcomes / red | `DEPENDS_ON` | Dependent entity → necessary dependency | No | No | No | No |
| Dependencies & Outcomes / red | `PRODUCES` | Producer/activity → output or result | No | No | No | No |
| Dependencies & Outcomes / red | `AFFECTS` | Influencing entity/event → affected entity/event | No | No | No | No |
| Dependencies & Outcomes / red | `CAUSES` | Explicit cause → effect/outcome | No | No | No | No |

All three hierarchical predicates use `SUBJECT_IS_CHILD` orientation and `allowsMultipleParents=true`. Nonhierarchical predicates have no hierarchy orientation or multiple-parent setting. The acyclic/transitive columns describe **actual catalog metadata**, not a guarantee about every extracted graph or an inference engine. Only `SUBCLASS_OF` is marked acyclic and transitive among the twelve. The current catalog does not require acyclicity for `PART_OF` or `INSTANCE_OF`; this does not make circular composition or class/instance confusion semantically desirable.

## 3. Detailed predicate definitions

### 3.1 Structural (green)

#### SUBCLASS_OF — specialization / type taxonomy

- **Meaning:** A narrower class is a type of a broader class. Direction is specific class → general class.
- **Endpoint contract:** Both endpoints are `CLASS`. This is a source-extraction and review rule, enforced through classification normalization and correction checks.
- **Example:** `Graph Database [CLASS] → SUBCLASS_OF → Database [CLASS]` if the document explicitly describes the classification.
- **Do not use for:** Physical components, products that are individual instances, acronym expansions, co-occurring concepts, or a document's section order alone.
- **Hierarchy:** Taxonomy scope. Allows several superclasses; marked acyclic and transitive. Transitivity can support interpretation of ancestry, but the extraction builder does not materialize extra transitive edges.

#### INSTANCE_OF — individual classification

- **Meaning:** An individual entity or activity is an instance of a named type. Direction is instance → class.
- **Endpoint contract:** Object is `CLASS`. The intended subject is an individual, not a subclass. The current code forces the object kind but does not categorically reject every `CLASS` subject; class-to-class `INSTANCE_OF` is a semantic quality issue to examine.
- **Example:** `Example Server A [SYSTEM] → INSTANCE_OF → Database Server [CLASS]` when the source identifies the server's type.
- **Do not use for:** Group membership, component containment, or a superclass relationship. A system being implemented by a project is not an instance of that project type.
- **Hierarchy:** Classification scope. Several supported types may describe one instance. Do not manufacture classification edges from a node's kind alone.

#### PART_OF — composition and membership

- **Meaning:** A component, constituent or member belongs to a whole, system, network, group or organization. Direction is member/component → whole.
- **Examples:** `Example Storage Module → PART_OF → Example Data Platform`; `Example Research Team → PART_OF → Example Research Group`; `Device A → PART_OF → Network A`, each where the membership or composition is established.
- **Inverse wording:** “The platform contains the module” becomes module `PART_OF` platform. Do not output `CONTAINS` as a new extracted relationship.
- **Do not use for:** Mere location, items shown together on a slide, data records describing external entities, taxonomic specialization, product branding, or unproven organizational affiliation.
- **Hierarchy:** Composition scope. Supports nested structures and polyhierarchies. Not marked transitive or acyclic in the current catalog. Keep direct source assertions distinct from inferred ancestry.

#### LOCATED_IN — placement / environment

- **Meaning:** A source-supported physical, geographic or logical placement. Direction is located entity → environment.
- **Examples:** `Laboratory → LOCATED_IN → Building A`; `Service A → LOCATED_IN → Example Network Zone B`, when placement is actually stated.
- **Do not use for:** Nationality, shared mention, an arbitrary URL reference, organizational membership by itself, or assigning the same location to every device in a list without evidence.
- **Hierarchy:** None. The green family designation does not make location a parent-child hierarchy. Geographic or logical location nesting is not automatically materialized by this predicate.

### 3.2 Functional & Contextual (blue)

#### USES — functional utilization

- **Meaning:** An actor, system or other user uses a resource or capability. Direction is user → resource.
- **Example:** `Analysis Service → USES → Example Graph Query Engine` when the source describes utilization.
- **Do not use for:** A necessary dependency unless necessity is actually established; ownership, data transfer or simple co-occurrence do not automatically establish usage. A displayed button does not establish a particular user's actual use.
- **Hierarchy:** None. This is a cross-cutting functional connection.

#### OPERATED_BY — operation / management of an asset or process

- **Meaning:** A system, process or asset is operated by an identified operator. Direction is operated entity → operator.
- **Example:** `Monitoring Platform → OPERATED_BY → Operations Team` if the team actually operates it.
- **Inverse wording:** “Operations Team operates Monitoring Platform” is represented with the platform as subject.
- **Do not use for:** Mere logo placement, vendor/developer identity, procurement, maintenance-only responsibility or proposed operation when actual operation is unsupported. A product and its developer are not necessarily an operated asset/operator pair.
- **Hierarchy:** None. Operation is not a parent-child relation.

#### PARTICIPATES_IN — involvement in an event or activity

- **Meaning:** An actor or other participant takes part in an event or activity. Direction is participant → event/activity.
- **Example:** `Example Research Team → PARTICIPATES_IN → Evaluation Project` when involvement is documented.
- **Do not use for:** Membership in an organization (use `PART_OF` if explicit), a software function listed in a system, a document heading, or an entity that is merely discussed in a report about an event.
- **Hierarchy:** None. Participant-to-activity edges can connect multiple organizational hierarchies.

#### CONNECTED_TO — explicit physical or logical connectivity

- **Meaning:** Two devices or networks have an explicitly described physical or logical connection. Device-to-device, network-to-network and device-to-network connections are supported by the prompt instructions.
- **Example:** `Router A → CONNECTED_TO → Switch B` when the document establishes the link.
- **Direction:** Symmetric; the stored subject/object order is not a claim of directional flow. Return one assertion, not artificial reverse edges.
- **Do not use for:** Shared location, common subnet membership, similarity, generic semantic relatedness, or an unlabeled diagram line whose meaning is not established.
- **Hierarchy:** None. The pipeline consolidates the two endpoint orderings into a single assertion key. The retained graph edge keeps the first accepted assertion's endpoint order; symmetry is represented by the catalog definition, not by storing two edges.

### 3.3 Dependencies & Outcomes (red)

#### DEPENDS_ON — required dependency

- **Meaning:** The subject needs the object as a dependency. Direction is dependent → necessary resource, service or prerequisite.
- **Example:** `Query Service → DEPENDS_ON → Database Engine` when the source establishes that the engine is required.
- **Do not use for:** Optional inputs, ordinary usage, a planned collaboration, sequence alone, or ambiguous “supports” wording without evidence of necessity.
- **Hierarchy:** None. Dependency chains are functional/operational, not composition or type hierarchies.

#### PRODUCES — output / result

- **Meaning:** An actor, system or activity produces an output or result. Direction is producer → output.
- **Example:** `Report Generation Process → PRODUCES → Evaluation Report` when the source describes that output.
- **Do not use for:** A capability, a feature list, a desired outcome, a vendor logo, a future deliverable merely proposed in a plan, or an activity that has not produced its stated result.
- **Planning distinction:** Represent the project/activity separately from its planned system. Do not invent a completed outcome. A source-supported named project may be an `EVENT` and an instance of a project `CLASS` without implying that its deliverable already exists.
- **Hierarchy:** None.

#### AFFECTS — influence or impact

- **Meaning:** An entity or event influences another entity or event. Direction is influence → affected entity.
- **Example:** `Configuration Change → AFFECTS → Query Latency` when the effect is described.
- **Do not use for:** Intent to influence, topic similarity, a capability that merely classifies information, or a causal conclusion inferred from co-occurrence. Does not imply sole causation.
- **Hierarchy:** None.

#### CAUSES — explicit causation

- **Meaning:** An explicitly established cause leads to an effect or outcome. Direction is cause → effect.
- **Example:** `Power Failure → CAUSES → Service Outage` when the source attributes the outage to that failure.
- **Do not use for:** Mere temporal sequence, correlation, a speculative outcome or generalized influence that does not establish a cause. `CAUSES` is stronger than `AFFECTS`.
- **Hierarchy:** None. Neither causal transitive closure nor reverse causal edges are generated.

## 4. Predicate choice and semantic boundaries

When a source relationship can superficially resemble several predicates, preserve the distinction in meaning rather than maximize extraction counts.

| Source establishes | Appropriate predicate | Avoid substituting |
|---|---|---|
| A kind of another kind | `SUBCLASS_OF` | `PART_OF`, `INSTANCE_OF` |
| A specific instance of a named type | `INSTANCE_OF` | `SUBCLASS_OF`, `PART_OF` |
| A component/member of a whole | `PART_OF` | `LOCATED_IN`, `CONNECTED_TO` |
| Placement in an environment | `LOCATED_IN` | `PART_OF` unless membership is separately supported |
| Explicit link between devices/networks | `CONNECTED_TO` | Generic association or shared membership |
| Use of a resource | `USES` | `DEPENDS_ON` without necessity |
| Necessity of a resource | `DEPENDS_ON` | Inferring composition |
| Operator of a system | `OPERATED_BY` | Ownership/development by association |
| Participation in an activity | `PARTICIPATES_IN` | Membership in a class or organization |
| Actual produced output | `PRODUCES` | Planned output, stated purpose |
| Influence/impact | `AFFECTS` | Unsupported `CAUSES` |
| Explicit causal relationship | `CAUSES` | Correlation alone |

Multiple predicates can connect the same two entities if each meaning is independently supported. For example, a device can be both part of a network and located in its logical environment. Neither statement automatically establishes connectivity to all other devices. A link must not be added just to make the graph visually connected.

Tables can establish relationships through explicit columns, headers and rows; diagrams can provide relevant source structure through clearly interpreted containment or labeled connections. The current prompts prefer extracted text and original tables, treat `VISUAL_DESCRIPTION` as AI interpretation, and do not accept pre-generated `RELATIONSHIPS`/`UNCERTAINTIES` annotations as independent proof. The decision to accept a predicate must depend on meaning, not simply the presence of a table row, arrow or graphical adjacency.

The approved architecture does not dynamically create a predicate for source wording that has no supported equivalent. In the current code the extraction record is rejected with a safe aggregate reason (`relation: UNMAPPABLE_PREDICATE`). Although preserving unmappable candidate phrases as reviewable metadata was a design objective, the current parser does not retain the original rejected predicate string in that diagnostic. Do not assume an unmapped-phrase review inventory is already implemented.

## 5. Catalog implementation and representation

The authoritative code is in `edu.jhuapl.trinity.data.graph.semantics.GraphSemanticCatalog`.

| Class / member | Responsibility |
|---|---|
| `GraphSemanticCatalog.EXTRACTION_CATALOG_VERSION` | Identifies the approved V2 extraction vocabulary. |
| `extractionPredicateIds()` | Returns the ordered, immutable list of 12 extraction IDs. |
| `EXTRACTION_MEANINGS` | Defines the subject/object meanings included in model instructions. |
| `canonicalExtractedPredicate()` | Strips surrounding whitespace, converts to uppercase with `Locale.ROOT`, and accepts only an exact V2 ID. Returns null otherwise. |
| `extractionCatalogInstructions()` | Generates the ordered ontology instruction block, including membership/location/connectivity and inverse-direction guidance. |
| `GraphPredicateFamily` | Defines the three current families and retained historical/system families. |
| `GraphPredicateDefinition` | Describes roles, symmetry, hierarchy, orientation, acyclicity, multiple-parent and transitivity metadata, with optional endpoint-kind lists. |
| `GraphSemanticCatalog.forGraph()` / `resolve()` | Resolve graph-specific and built-in semantic definitions, including read-only legacy-label compatibility. |
| `GraphRelationshipSemantics` | Stores an individual assertion's predicate ID, origin, evidence references and optional hierarchy scope. |

### 5.1 Two distinct normalization paths

The **extraction** path is deliberately strict: `" part_of "` becomes `PART_OF`, while `"part of"`, `IS_PART_OF`, `MEMBER_OF`, `CONTAINS`, `RELATED_TO` and unknown labels are rejected as extraction predicate IDs. The LLM is instructed to interpret source language into the approved meaning and direction before returning JSON. Java does not guess the meaning of rejected names or automatically swap arbitrary inverse predicates.

The **graph-reading** path supports a wider set of historical/system predicates, including `IS_A`, `CONTAINS`, `MENTIONED_IN`, `DERIVED_FROM` and `UMAP_FUZZY_ASSOCIATION`, as well as graph-defined custom definitions. Built-in legacy-label lookup additionally normalizes spaces and hyphens. Historical explicit definitions may be preserved for compatibility; this does not expand the extraction allowlist. The graph reader does not turn arbitrary display labels into source assertions. UMAP association is algorithm-derived, not a source-extracted fact.

### 5.2 Entity kinds are not predicates

The source extractor accepts `PERSON`, `ORGANIZATION`, `SYSTEM`, `PLACE`, `CONCEPT`, `EVENT`, `CLASS`, `TECHNIQUE`, and `OTHER`. Identity is based on document-local normalized name and kind with conservatively verified initial aliases; the optional M3A overlay adds distinct contextual IDs and source-anchored late alias/scope decisions. Display names need not be unique. A kind is a node category, whereas `INSTANCE_OF` is an evidence-bearing edge to a class node. Do not fabricate one from the other.

Current `GraphPredicateDefinition` supports optional `allowedSubjectNodeKinds` and `allowedObjectNodeKinds`, but the V2 built-in initialization does not populate a comprehensive domain/range matrix. The classification role normalization and review checks in the extraction engine provide the specific `CLASS` constraints. Other endpoint-role distinctions are largely prompt-level semantic requirements, not universal hard-coded Java type constraints. For example, a system-to-event `PARTICIPATES_IN` is not rejected merely because its subject kind is `SYSTEM`.

## 6. Pipeline integration

```mermaid
flowchart TD
    C["Fixed V2 catalog: IDs, meanings and metadata"]
    S["Source preparation: document passages and windows"] --> L["1. Concurrent local extraction"]
    L --> I["2. Initial identity reconciliation"]
    I --> D["3. Context-aware document linking"]
    D --> R["4. Semantic review"]
    R --> E["5. Hierarchy enrichment"]
    E --> A["5A. Late identity reconciliation"]
    A --> B["6. Final graph construction and validation"]
    B --> P["7. Publication / Context Graph"]
    C -. "Prompt + allowlist" .-> L
    C -. "Prompt + allowlist" .-> D
    C -. "Prompt + correction constraints" .-> R
    C -. "Prompt + allowlist" .-> E
    C -. "Canonical IDs + hierarchy definitions" .-> B
    C -. "Semantic resolution and indexing" .-> P
```

Solid arrows show the current document-wide execution path. Dotted arrows show catalog dependencies, not extra model requests. The current implementation has review **before** enrichment. The M3A source delta adds optional late identity reconciliation after enrichment. Final post-enrichment review (3B) is deferred; it is not added by this delta.

### 6.1 Prompt distribution

`Prompts.java` inserts `GraphSemanticCatalog.extractionCatalogInstructions()` into `$PREDICATE_CATALOG` through `withCanonicalPredicates()`. If an older external prompt lacks the placeholder, the generated ontology block is prepended. This keeps the current catalog instructions available even when the task prompt is editable. The source parser separately enforces the allowlist, so modifying an external prompt cannot authorize new extraction IDs.

| Phase | Primary prompt | Predicate usage |
|---|---|---|
| Local extraction | `knowledgeGraphExtractionPrompt.txt` | Generate canonical assertions from a window. |
| Identity reconciliation | `knowledgeGraphIdentityPrompt.txt` | Alias discovery only; no predicate choices or predicate injection. |
| Document linking | `knowledgeGraphLinkingPrompt.txt` | Discover additional assertions using source and existing graph context. |
| Semantic review | `knowledgeGraphReviewPrompt.txt` | Evaluate existing predicates, propose approved corrections or retirement. |
| Hierarchy enrichment | `knowledgeGraphEnrichmentPrompt.txt` | Prioritize source-supported taxonomy/classification/composition; allow other V2 predicates. |
| Late identity reconciliation | `knowledgeGraphLateIdentityPrompt.txt` | Identity decisions only; no new predicates or assertions. |
| Preparation, graph building and publication | None | Deterministic Java operations. |

Supplemental contracts: `knowledgeGraphLocatorContract.txt` for local/linking/review/enrichment; `knowledgeGraphContextContract.txt` for linking/review/enrichment; `knowledgeGraphReviewContract.txt` prepended for review. These are combined into requests, not separate requests. Editable prompts are loaded from `services/` ahead of classpath fallback under `src/main/resources/edu/jhuapl/trinity/prompts/`. The unused local recovery prompt is not a separate current phase.

### 6.2 Source preparation and local extraction

Source preparation creates evidence-mapped windows; it does not extract factual predicates. Local extraction receives the generated catalog, allowed entity kinds, source window content and extraction targets. The model returns typed entity mentions and relationship records. Local requests run concurrently through the managed request scheduler, and validated detached results are accumulated in source-window order.

The following illustrative JSON shows the relationship DTO fields:

```json
{
  "entities": [
    {"name":"Example Storage Module","kind":"SYSTEM","windowId":"w1","passageId":"p1","quote":"The Example Data Platform includes the Example Storage Module."},
    {"name":"Example Data Platform","kind":"SYSTEM","windowId":"w1","passageId":"p1","quote":"The Example Data Platform includes the Example Storage Module."}
  ],
  "relations": [
    {"subject":"Example Storage Module","subjectKind":"SYSTEM","predicate":"PART_OF","object":"Example Data Platform","objectKind":"SYSTEM","windowId":"w1","passageId":"p1","quote":"The Example Data Platform includes the Example Storage Module."}
  ]
}
```

An optional `blockId` provides an additional source locator. The DTO is `edu.jhuapl.trinity.data.messages.llm.SourceSemanticExtractionResponse`. `SemanticResponseJackson` and `SourceSemanticExtractionEngine.readResponse()` deserialize directly into typed records. Predicate is a string, not a dynamically extensible enum or a manually traversed JSON node. Incompatible field values can become null; malformed syntax still fails parsing.

`SourceSemanticExtractionEngine.parseBatch()` validates relationship names, canonicalizes the predicate, resolves source windows and passage attribution, and resolves endpoint kinds. A missing or unsupported predicate is rejected individually; otherwise usable records are retained. Missing endpoints can be recovered as mentions from accepted relationship records. Known windows are required; unresolved passages can use window-only evidence. An empty response is allowed; a nonempty extraction response with no usable records triggers the current semantic contract guard.

### 6.3 Initial identity reconciliation

The initial identity request uses a bounded mention catalog and asks for explicit same-kind aliases. This phase does not create, delete or rename predicate definitions. Verified aliases influence the canonical entity identities used later for relationship comparison and graph construction. Predicate meanings and endpoint directions remain unchanged even when names are reconciled.

Classification normalization (`normalizeClassificationKinds()`) runs after local extraction, before semantic review, and again before final construction. It identifies class roles from explicit classification predicates and promotes class-only mentions as appropriate. It normalizes `SUBCLASS_OF` endpoints and `INSTANCE_OF` objects to `CLASS`, retaining separately interpreted individuals where appropriate. It does not invent new classification edges.

### 6.4 Context-aware document linking

The linking request revisits one primary window with relevant typed entity catalog entries, existing claims (including their predicate IDs), and bounded preceding/related source context. The goal is additional supported relationships, not copying the entire catalog or linking every co-occurring entity. Existing identities are preferred where they actually refer to the same entity; genuinely new endpoints may be introduced. The returned relationships use the same DTO and canonical validation path as local extraction. Accepted claims receive document-linking provenance. The catalog also identifies hierarchical candidate counts using the three hierarchy IDs, not all structural predicates.

### 6.5 Semantic review

Review receives selected claims, source windows, typed endpoints and neighboring context. Existing assertions are identified by stable per-run claim IDs. The batching logic prioritizes related/hierarchical claims and assigns all eligible claims to review batches. It uses `SourceSemanticReviewResponse` with `actions[]`.

| Action | Effect on assertions |
|---|---|
| `CORRECT` | Propose a complete typed subject/predicate/object replacement using existing supplied endpoints and supporting source evidence. |
| `REMOVE` | Retire a clearly unsupported or contradictory assertion. |
| `FLAG` | Retain a claim with an advisory uncertainty flag. |
| `MERGE_ENTITY` | Suggest identity equivalence; does not automatically merge nodes. |

`applyReview()` checks the claim ID and current claim version, evidence window/passage, reason, valid V2 predicate, classification-role constraints, known endpoint identities/kinds, absence of self-relationship and actual change in the canonical assertion. A cross-window correction requires a new quotation. An unchanged correction or reversal of a symmetric `CONNECTED_TO` assertion is not a meaningful correction. Invalid proposals do not consume the terminal action slot or mutate the claim. Corrections/removals retire the original exact assertion key and preserve original evidence and model reason in the audit. At most one accepted terminal action applies to a claim version; flags are advisory. Accepted corrections still have `reviewStatus=UNREVIEWED` in the final graph.

### 6.6 Hierarchy enrichment

Enrichment uses accumulated identities and claims, revisits source windows, and requests additional hierarchy and other explicitly supported relationships. It emphasizes the different meanings of `SUBCLASS_OF`, `INSTANCE_OF` and `PART_OF`, the nonhierarchical status of `LOCATED_IN`, and the distinction between a planned project and its actual outputs. The same finite allowlist and typed extraction response apply.

The engine checks exact assertion keys against the retired review set. The key uses normalized typed endpoints and predicate, with symmetric endpoint ordering for `CONNECTED_TO`. This prevents exact reintroduction of a removed or replaced assertion; it is not a general contradiction detector. Paraphrased identities, different kinds or different predicates can evade that protection. In the current sequence, new enrichment assertions are not subsequently reviewed by the LLM.

### 6.7 Final graph construction

`SourceSemanticGraphBuilder` constructs the final `GraphDirectedCollection` in Java. It rechecks the predicate allowlist and classification endpoint kinds, then resolves nodes using accepted initial aliases or the enabled late occurrence-to-identity overlay. Contextual distinctions persist as distinct IDs. Predicate direction and hierarchy flags are unchanged. Each unique canonical subject/predicate/object combination becomes an assertion with a stable ID derived from run identity and endpoints. For symmetric `CONNECTED_TO`, sorted endpoint IDs are used for the deduplication key and stable ID. For other predicates, direction remains significant. Distinct predicates on identical endpoints remain separate edges.

Exact duplicates consolidate evidence IDs, supporting stages, source window IDs and review flags. Source assertions retain `SOURCE_ASSERTED` origin (attributed to source, not certified true), `UNREVIEWED` status, model, primary extraction stage and evidence references. The builder sets `GraphEdge.startID` to the subject entity ID and `endID` to the object entity ID. The predicate is stored in `GraphRelationship.semantics.predicateId` and also in `GraphRelationship.labels` for existing label/color/filter compatibility.

The exported graph has schema version 2, catalog version in run provenance, and no model-generated custom `predicateDefinitions`. The built-in catalog resolves V2 definitions when the graph is loaded.

### 6.8 Strict validation, layout and publication

`GraphSemanticValidator.validate(graph, STRICT_TYPED)` verifies the graph contract, including canonical recognized predicate IDs, explicit origin, source evidence references, optional endpoint-kind constraints and hierarchy indexing requirements. It validates cycles for scopes whose definition requires acyclicity. When the only error-severity findings are `HIERARCHY_CYCLE`, the source builder records warnings and preserves the independently evidenced assertions. Other error-severity issues fail construction. This is not a global guarantee of acyclicity or of semantic truth.

`SemanticGraphInitialLayout.assign()` computes initial view-only coordinates using undirected connected components and node degree. It does not implement a strict predicate-directed taxonomy layout, compute inferred assertions, or modify evidence. The final graph can then be displayed using existing Context Graph layouts and exploration tools. No extra LLM request occurs during building, validation, initial positioning or publication. Failed/cancelled extraction runs do not publish partial graphs.

## 7. Hierarchy scopes and visualization semantics

| Predicate | Scope ID assigned by source builder | Orientation |
|---|---|---|
| `SUBCLASS_OF` | `extracted-taxonomy:<documentId>` | Subject is child |
| `INSTANCE_OF` | `extracted-classification:<documentId>` | Subject is child |
| `PART_OF` | `extracted-structure:<documentId>` | Subject is child |
| All other V2 predicates | No assigned hierarchy scope | Not hierarchical |

`GraphHierarchyIndex` resolves each relationship via the graph catalog, includes only definitions marked hierarchical, and interprets child/parent from the declared orientation. Its key is `(hierarchyScopeId, predicateId)`. Separate scopes preserve the distinction between taxonomy, instance classification and composition. An application can traverse multiple scopes together where useful, but a combined hierarchy is not automatically a single consistent tree. Explicit multi-parent structures are preserved.

```mermaid
flowchart BT
    S[Example Storage Module] -->|PART_OF| P[Example Data Platform]
    P -->|PART_OF| W[Example Host System]
    P -->|INSTANCE_OF| C[Example Platform Type]
    C -->|SUBCLASS_OF| B[Example Software Type]
    P -->|USES| Q[Example Query Engine]
    P -->|LOCATED_IN| Z[Example Network Zone]
    linkStyle 0,1,2,3,5 stroke:#15803d,stroke-width:2px
    linkStyle 4 stroke:#2563eb,stroke-width:2px
```

Illustrative, not extracted data. The first four arrows participate in hierarchy scopes; the green `LOCATED_IN` arrow and blue `USES` arrow do not. Family color alone is insufficient to determine hierarchy membership. A hierarchy index does not add edges that were absent in the original graph.

The RGB family convention is green structural, blue functional/contextual, red dependencies/outcomes. `KnowledgeGraphExtractionPane` reports family and predicate counts from resolved definitions. `ContextGraphWeightedTopology` also distinguishes structural and administrative relationships when analyzing topology; `ContextGraphHyperbolicLayout` recognizes structural direction through its own label heuristics. The relationship label remains compatible with existing display filters. The documented implementation does not establish a universal renderer rule that automatically assigns every V2 edge a fixed RGB family color in every layout; actual label-color settings and view algorithms still matter. Do not conflate the ontology's family-color convention with a verified fixed material assignment in every viewer mode.

Source-derived hierarchy and algorithmic community membership are different analytical structures. A generic hub or a UMAP edge does not constitute evidence of taxonomy or composition. Preserve predicate semantics even when a visualization treats edges as undirected for placement or uses a weighted community model.

## 8. Predicate diagnostics and validation

The extraction summary reports final relationship counts by predicate and family, together with hierarchy counts and review diagnostics. These metrics are useful for examining the behavior of the fixed vocabulary across heterogeneous inputs.

| Diagnostic | Interpretation |
|---|---|
| Canonical predicate counts | Count retained unique assertions for each of the twelve extraction IDs. A predicate may be absent from a valid graph if the source does not support it. |
| Family counts | Aggregate final edges using their resolved predicate definitions. Family membership does not determine hierarchy membership. |
| Hierarchy-bearing edges | Sum `SUBCLASS_OF`, `INSTANCE_OF` and `PART_OF`. Do not include `LOCATED_IN` even though it is structural. |
| Review outcomes | Count corrections, removals, flags, merge suggestions and rejected actions separately. A correction is not human validation. |
| Deduplication | Track exact assertions consolidated across stages and windows; do not confuse raw candidate counts with retained unique edges. |
| Evidence integrity | Verify that retained assertion evidence references resolve and inspect the distinction between reported and source-matched quotations. |

Predicate distribution should reflect supported source semantics, not a prescribed balance between families. A high hierarchy count, increased connectivity, or representation of all twelve predicates is not a quality guarantee. Check direction, endpoint identity, class roles, source support and hierarchy scope as well as counts. Use synthetic examples to exercise the catalog contract without disclosing source material.

For general request and graph diagnostics, see the [Developer Guide](Trinity-Current-Semantic-Pipeline-Developer-Guide.md).

## 9. Known limitations and developer obligations

- A finite catalog intentionally cannot express every source relation. Do not expand it dynamically, map unsupported language to a vaguely related predicate, or treat rejected phrases as fully retained metadata when the current implementation does not preserve them.
- Source locator validity does not prove quotation accuracy. Most quotations are LLM-reported, not verified source spans. The graph retains evidence attribution and uncertainty; no claim becomes human-validated just because it passes a programmatic or LLM review.
- A predicate may be canonical and still be wrong in context. Direction, scope, necessity, causality, intended versus completed outcome, and correct real-world identity are semantic issues beyond simple ID validation.
- Same-name/kind entities may conflate components of different systems; differing names may fragment a single entity. These errors can distort both hierarchy and graph topology. Do not indiscriminately merge identities to improve connectivity.
- The classification role correction is not a full ontology reasoner. Built-in domain/range metadata are not comprehensively populated. Transitivity flags do not materialize inferred edges; acyclicity metadata are predicate/scope-specific.
- Optional review still precedes enrichment; its retirement protection is exact-key based. The M3A source delta adds late context-aware identity reconciliation with conservative bounded candidates and explicit ambiguity handling. It does not change the predicate catalog or guarantee identity accuracy. Post-enrichment review is deferred.
- Any future approved catalog revision must coordinate canonical IDs, definitions, generated prompt instructions, parser validation, graph serialization/provenance, hierarchy flags, import compatibility, review rules and visualization interpretation. Treat the version as a semantic contract. Do not silently reinterpret historical assertions.

## 10. Source navigation and documentation scope

Paths below are relative to `src/main/java/edu/jhuapl/trinity/` in the repository.

| Source | Relevant implementation |
|---|---|
| `data/graph/semantics/GraphSemanticCatalog.java` | Fixed extraction vocabulary, meanings, normalization, definitions, legacy compatibility. |
| `data/graph/semantics/GraphPredicateDefinition.java`, `GraphPredicateFamily.java` | Definition metadata and family enum. |
| `data/graph/semantics/GraphRelationshipSemantics.java` | Per-assertion semantics envelope. |
| `data/graph/semantics/GraphHierarchyIndex.java`, `GraphHierarchyKey.java`, `GraphHierarchyOrientation.java` | Scoped hierarchy index and child/parent orientation. |
| `data/graph/semantics/GraphSemanticValidator.java` | Strict semantic contract checks. |
| `data/graph/construction/source/SourceSemanticExtractionEngine.java` | `parseBatch()`, `normalizeClassificationKinds()`, `assertionKey()`, `reviewAssertionKey()`, `applyReview()`, prompt assembly and phase orchestration. |
| `data/graph/construction/source/SourceSemanticGraphBuilder.java` | Claim normalization, stable IDs, symmetric deduplication, scope assignment, evidence retention, final validation. |
| `data/graph/construction/source/SemanticGraphInitialLayout.java` | Deterministic component-based initial coordinates. |
| `data/messages/llm/SourceSemanticExtractionResponse.java`, `SourceSemanticReviewResponse.java`, `SourceSemanticIdentityResponse.java`, `SemanticResponseJackson.java` | Typed model-response contracts and tolerant field binding. |
| `Prompts.java` (locate by class name) | `withCanonicalPredicates()` and variable insertion. |
| `javafx/components/panes/KnowledgeGraphExtractionPane.java` | Predicate/family counts and extraction results. |
| `javafx/javafx3d/contextgraph/ContextGraphWeightedTopology.java`, `ContextGraphHyperbolicLayout.java` | Relationship-aware topology and layout heuristics. |

**Documentation scope:** Definitions and implementation behavior are based on the canonical catalog, prompt contracts and semantic extraction code. Examples and usage cautions are explanatory, synthetic illustrations. The catalog version identifies the ontology contract; it is not a certification of the correctness of every assertion. Maintain this reference alongside changes to the source implementation and prompt resources.

Companion references: [Developer Guide](Trinity-Current-Semantic-Pipeline-Developer-Guide.md) and [Prompt Mapping](Trinity-Semantic-Pipeline-Prompt-Mapping.md).


### Refinement and checkpoint provenance (M3C/M3D)

Input reconstruction and exact phase resume do not change the finite V2 predicates, direction, symmetry, hierarchy semantics or human-review status. Graph refinement preserves original evidence records and parent lineage but cannot recreate source occurrences already lost during consolidation. Exact checkpoint resume retains the original typed candidates, review audit and retired keys and restores the optional late identity overlay. Neither path authorizes new predicate IDs or independently verified claims.

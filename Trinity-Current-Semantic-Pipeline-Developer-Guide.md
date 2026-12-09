# Trinity XAI — Source-grounded semantic graph extraction

**Developer design reference | Source-grounded extraction pipeline**

This reference describes the implemented extraction architecture with typed Jackson response handling. It documents the current phase ordering, data contracts, validation and graph construction behavior. Milestone 3.0 was user-runtime-verified for local-only and local-plus-late configurations; 3A candidate planning, request/response processing, flags and rejection handling executed successfully. Neither controlled example demonstrated an accepted merge or contextual distinction. M3C/M3D source delta prepared; integrated Java 25/JavaFX build, real Jackson serialization round-trip and user runtime verification remain pending. The previously proposed final post-enrichment semantic review (3B) is deferred; the existing optional pre-enrichment semantic review remains unchanged.

## 1. Architectural purpose

Hyperdrive turns one imported source document revision into a typed, directed knowledge graph for the Context Graph viewer. The extraction engine uses multiple LLM passes to discover entities, factual relationships and source-derived conceptual hierarchies. Java code orchestrates requests, validates response records, reconciles identities conservatively, maintains source attribution, and constructs the final graph. The LLM does not supply the final graph topology, object IDs, or 3D coordinates directly.

The system distinguishes three different things:

- **Semantic hierarchy:** source-derived taxonomy, classification, and composition/membership relationships.
- **Cross-cutting relationships:** functional, contextual, geographical, and dependency connections that do not automatically define hierarchy levels.
- **Spatial layout:** a visualization of the graph; its placement does not create new source assertions. Algorithmic communities and embedding-derived layouts remain distinct from the source semantics.

This is the single-document semantic extraction path. Source-document containment graphs, UMAP-derived similarity graphs, multi-document graph composition, and topic discovery/summarization are separate workflows.

## 2. Current pipeline diagram

The following diagram shows the full M3.0/3A enabled path. Initial identity reconciliation and document linking each execute only when their own checkbox is enabled and more than one window exists. Semantic review, enrichment and late identity have independent switches; late identity is available on a single window. Local extraction is required for new source input; graph construction is required for all inputs.

The phase sequence is shown below in editable Mermaid form:

```mermaid
flowchart TD
    S[Source preparation] --> L[Concurrent local extraction]
    L --> I{Initial identity enabled and multiple windows?}
    I -->|Yes| IA[Initial identity]
    I -->|No| D{Linking enabled and multiple windows?}
    IA --> D
    D -->|Yes| K[Document linking]
    D -->|No| R{Semantic review enabled?}
    K --> R
    R -->|Yes| V[Semantic review]
    R -->|No| E{Enrichment enabled?}
    V --> E
    E -->|Yes| H[Hierarchy enrichment]
    E -->|No| T{Late identity enabled?}
    H --> T
    T -->|Yes| A[Late identity reconciliation]
    T -->|No| F[Final graph construction]
    A --> F
    F --> C[Typed validation and initial coordinates]
    C --> P[Publish complete graph]
    V -. Retired assertion keys .-> H
```

**Critical ordering fact:** Semantic review is performed before hierarchy enrichment. Final graph construction is already implemented and performed after enrichment. M3A adds a second identity pass after the final deterministic kind/classification normalization and before materialization. No post-enrichment semantic relationship review is added.

## 3. Core data model and ownership

| Object | Responsibility |
|---|---|
| `SourceDocumentSnapshot` | Immutable document ID, revision, source name, canonical text, ordered passages, optional page and character spans, metadata. |
| `KnowledgeGraphExtractionConfig` | Immutable window strategy, size, overlap, entity/relation targets and optional phase switches. |
| `Window`, `Segment`, `SourceBlock` | Extraction window ID, exact text, mapping of visible slices to original passages, and local block boundaries. |
| `SourceSemanticExtractionResponse` | Typed response DTO with `entities` and `relations` collections. |
| `SourceSemanticIdentityResponse` | Typed response DTO with `aliases` collection. |
| `SourceSemanticReviewResponse` | Typed response DTO with `actions` collection. |
| `Mention`, `Claim`, `QuotePart` | Internal typed candidates carrying names, kinds, source window, optional passage, reported quotation, extraction stage, and review flags as applicable. |
| `SourceSemanticLateIdentityResponse` | Typed pairwise `MERGE`, `DISTINGUISH` and `FLAG` proposals. |
| `LateSemanticIdentityResolution` | Run-local occurrence-to-resolved-identity overlay; optional contextual discriminator and scope. |
| `SupportedAlias` | An accepted, source-anchored explicit equivalence between two typed names. |
| `Parsed` | Detached, immutable batch result: mentions, claims and validation/rejection counters. |
| `GraphDirectedCollection` | Final schema-version-2 graph with nodes, edges, evidence records and run provenance. |

The extraction coordinator owns the accumulating mention and claim lists. Local workers return detached results and do not mutate this shared aggregate. Later phases run sequentially and may consume accumulated output. Late identity freezes the retained inventory, collects validated proposals, then applies them deterministically before graph construction. Mentions and claims are not yet graph nodes and edges; repeated records and provisional identities can coexist until final construction.

### 3.1 Canonical relationship vocabulary

The fixed versioned catalog is `TRINITY_SEMANTIC_PREDICATES_V2`. Extraction never registers model-invented predicate definitions.

| Family | Canonical predicates | Hierarchy behavior |
|---|---|---|
| Structural (green) | `SUBCLASS_OF`, `INSTANCE_OF`, `PART_OF`, `LOCATED_IN` | First three define explicit hierarchy scopes. `LOCATED_IN` remains a cross-cutting relationship. |
| Functional and contextual (blue) | `USES`, `OPERATED_BY`, `PARTICIPATES_IN`, `CONNECTED_TO` | No automatic hierarchy levels. `CONNECTED_TO` is symmetric. |
| Dependencies and outcomes (red) | `DEPENDS_ON`, `PRODUCES`, `AFFECTS`, `CAUSES` | No automatic hierarchy levels. |

`PART_OF` includes composition and membership. `INSTANCE_OF` connects an instance to a class; `SUBCLASS_OF` connects a more specific class to a broader class. Both classification predicates have deterministic endpoint-kind requirements. No new relationship is generated merely because a node has a particular kind.

The supported entity kinds are `PERSON`, `ORGANIZATION`, `SYSTEM`, `PLACE`, `EVENT`, `TECHNIQUE`, `CONCEPT`, `CLASS`, and `OTHER`. Kind is not itself a hierarchy level.

## 4. Phase 0 — Source preparation and request planning

**Implementation:** `HyperdrivePane`, `KnowledgeGraphExtractionConfig`, `SourceDocumentSnapshot`, `SourceSemanticExtractionEngine.batches()`, `addWindows()`, `precedingContext()`.

**Input:** A selected immutable imported document snapshot; model and service settings; extraction options.

**Logic:**

1. Select the source revision retained by the Hyperdrive document item. The semantic engine works on its existing extracted or transformed text, rather than reopening a PDF or regenerating OCR, translation or embeddings.
2. Use the ordered passages from the snapshot. Adjacent passages with contiguous exact canonical-text spans can be grouped into a continuous source run. Passages without exact spans are processed separately.
3. Create fixed-size or semantic-boundary-aware windows. The semantic strategy prefers nearby text boundaries, with configurable overlap; boundaries avoid splitting UTF-16 surrogate pairs. Every window is associated with its original passage slices and, where available, block boundaries.
4. Allocate deterministic run-local IDs `w1`, `w2`, etc. Build prompt payloads containing ordered slices with short locator IDs `p1`, `p2`, etc., window-relative character offsets and literal text. The `pN` identifiers are local to each request window, not global passage IDs.
5. Collect preceding context: up to 3,000 characters of preceding text, with bounded lookback for a prior Markdown heading or continued table header. This is contextual assistance, not an additional evidence window.
6. Estimate request count and create phase/request progress tracking. The estimate is revised when the actual review plan is known.

**Output:** Ordered evidence-mapped source windows, immutable run settings, source-window manifest, contextual lookup information and planned requests.

**Configuration:** Code defaults are semantic windows of 6,000 characters, 600-character overlap, 40 entity and 40 relation targets, with all optional phases enabled. The window size range is 512–40,000 characters; overlap must be nonnegative and less than half the window size. Entity/relation target values are 1–500. These are character budgets, not token budgets or page counts.

The first-window diagnostic mode is separate: it uses the first actual extraction window, the local prompt and typed validator, reports counts, and does not publish a graph. It does not execute the document-wide phases. In this implementation the diagnostic prompt does not append the extra preceding-context suffix used by full local extraction.

## 5. Phase 1 — Concurrent local extraction

**Implementation:** `SourceSemanticExtractionEngine.extractLocal()`, `parseBatch()`, `SemanticLocalBatchExecutor`, `BatchRequestManager`.

**Input:** One source window per logical request, local extraction prompt and locator contract, preceding contextual text, configured extraction targets.

**Purpose:** Build a first-pass inventory of entities and explicit relationships contained within each source window. This is the only concurrent LLM phase in the current pipeline.

**Logic:**

1. Load and freeze the local prompt template and locator contract for the run. Construct each prompt using the actual window ID and its mapped source slices.
2. Submit one detached callable per window through `SemanticLocalBatchExecutor`, which adapts the existing `BatchRequestManager` scheduler. Services settings supply the maximum in-flight requests, request launch delay and timeout. Virtual worker threads bridge the managed asynchronous REST request to the engine's synchronous responder.
3. Bind each complete response directly into `SourceSemanticExtractionResponse`. Validate each returned entity and relation individually (see Section 11).
4. Recover missing endpoint mentions when a valid relation identifies an entity not already present in the batch's typed inventory. Use the relation's reported evidence for that recovered mention. Infer an omitted or `OTHER` kind only when exactly one non-`OTHER` kind is already known for the same normalized name; otherwise retain `OTHER` or preserve explicit conflicting kinds separately.
5. Return immutable `Parsed` results from workers. Completion may be out of order, but the coordinator waits for the local phase to finish successfully and aggregates in original source-window order. No shared mention/claim mutations occur in worker threads.
6. Run `reconcileOtherKinds()` and `normalizeClassificationKinds()` across the assembled local candidates. Upgrade unresolved `OTHER` only when exact-name evidence agrees on one known kind. Normalize `INSTANCE_OF` objects and both `SUBCLASS_OF` endpoints to `CLASS`; do not silently recast independently used individuals or invent classification relationships.

**Output:** Initial document-wide mention and claim collections, with source locators and `LOCAL` extraction-stage markers. These are provisional records, not yet consolidated graph entities or unique assertions.

**Concurrency/failure behavior:** Local requests have zero scheduler-managed retries in this baseline. A fatal request/JSON/contract failure aborts the local phase, stops queued work and interrupts outstanding workers. The manager allows a 10-second outer grace beyond the configured request timeout; the REST responder retains its own timeout and grace. No partial graph is published. Successful completed records are merged only at the successful phase barrier.

## 6. Phase 2 — Initial identity reconciliation

**Implementation:** `nameCatalog()`, `resolveIdentities()`, `explicitEquivalence()`, `anchor()` in `SourceSemanticExtractionEngine`.

**Input:** The normalized local mention/claim inventory and the original source windows.

**Purpose:** Identify explicit alternative names for the same entity before document-wide relationship discovery. This is a narrow alias-resolution pass, not unrestricted clustering or fuzzy entity merging.

**Logic:**

1. Build an inventory of distinct typed names from mentions and relationship endpoints, including associated source window and reported quotation.
2. Send a single bounded identity prompt containing at most 180 catalog entries. The prompt asks for explicit equivalence proposals and source quotations, rather than supplying the full source document.
3. Deserialize the result as `SourceSemanticIdentityResponse`. Each alias proposal contains `alias`, `canonical`, `kind`, `windowId`, and `quote`.
4. Require both names to exist in the supplied typed catalog. Reject self-equivalences, unknown identities, conflicting or chained alias proposals, and unsupported kinds.
5. Require an explicit two-name equivalence signal, such as an acronym expansion, adjacent parenthetical alternative name or a phrase like “also known as”. The quote must actually match source text through the conservative anchoring mechanism. Bounded whitespace recovery is supported; ambiguity is not treated as evidence of identity.
6. Store accepted `SupportedAlias` records. Use these mappings when selecting and presenting canonical typed names to later phases and when constructing final graph nodes. Retain the alias evidence separately.

**Output:** Source-verified alias mappings plus rejection statistics. This phase does not create new factual relationship predicates or replace the original local mention list wholesale.

**Known coverage limitation:** Only the first bounded catalog entries are submitted in this request. Catalog entries beyond the request limit are not examined by the initial LLM alias pass; omitted names are counted in the extraction diagnostics. M3A considers retained linking/enrichment identities in the late inventory. Bounded candidate retrieval cannot guarantee all aliases or homonyms are resolved. Cross-kind conflicts remain separate.

## 7. Phase 3 — Context-aware document linking

**Implementation:** `batchContext()`, `linkingPrompt()`, `parseBatch()`, and the document-linking loop in `extractRun()`.

**Input:** Current mention/claim inventory, accepted aliases, primary source window and bounded document context.

**Purpose:** Recover relationships missed during isolated local extraction and connect entities across source windows without supplying the entire document or an unbounded catalog to every request.

### 7.1 Context selection algorithm (also used by review and enrichment)

- Build a typed catalog from all accumulated mentions and relationship endpoints, applying known aliases for context presentation. Track each identity's observed source windows.
- Seed relevance with identities associated with the primary window or whose names occur literally in it. For review, always include the selected claims' typed endpoints.
- Find neighboring claims sharing seed identities or belonging to the primary window. Prefer selected-endpoint adjacency, then same-window claims, then other related claims; prefer hierarchical relationships within these priorities.
- Add bounded lexical candidates using shared meaningful name tokens. Lexical similarity and graph adjacency are retrieval signals only, not proof of alias equivalence or factual relationships.
- Rank entities: required review endpoints, primary seeds, neighbors, then lexical candidates. Target 80 entities, preserving required review endpoints even if the target is exceeded. Allow at most 12 lower-ranked lexical candidates. Each context entry includes a stable hash-based `entityRef`, name, kind and up to eight observed window IDs.
- Supply up to 40 neighboring claims whose endpoints are represented in the chosen catalog. Include up to 4,000 characters of related source excerpts from other windows, selected around literal endpoint occurrences and available block boundaries. Add preceding heading/table/text context.
- Do not treat context-only snippets, catalog entries or existing assertions as independent evidence for a new assertion. The prompt identifies the actual supplied source windows separately.

These are bounded heuristic retrieval rules, not embedding search, UMAP, vector-database retrieval, or a second learned identity model.

### 7.2 Linking requests and aggregation

1. Visit every source window sequentially, even when local extraction produced no claims for that window. Later windows can receive context from earlier accepted linking results.
2. Build a linking prompt from the primary source payload, relevant typed inventory, neighboring claims and supplemental context/locator contracts.
3. Deserialize and validate the returned extraction DTO. Reuse known typed identities where appropriate and allow new source-supported relationship endpoints. Use verified aliases for context and typed-name comparison. With late identity enabled, retain original observed linking endpoint and mention names for the later pass; without it, retain the previous canonical substitution behavior.
4. Reject self-relationships found after alias resolution in this phase. Append valid claims with `DOCUMENT_LINKING` stage metadata.
5. Retain returned mentions that correspond to accepted linking endpoints; do not automatically add unrelated standalone linking mentions. Update the catalog and counters for new identities, relationship candidates and hierarchical candidates.
6. Track initial catalog identities that never appeared in any linking request. This is a different diagnostic from names omitted by the initial identity pass.

**Output:** Expanded candidate relationships and associated mentions, ready for semantic review. Linking diagnostics report candidate claims, hierarchical candidates and newly introduced typed identities. These are pre-deduplication counts, not final unique edge counts.

## 8. Phase 4 — Semantic review

**Implementation:** `reviewBatches()`, `reviewPrompt()`, `applyReview()`, `reviewAssertionKey()`.

**Input:** All currently accumulated claims from local extraction and document linking, after classification-role normalization, with relevant typed context and source windows.

**Purpose:** Ask the model to critique specific already-extracted claims, rather than freely discover another set of relationships. The review proposes changes; Java decides whether a proposal meets the contract. This is not human verification.

### 8.1 Review planning

1. Assign stable run-local IDs `c1`, `c2`, etc. to the candidate claims at the start of review. Keep an ID-to-claim working map and a snapshot of each selected batch.
2. Partition by primary source window. Prioritize hierarchical claims, then other claims. Within a tier, prefer claims sharing typed endpoints.
3. Use a target of up to 30 selected claims and an estimated 14,000-character selected-claim context budget per batch. The character budget is a heuristic, not the full prompt size; a first claim may exceed it. These rules can yield smaller batches.
4. Include the actual source windows necessary for the selected claims' evidence. Optionally include an additional related full source window when combined source text is within 32,000 characters. The latter is a conditional inclusion threshold, not an absolute full-prompt ceiling.
5. Include selected endpoints and related context using the shared context-selection algorithm. Each original eligible claim must be assigned exactly once. Fail if assignment is incomplete. Adjust the estimated total request count to the actual number of review batches (IDs such as `w12:r2`).

### 8.2 Review actions

The typed `SourceSemanticReviewResponse` carries `actions[]`.

| Action | Applied behavior |
|---|---|
| `CORRECT` | Replace the selected claim's subject, predicate and/or object with an explicitly proposed typed assertion. Validate the entire proposal before mutation. Preserve the prior assertion and evidence in the audit, mark its assertion key retired, and use the new evidence locator/quote or valid same-window original evidence. The replacement remains `UNREVIEWED`. |
| `REMOVE` | Remove the selected claim from the working set and record its retired assertion key and original evidence in the audit. The entity inventory is not automatically pruned. |
| `FLAG` | Record an advisory concern. The claim remains present and receives `llmReviewFlagged` metadata if it survives the review. |
| `MERGE_ENTITY` | Record a typed identity-merge suggestion in the audit. Do not perform the merge. |

Before committing an action, validate its action type, selected/current claim ID, evidence window, optional supplied passage locator, reason, and applicable endpoint/predicate constraints. Corrections must use known typed endpoints present in the request, preserve classification-role requirements, avoid self-relationships and actually change the assertion. A cross-window correction requires a new reported quote. A missing passage may retain valid window-only evidence; an explicitly invalid passage is rejected.

One terminal action (`CORRECT` or `REMOVE`) may modify a claim version. Repeated/conflicting terminal proposals, stale IDs and duplicate flags are rejected. Invalid actions do not consume the terminal slot or mutate the claim. Flags are attached only after terminal actions have been processed. No arbitrary new claims or automatic semantic identity merges are allowed by review.

**Output:** Revised working claims, accepted action audit, stable rejection reasons, flagged claims and retired assertion keys. Review batches are sequential, so later context may reflect earlier accepted changes.

**Review diagnostics:** Report request counts, eligible and assigned claims, returned actions, accepted actions by type and rejected actions by controlled reason. A claim assigned to review is not necessarily correct or individually approved; the reviewer may return no action. All retained claims remain `UNREVIEWED`.

## 9. Phase 5 — Targeted hierarchy enrichment

**Implementation:** `enrichmentPrompt()`, `batchContext()`, `parseBatch()`, hierarchy-enrichment loop in `extractRun()`.

**Input:** Original source windows; the current post-review mention/claim inventory; verified aliases for context; retired assertion keys.

**Purpose:** Make conceptual hierarchy explicit where the source supports it, while preserving functional and dependency connections where appropriate. Enrichment is a source discovery pass, not a layout algorithm or artificial tree generation step.

**Logic:**

1. Process each primary source window sequentially. Retrieve current typed neighbors and source context with the same relevance algorithm used by linking.
2. Ask the model to identify supported taxonomy (`SUBCLASS_OF`), classification (`INSTANCE_OF`), composition/membership (`PART_OF`) and relevant factual connections. The prompt prioritizes real source structure, avoids treating plans as realized outputs and discourages unrelated standalone identities.
3. Bind and validate the same typed extraction response as local extraction/linking. Preserve valid evidence window locators and recover relationship endpoints when necessary.
4. Compare each proposed assertion against the exact canonical assertion keys retired by semantic review. Skip matches so a previously removed or corrected assertion is not reintroduced in identical form. This protection is exact-key based, not a general contradiction detector; a paraphrase, different typed identity or different predicate can still escape it.
5. Reject same-name/same-kind self-relationships in the enrichment loop. Append accepted claims with `HIERARCHY_ENRICHMENT` metadata. Preserve valid enrichment mentions, including standalone mentions, and count new identities without an accepted enrichment relationship.
6. On a `JsonParseException` in enrichment only, make at most one additional request for the same logical batch with explicit JSON-format reinforcement. No mutation has yet occurred for that batch. Other contract failures, transport failures and explicitly token-truncated responses are not retried by this mechanism. A second syntax failure aborts the run.

**Output:** Enriched candidate mention/claim collections. Enrichment diagnostics report accepted candidate claims, skipped retired assertions, new identities, new identities without accepted enrichment relationships and additional syntax-retry attempts.

These assertions do not receive subsequent LLM semantic relationship review; 3B is deferred. They participate in the enabled late identity pass and deterministic validation.

### 9.1 Milestone 3A — Late identity reconciliation

`LateSemanticIdentityReconciler` inventories every retained mention and both endpoints of every retained claim after final kind/classification normalization. An occurrence group is the normalized observed name, kind, source window, passage and reported quote. Exact literal source occurrences recovered at identical original passage offsets across phases/overlapping windows are represented once for candidate retrieval; evidence-bearing input records remain intact. Locatable contexts use a bounded actual source excerpt and marked literal name position. A nonunique/unlocatable name is not guessed.

Same-name candidates use representative/adjacent comparisons. Cross-name candidates use indexed name tokens, acronyms and explicit source co-mentions, with bounded postings and ranked candidates. Requests contain up to 16 independent pairs and an estimated 30,000-character data target. Candidate omissions, missing contexts, and represented occurrences are counted. This is heuristic coverage, not exhaustive pairwise review.

`knowledgeGraphLateIdentityPrompt.txt` and `SourceSemanticLateIdentityResponse` provide `MERGE`, `DISTINGUISH` and `FLAG`. Validate supplied pair/occurrence references, compatible kinds, exact supporting quotes covering the marked name, and explicit alias equivalence or distinctive source scopes. Reject conflicting assignments. Identical source occurrences and consistent source-anchored scope assignments can consolidate deterministically; distinct-scope decisions constrain merges. A new merge may not make previously distinct relationship endpoints self-related. Document-local alias merges are deferred if their typed buckets contain unresolved contextual ambiguity or unlocatable occurrences. This conservative policy may leave genuine aliases fragmented; source quotes do not independently prove the model's semantic interpretation.

The builder consumes the occurrence-to-identity overlay directly. Contextual splits have deterministic scope discriminators (or source-occurrence signatures for provisional/conflicting scopes) and can share the same display name without collapsing. Unassigned occurrences of a supported split stay provisional rather than being attached to a guessed scope. `identityContextScope`, `identityContextDiscriminator`, `identityContextProvisional` and `identityContextReviewRecommended` describe applicable nodes; graph provenance retains decision audit and evidence references. Original endpoint evidence remains associated with the resolved nodes and edges. Unassignable initial alias evidence and unresolved self assertions remain in audit, without ghost nodes or fabricated self links. The graph schema and catalog are unchanged.

Limitations: the existing extraction DTO has only names and one quote per assertion; two identical endpoints in the same reported context cannot always be distinguished. Prior review removals, exact retired-assertion suppression and earlier kind normalization cannot be undone by this late pass. Disabling semantic review is useful when measuring the contribution of identity resolution alone. No retries or later-phase concurrency are introduced.

## 10. Phase 6 — Existing final graph construction

**Implementation:** `SourceSemanticExtractionEngine.extractRun()` final normalization; `SourceSemanticGraphBuilder.build()`; `GraphSemanticValidator.validate()`; `SemanticGraphInitialLayout.assign()`.

**Input:** All retained mentions and claims after enabled discovery/review phases, accepted initial aliases, optional late identity overlay, source snapshot, model ID and diagnostics.

**Purpose:** Convert provisional records into a canonical directed graph that can be consumed by Trinity's Context Graph viewer. This operation already exists in the current pipeline and is deterministic Java processing, not an additional LLM request.

### 10.1 Final normalization and identity materialization

- Repeat `reconcileOtherKinds()` across all accumulated records and repeat classification-kind normalization. This can upgrade unambiguous `OTHER` references using newly available evidence. Explicit conflicting kinds are not silently merged.
- Apply the source-verified alias mappings. Compute the typed name key from normalized name plus kind. Normalization uses Unicode NFKC, typographic quote normalization, whitespace consolidation, case folding and removal of matching outer quotes; internal qualifiers are retained.
- With late identity disabled, construct one node per document-local normalized typed identity. With it enabled, use the resolved contextual identity overlay; unchanged name/kind identities retain their structural IDs. Split identities add a scope or source-occurrence discriminator to the ID. Merged/split identities and affected edge IDs may change. Preserve observed spelling variants, mention evidence IDs and known source window IDs. Attach kind labels, source document metadata and review recommendations for conflicts and unresolved `OTHER` kinds.
- Materialize relationship endpoints as real graph nodes even when they were not separately returned by the model. With late identity disabled this remains typed-key identity resolution. With it enabled, contextually distinguished endpoint occurrences remain separate; heuristic candidate omissions can still leave conflation unresolved.

### 10.2 Canonical assertion materialization

- Canonicalize the predicate and enforce `CLASS` endpoint roles. Convert each retained subject–predicate–object record into a typed `GraphEdge` and `GraphRelationship` with stable assertion ID.
- Collapse exact duplicate assertions across source windows and extraction stages. Canonicalize the order of endpoints for symmetric `CONNECTED_TO` only. Keep distinct predicates between the same pair of nodes and preserve the direction of other predicates.
- Merge distinct evidence IDs, supporting extraction-stage labels, source window IDs and advisory review flags into the retained edge. Its primary `extractionStage` is the first contributing assertion; `supportingExtractionStages` captures additional contributing phases.
- Preserve alias evidence separately. Set the assertion origin to `SOURCE_ASSERTED` to represent attributed source statements, not certified truth. Set relationship `reviewStatus` to `UNREVIEWED`, including reviewed/corrected and enriched assertions.

### 10.3 Evidence and hierarchy indexing

- Build `GraphEvidence` records and deduplicate them by structural evidence keys. Retain the evidence associations on nodes and relationships.
- Assign explicit hierarchy scope IDs for taxonomy (`SUBCLASS_OF`), classification (`INSTANCE_OF`) and composition (`PART_OF`) keyed to the source document. Other predicates are not assigned a hierarchy scope merely because they are structural or highly connected.
- Produce schema-version-2 `GraphDirectedCollection`, containing nodes, edges, evidence and `GraphRunProvenance`. The catalog is fixed; the graph registers no arbitrary model-proposed predicate definitions.

### 10.4 Strict validation and initial coordinates

- Run `GraphSemanticValidator` in `STRICT_TYPED` mode. Validate graph/evidence/identity references and supported predicate semantics. Contract errors fail construction. If the only error-severity issues are `HIERARCHY_CYCLE`, the builder records warnings rather than deleting independently evidenced assertions or failing solely on those cycles. This is not a guarantee that every graph is acyclic.
- Run `SemanticGraphInitialLayout.assign()`: build undirected adjacency, find connected components, order components deterministically, and assign component grid centers and golden-angle-like radial placements, ordered by node degree and ID. These are initial view coordinates; no semantic assertion is created or modified by layout. Context Graph can apply its own Euclidean/hyperbolic layouts later. The engine passes its cancellation supplier to graph construction and initial layout; legacy standalone builder overloads retain their original non-cancelling behavior.
- Append run parameters, source window manifest, rejection and fallback counters, review audit, batch summaries and actual request counts. Reject an empty relationship graph rather than report successful knowledge extraction with no canonical relationships.

**Output:** A complete typed, validated graph. No LLM is involved in this phase. No automatic graph file is written by the extraction engine.

## 11. Shared LLM response handling and evidence policy

These mechanisms apply to the relevant model phases, rather than representing additional sequential pipeline stages.

### 11.1 Transport and prompt management

`HyperdrivePane` captures the selected model, reasoning effort and service timeout for the run. It constructs `ChatCompletionsInput`, adds the prompt as a text user message, disables streaming, and uses `RestAccessLayer.requestManagedChatCompletion()`. The semantic extraction path does not impose its own `max_tokens` or temperature override. The provider applies its defaults. Response handling uses the first choice's visible message content (with text fallback); it records finish reason, available usage counts, visible/reasoning character counts and elapsed time. A `length` finish reason causes `OutputTruncatedException`; nonempty finish reasons other than `stop`, missing choices and empty visible output also fail. Reasoning content is not the graph extraction payload.

`Prompts` loads the external `services` prompt when available, otherwise the bundled resource under `src/main/resources/edu/jhuapl/trinity/prompts/`. Local uses the extraction prompt plus locator contract; linking/enrichment use their respective prompts plus locator and context contracts; review uses the review contract and prompt plus locator/context contracts; identity uses its identity prompt. Late identity uses its separate pairwise prompt and typed response without supplemental discovery contracts or syntax retry. The recovery prompt resource exists, but is not the normal local retry path in this baseline. Prompt overrides must remain synchronized with the DTO contracts.

### 11.2 Typed Jackson deserialization

`SemanticResponseJackson` is a dedicated, preconfigured mapper for these semantic LLM response records. `readResponse()` strips whitespace, an optional leading `<think>...</think>` wrapper and a recognized fenced JSON wrapper, then calls `RESPONSE_MAPPER.readValue(body, responseType)`. It does not manually traverse `JsonNode` objects. Outbound prompt JSON is serialized separately with an ordinary mapper.

The binding strategy tolerates missing/unknown properties, null fields and single records where arrays are expected. Custom string deserialization converts incompatible non-string values to `null` without manufacturing names or predicates. Non-object list members become null slots so the semantic validator can reject them individually. Missing collections are treated as empty and reported. Invalid root shape, malformed syntax, incomplete JSON and trailing tokens can still fail the response; field tolerance is not JSON repair or unrestricted structural coercion.

The discovery DTO uses the following shape (illustrative placeholder data, not a real extraction result):

```json
{
  "entities": [
    {"name":"Example module","kind":"SYSTEM","windowId":"w1","passageId":"p1","quote":"Example module"}
  ],
  "relations": [
    {"subject":"Example module","subjectKind":"SYSTEM","predicate":"PART_OF","object":"Example platform","objectKind":"SYSTEM","windowId":"w1","passageId":"p1","quote":"The platform includes the example module."}
  ]
}
```

`blockId` is an optional locator field on both entity and relation records. Predicate and entity kind values remain strings until semantic validation. Names, endpoints and predicates are never inferred from arbitrary numeric or object values. The configured entity/relation counts are soft prompt targets, not acceptance limits. A separate 2,000-record safety ceiling applies independently to each entity/relation collection and to alias/review-action collections. Over-ceiling responses fail; they are not silently truncated. Local defaults target 40/40, linking and enrichment use a relation target of 40 and validation diagnostics allow an entity target up to twice the relation target at those settings. The review prompt requests at most 40 actions, and the identity prompt is bounded by its supplied catalog.

### 11.3 Semantic record validation and source attribution

- Reject invalid names/endpoints (nonempty, at most 160 characters), unsupported/unmappable predicates and unknown explicit source window IDs. Normalize recognized predicate spellings through the finite catalog. A missing window ID may resolve to the sole supplied window; an explicitly invalid ID is not silently replaced.
- Resolve a reported passage using window-local `pN` tokens, actual passage IDs or a valid consistent source block locator. With no explicit locator, resolve the passage only when the window contains one distinct original passage. If the passage remains unresolved but the evidence window is known, retain a window-only record. Never fabricate a passage ID or exact location.
- Keep reported quotations as supplied (empty if missing) with offset `-1`. Ordinary extracted entity/relation quotes are **not** independently source-text matched. A source window or passage assignment identifies the requested provenance context, not proof of the quotation or its interpretation.
- Reject invalid individual records and retain otherwise valid records. If a nonempty discovery payload returns records but every one is rejected, treat this as a fatal response-contract failure rather than silently validate an empty result. An explicitly empty discovery response can be valid for a window with no extracted information.

| Evidence method | Meaning |
|---|---|
| `LLM_REPORTED_QUOTE_UNVERIFIED` | Known original passage; model-reported quote; no verified quote offsets. |
| `LLM_REPORTED_WINDOW_QUOTE_UNVERIFIED` | Known source window; unresolved passage; no verified page, block or quote offsets. |
| `LLM_QUOTE_MATCHED` | Matched source quotation, used by conservative explicit alias anchoring in the current semantic path. May retain exact coordinates if supported by the source snapshot. |

Offsets, when verified, refer to canonical extracted text in UTF-16 code units, not original PDF file byte positions or glyph coordinates. Do not infer page numbers from Markdown or a passage index. The window manifest maps windows to original passage slices; it is not a mapping of each reported quote to a verified exact span.

## 12. Phase 7 — Graph publication, progress and failure handling

**Implementation:** `HyperdrivePane`, `KnowledgeGraphExtractionPane`, `SemanticExtractionProgress`, `SemanticLocalBatchExecutor`.

The full extraction runs in a JavaFX `Task` on a background coordinator thread. Local network/validation work is scheduled separately. `SemanticExtractionProgress` tracks phase and batch state: queued, active, response received, validated, failed, aborted/cancelled and retry attempts as applicable. Receiving a response is not the same as validating it. Progress is phase-aware, and total planned batches are updated once review partitioning is known. The existing GUI progress indicator and result summary are updated through JavaFX-safe callbacks.

On successful task completion, `HyperdrivePane` stores the complete result as `lastExtractedKnowledgeGraph`, updates the extraction results pane, fires `GraphEvent.NEW_GRAPHDIRECTED_COLLECTION`, and fires `ApplicationEvent.OPEN_CONTEXT_GRAPH`. The existing viewer renders the collection; no intermediate candidate lists are published as a graph. Graph JSON export is a separate user action.

A fatal failure or user cancellation terminates the run without publishing a new partial graph. Outstanding managed REST requests are cancelled/interruptible through the task/worker lifecycle. The implementation logs diagnostic counts, phase/batch identifiers, timings, exception category/location and controlled rejection reasons rather than deliberately logging raw source text, prompts, raw model responses, credentials or endpoints. It does not create automatic diagnostic snapshots or checkpoint files. Explicit phase checkpoints are available through user-selected file save/load actions. Audit reasons and reported quotations are graph data; they are not equivalent to sanitized logging.

Recovery behavior in the documented implementation:

| Condition | Handling |
|---|---|
| Invalid individual record in otherwise usable response | Reject/count record; retain valid records. |
| Missing/invalid discovery passage but known window | Preserve window-only attribution. |
| All records rejected in nonempty discovery response | Abort. |
| Local JSON syntax/binding failure | Abort; no automatic retry. |
| Initial/late identity, linking, or review fatal response failure | Abort; no automatic retry. |
| Enrichment `JsonParseException` | One additional request for that logical batch; abort if unsuccessful. |
| Token-limit termination, transport failure or cancellation | No semantic syntax-retry recovery. |
| Final graph validation failure | Abort, except the documented hierarchy-cycle-only handling. |

## 13. Request-count model and diagnostics

For N windows, with document-wide analysis, review and enrichment enabled and N > 1, the current planned total is:

`N local + 1 initial identity + N linking + R review + N enrichment + A late identity = 3N + 1 + R + A`

`R` is determined after local/linking extraction; `A` is determined after enrichment and final kind normalization from actual late candidate batches. Initially each is estimated as N when enabled; actual counts replace the estimates independently. Disabled phases contribute zero, and the total is final only after all enabled dynamic planning is complete. Initial identity/linking contribute zero in single-window runs. Additional enrichment JSON attempts are counted separately from successful logical batches. There are no LLM requests in window planning, final normalization, graph building or layout.

### Interpreting extraction diagnostics

Use the extraction summary and graph provenance to assess a run independently of the input domain. The following metrics are useful for development and regression analysis.

| Diagnostic group | Metrics and interpretation |
|---|---|
| Request execution | Source windows, validated logical batches, actual network attempts, additional enrichment retries, cancellation or failure state. Request counts are not elapsed-time measurements. |
| Coverage | Input passages, source-window manifest, eligible/assigned review claims, omitted identity catalog entries and linking catalog coverage. Processing all windows does not establish complete extraction of every fact. |
| Candidate discovery | Mentions, candidate claims, recovered endpoints, new identities and hierarchical candidates by phase. Candidate counts are not final unique graph counts. |
| Semantic review | Returned actions, accepted corrections/removals/flags/merge suggestions, rejected actions and rejection reasons. Assignment to review does not imply factual approval. |
| Identity consistency | Conflicting kinds, unresolved kinds, accepted aliases and formatting-variant consolidation. Name similarity does not by itself establish identity equivalence. |
| Enrichment | New claims, retired assertions skipped, new identities and standalone enrichment identities. |
| Final graph structure | Unique entities, retained edges, duplicate assertions consolidated, predicate/family counts, hierarchy edges, connected components and isolated entities. |
| Evidence attribution | Reported evidence records, unresolved passage fallback counts and evidence reference integrity. Window- or passage-level attribution does not establish exact quotation accuracy. |

Compare equivalent configurations and source revisions when evaluating regression behavior. Token usage and request durations should be assessed using available transport and progress diagnostics. Counts alone do not establish extraction precision, recall, factual accuracy or useful semantic connectivity. Evaluating those properties requires an appropriate reference or source-level review. Use synthetic fixtures or public, appropriately licensed material for examples and repository documentation.

## 14. Developer navigation map

Paths are relative to `src/main/java/edu/jhuapl/trinity/` unless stated otherwise.

| Class or resource | Location and entry points |
|---|---|
| `HyperdrivePane` | `javafx/components/panes/HyperdrivePane.java` — run configuration, managed chat responder, JavaFX task lifecycle and publication. |
| `KnowledgeGraphExtractionPane` | `javafx/components/panes/KnowledgeGraphExtractionPane.java` — settings, diagnostics, progress and result summaries. |
| `SourceSemanticExtractionEngine` | `data/graph/construction/source/SourceSemanticExtractionEngine.java` — `extract()`, `extractRun()`, `batches()`, `parseBatch()`, `batchContext()`, `resolveIdentities()`, `reviewBatches()`, `applyReview()`, `readResponse()`. Primary pipeline orchestrator. |
| `KnowledgeGraphExtractionConfig`, `SourceDocumentSnapshot`, `SourceDocumentIdentity` | `data/graph/construction/source/` — immutable inputs and structural ID helpers. |
| `SemanticLocalBatchExecutor`, `BatchRequestManager` | `javafx/components/hyperdrive/` — existing local scheduling bridge and dispatcher. |
| `SemanticExtractionProgress` | `data/graph/construction/source/` — synchronized phase/request state. |
| `SemanticResponseJackson`, `SourceSemanticExtractionResponse`, `SourceSemanticIdentityResponse`, `SourceSemanticReviewResponse`, `SourceSemanticLateIdentityResponse` | `data/messages/llm/` — dedicated typed LLM response binding and contracts. |
| `LateSemanticIdentityReconciler`, `LateSemanticIdentityResolution` | `data/graph/construction/source/` — occurrence inventory, pair planning, validated decisions and identity overlay. |
| `SourceSemanticGraphBuilder` | `data/graph/construction/source/SourceSemanticGraphBuilder.java` — `build()`, `nameKey()`, `normalizeName()`, `evidence()`. Canonical graph materialization. |
| `GraphSemanticCatalog`, `GraphSemanticValidator`, `GraphEvidence` | `data/graph/semantics/` — finite ontology, typed validation and evidence. |
| `GraphDirectedCollection`, `GraphNode`, `GraphEdge`, `GraphRelationship` | `data/graph/` — exported graph objects. |
| `SemanticGraphInitialLayout` | `data/graph/construction/source/` — deterministic initial placement. |
| `Prompts` and external prompt overrides | Prompt loader and bundled resources under `src/main/resources/edu/jhuapl/trinity/prompts/`; external files under `services/`. |

Prompt files relevant to the current path: `knowledgeGraphExtractionPrompt.txt`, `knowledgeGraphIdentityPrompt.txt`, `knowledgeGraphLinkingPrompt.txt`, `knowledgeGraphReviewPrompt.txt`, `knowledgeGraphEnrichmentPrompt.txt`, `knowledgeGraphLateIdentityPrompt.txt`, `knowledgeGraphLocatorContract.txt`, `knowledgeGraphContextContract.txt`, and `knowledgeGraphReviewContract.txt`. The supplemental contracts are combined with existing prompts, not submitted as separate model requests.

## 15. Current limitations and architectural boundaries

The following are design limitations of the current implemented baseline, not newly introduced changes:

1. The initial alias reconciliation examines a bounded 180-entry inventory; identities discovered later are outside that LLM pass.
2. Exact normalized name plus kind can conflate homonymous components and leave aliases fragmented. Late reconciliation addresses candidate cases, but cannot reconstruct discarded/ambiguous source occurrences or guarantee exhaustive resolution.
3. Semantic review sees local/linking claims, not the new enrichment claims. The retired-key mechanism prevents exact reintroduction but cannot replace a complete post-enrichment review.
4. Source grounding is mostly reported attribution, not quote verification. Table/diagram evidence can be misinterpreted by the model; prompt contract and graph validation do not establish factual accuracy.
5. Linking, review, enrichment and late identity remain sequential; phase-level resume is implemented in the M3C/M3D source delta. There is no individual-request restart or later-phase concurrency.
6. Successful run publication is all-or-nothing. Tolerant field binding does not repair incomplete JSON or guarantee future runs finish.

The existing deterministic graph builder remains the final construction stage. M3.0/3A has the limited runtime evidence described above; M3C/M3D awaits integrated verification. Final semantic review (3B) is deferred, not implemented. Later-phase concurrency is future Milestone 4 work. Any future review reordering must account for the current enrichment dependency on retired assertion keys.

## 16. Documentation scope and companion references

This reference describes the semantic extraction implementation with typed Jackson response handling. It distinguishes implemented behavior from possible future improvements. Review this guide against the repository source when changing phase order, request contracts, graph semantics or configuration defaults. The guide contains illustrative examples, not production extraction results or a claim of source-level factual verification.

- [Semantic Pipeline Prompt Mapping](Trinity-Semantic-Pipeline-Prompt-Mapping.md)
- [Semantic Predicate Design](Trinity-Semantic-Predicate-Design.md)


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

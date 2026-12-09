# Trinity XAI — Semantic Extraction Prompt-to-Phase Mapping

**Implementation:** Semantic extraction with typed Jackson response deserialization; M3.0/3A mechanically runtime exercised; accepted merge/distinction not demonstrated. M3C/M3D source delta prepared, integrated build/runtime pending. 3B deferred.

This companion to the current semantic pipeline developer guide documents which prompt resources are used in each phase, how LLM requests are assembled, and which Java response classes handle the results. It describes the implemented pipeline and its current phase ordering.

## 1. Primary prompt mapping

| Pipeline phase | Primary prompt file | Request frequency |
|---|---|---|
| Source preparation | None | Deterministic Java processing |
| Local extraction | `knowledgeGraphExtractionPrompt.txt` | One per source window |
| Initial identity reconciliation | `knowledgeGraphIdentityPrompt.txt` | One bounded catalog request |
| Document linking | `knowledgeGraphLinkingPrompt.txt` | One per source window |
| Semantic review | `knowledgeGraphReviewPrompt.txt` | One per claim batch |
| Hierarchy enrichment | `knowledgeGraphEnrichmentPrompt.txt` | One per source window |
| Late identity reconciliation | `knowledgeGraphLateIdentityPrompt.txt` | One per bounded candidate-pair batch |
| Final graph construction | None | Deterministic Java processing |
| Graph publication | None | JavaFX event processing |

The current pipeline uses six primary task prompts and three supplemental contract prompts. An additional recovery prompt is available but is not actively invoked by the current pipeline. Supplemental contracts are combined with the primary task prompts; they do not generate separate LLM requests.

For `N` source windows with document-wide analysis, semantic review and hierarchy enrichment enabled and `N > 1`, the full planned request count is `3N + 1 + R + A`, where `R` is the optional semantic review batch count after linking and `A` is the optional late identity pair-batch count after enrichment/final normalization. Both estimates are revised independently. Each optional phase has its own checkbox. Optional phase switches and single-window execution can change this total. Additional enrichment retry attempts are counted separately. Supplemental contracts do not contribute additional requests.

## 2. Supplemental contract mapping

| Contract resource | Local extraction | Identity | Linking | Review | Enrichment |
|---|:---:|:---:|:---:|:---:|:---:|
| `knowledgeGraphLocatorContract.txt` | Yes | — | Yes | Yes | Yes |
| `knowledgeGraphContextContract.txt` | — | — | Yes | Yes | Yes |
| `knowledgeGraphReviewContract.txt` | — | — | — | Yes | — |

- **Locator contract:** Defines source window and passage identifiers, evidence attribution, and fallback handling when a passage cannot be resolved.
- **Context contract:** Distinguishes primary source evidence from supplemental context, existing entities, neighboring claims, and related source excerpts. Context alone does not authorize new assertions.
- **Review contract:** Defines permitted review actions, claim identifiers, correction endpoints, evidence requirements, and action validity.

## 3. Request assembly diagram

```mermaid
flowchart TD
    S[Source preparation and window planning]
    L[Local extraction]
    I[Initial identity reconciliation]
    D[Document linking]
    R[Semantic review]
    H[Hierarchy enrichment]
    A[Late identity reconciliation]
    G[Final graph construction]
    P[Graph publication]
    S --> L --> I --> D --> R --> H --> A --> G --> P
    LP[Extraction prompt + locator contract] -.-> L
    IP[Identity prompt] -.-> I
    DP[Linking prompt + locator + context contracts] -.-> D
    RP[Review contract + review prompt + locator + context contracts] -.-> R
    HP[Enrichment prompt + locator + context contracts] -.-> H
    AP[Late identity prompt + candidate pairs] -.-> A
    classDef llm fill:#e8f0fc,stroke:#3b82f6,color:#152744
    classDef deterministic fill:#e8f6ed,stroke:#16a34a,color:#153b25
    class L,I,D,R,H,A llm
    class S,G,P deterministic
```

Solid arrows represent phase order in the full document-wide extraction path. Dashed arrows represent prompt resources supplied to the corresponding phase. The local requests execute concurrently; the subsequent LLM phases execute sequentially in this baseline.

### Request inputs and typed outputs

| Phase | Combined prompt resources | Dynamically injected data | Jackson response class |
|---|---|---|---|
| Local extraction | Extraction + Locator | Primary source window, entity kinds, predicate catalog, extraction targets, preceding context | `SourceSemanticExtractionResponse` |
| Identity reconciliation | Identity | Bounded entity mention catalog with names, kinds, window IDs and quotations | `SourceSemanticIdentityResponse` |
| Document linking | Linking + Locator + Context | Primary window, relevant entity catalog, existing claims, related context | `SourceSemanticExtractionResponse` |
| Semantic review | Review contract + Review + Locator + Context | Selected claims, supporting source windows, typed endpoints, neighboring context | `SourceSemanticReviewResponse` |
| Hierarchy enrichment | Enrichment + Locator + Context | Primary window, accumulated entities, relationships, related context | `SourceSemanticExtractionResponse` |
| Late identity | Late identity prompt only | Bounded occurrence pairs with observed/canonical names, kinds, marked literal source locations, excerpt, reported quote and relationship hints | `SourceSemanticLateIdentityResponse` |

All four response DTOs are located in `edu.jhuapl.trinity.data.messages.llm`. The typed Jackson mapper tolerates missing or incompatible fields; semantic validation determines which records can be retained. Malformed or incomplete JSON remains a parsing failure.

## 4. Detailed prompt responsibilities

### Phase 1 — Local extraction

**Primary prompt:** `knowledgeGraphExtractionPrompt.txt`

**Supplement:** `knowledgeGraphLocatorContract.txt`

Extracts entities and relationships independently from each source window using the canonical predicate catalog.

| Template variable | Injected content |
|---|---|
| `$SOURCE_WINDOWS_JSON` | Source window and its passage slices |
| `$ENTITY_KINDS` | Supported entity kinds |
| `$PREDICATE_CATALOG` | Canonical relationship definitions |
| `$MAX_ENTITIES` | Entity extraction target |
| `$MAX_RELATIONS` | Relationship extraction target |

The default extraction targets are 40 entities and 40 relationships. These are model guidance, not hard acceptance limits. The locator contract and preceding source context are appended to the rendered prompt, and the primary source window ID is supplied explicitly.

One independent request is generated per source window. Local extraction results are validated individually and merged deterministically in source order after the concurrent phase completes.

**Response:** `SourceSemanticExtractionResponse` (`entities[]` and `relations[]`).

### Phase 2 — Initial identity reconciliation

**Primary prompt:** `knowledgeGraphIdentityPrompt.txt`

**Supplements:** None.

Identifies explicitly supported aliases among previously extracted entity names.

| Template variable | Injected content |
|---|---|
| `$MENTIONS_JSON` | Entity names, kinds, source window IDs and evidence quotations |

The request receives a bounded catalog of up to 180 entries rather than the entire document. The model returns an `aliases[]` collection. Trinity independently checks proposed equivalences against the source before accepting an alias. Similar names alone are insufficient to establish identity equivalence.

**Response:** `SourceSemanticIdentityResponse`.

### Phase 3 — Document linking

**Primary prompt:** `knowledgeGraphLinkingPrompt.txt`

**Supplements:** `knowledgeGraphLocatorContract.txt`, `knowledgeGraphContextContract.txt`.

Discovers additional relationships by reconsidering each source window in the context of previously extracted information.

| Template variable | Injected content |
|---|---|
| `$ENTITY_CATALOG_JSON` | Relevant typed entity inventory |
| `$EXISTING_CLAIMS_JSON` | Relevant previously extracted relationships |
| `$SOURCE_WINDOWS_JSON` | Primary evidence-bearing source window |
| `$PREDICATE_CATALOG` | Canonical relationship definitions |
| `$MAX_RELATIONS` | Relationship discovery target |

Unlike local extraction, document linking has knowledge of entities and relationships extracted elsewhere in the document. The locator contract, context contract, preceding source context and related source excerpts are appended. The primary source window remains the evidence-bearing scope.

**Response:** `SourceSemanticExtractionResponse`.

### Phase 4 — Semantic review

**Primary prompt:** `knowledgeGraphReviewPrompt.txt`

**Supplements:** `knowledgeGraphReviewContract.txt`, `knowledgeGraphLocatorContract.txt`, `knowledgeGraphContextContract.txt`.

Evaluates previously extracted assertions against supplied source material. This is a correction task, not another unrestricted discovery pass.

| Template variable | Injected content |
|---|---|
| `$CLAIMS_JSON` | Selected relationship claims and their identifiers |
| `$SOURCE_WINDOWS_JSON` | Evidence-bearing source windows |
| `$PREDICATE_CATALOG` | Canonical relationship definitions |
| `$MAX_ACTIONS` | Maximum requested review actions |

The model can propose four actions:

| Action | Purpose |
|---|---|
| `CORRECT` | Replace an incorrect relationship assertion |
| `REMOVE` | Remove an unsupported assertion |
| `FLAG` | Mark an assertion for further inspection |
| `MERGE_ENTITY` | Suggest an identity equivalence without automatically applying it |

The review contract is **prepended** to the primary review prompt. Locator and context contracts are appended along with relevant typed entities and neighboring claims. The default review batch targets approximately 30 claims, with a requested maximum of 40 review actions.

Proposed actions are validated before mutation of the working claim collection. Accepted changes are audited. Retained relationships remain `UNREVIEWED`, because automated LLM review is not human validation.

**Response:** `SourceSemanticReviewResponse`.

### Phase 5 — Hierarchy enrichment

**Primary prompt:** `knowledgeGraphEnrichmentPrompt.txt`

**Supplements:** `knowledgeGraphLocatorContract.txt`, `knowledgeGraphContextContract.txt`.

Discovers additional source-supported conceptual structure, particularly relationships that establish meaningful hierarchy levels.

| Template variable | Injected content |
|---|---|
| `$ENTITY_CATALOG_JSON` | Relevant accumulated entities |
| `$EXISTING_CLAIMS_JSON` | Relevant accumulated relationships |
| `$SOURCE_WINDOWS_JSON` | Primary evidence-bearing source window |
| `$PREDICATE_CATALOG` | Canonical relationship definitions |
| `$MAX_ENTITIES` | Entity discovery target |
| `$MAX_RELATIONS` | Relationship discovery target |

The prompt emphasizes `SUBCLASS_OF`, `INSTANCE_OF` and `PART_OF`, although other canonical predicates are permitted when supported by the source.

The locator and context contracts are appended. Java processing prevents exact assertions retired during semantic review from being reintroduced during enrichment.

In the current phase order, new enrichment assertions do not undergo a subsequent LLM semantic review. Post-enrichment semantic review is not implemented in the phase ordering documented here.

**Response:** `SourceSemanticExtractionResponse`.

### Phase 5A — Late identity reconciliation

**Primary prompt:** `knowledgeGraphLateIdentityPrompt.txt`. No supplemental discovery contract or separate review prompt.

`$CANDIDATE_PAIRS_JSON` supplies pair IDs and left/right occurrence refs, observed/provisional names, kinds, window and passage IDs, reported quote, source excerpt, literal occurrence offsets within that excerpt and bounded relationship hints. The model may return `MERGE`, `DISTINGUISH` or advisory `FLAG` actions; exact copied `pairId`, `leftRef`, `rightRef`, literal `leftQuote`, `rightQuote`, `leftScope`, `rightScope` and `reason` fields identify and support each proposal. Scopes are mandatory for same-provisional-identity merges/distinctions; a cross-name merge requires explicit source equivalence. Ordinary reported quotes and neighborhood hints are not independent evidence. Distinctions and merges are validated separately from binding; source anchors must cover the supplied occurrence. An empty action list is valid. No graph IDs or new predicates may be returned.

**Response:** `SourceSemanticLateIdentityResponse` (`actions[]`); registered with `SemanticResponseJackson`. The prompt is frozen for the phase and loaded through `Prompts.loadKnowledgeGraphLateIdentityPrompt()` with the normal external-first precedence. Java collects all validated proposals, applies deterministic identity decisions, and passes the overlay to the existing graph builder. No automatic retry or post-enrichment semantic review is added.

### Phases without LLM prompts

Source preparation, final graph construction and graph publication use deterministic Java processing. The existing final graph builder normalizes identities, consolidates assertions, associates evidence, assigns hierarchy scopes and constructs the graph. Publication occurs through existing JavaFX events after successful completion. No additional LLM request is needed to construct or publish the final graph.

## 5. Recovery prompt

`knowledgeGraphExtractionRecoveryPrompt.txt` is intended to request a more compact extraction response. The current pipeline does not actively invoke this resource.

The loader supports selecting it through:

```java
Prompts.loadKnowledgeGraphExtractionPrompt(true);
```

The current local extraction implementation uses:

```java
Prompts.loadKnowledgeGraphExtractionPrompt(false);
```

The hierarchy enrichment recovery mechanism instead resubmits the assembled enrichment prompt with additional JSON-formatting instructions appended programmatically. It does not use the recovery prompt resource. This inline retry instruction is an outstanding inconsistency with the external prompt management architecture.

Local JSON parsing failures do not automatically invoke the recovery prompt or trigger a retry in the documented implementation.

## 6. Prompt file locations and precedence

All ten prompt files may reside in the external `services/` directory:

```text
services/
├── knowledgeGraphExtractionPrompt.txt
├── knowledgeGraphExtractionRecoveryPrompt.txt
├── knowledgeGraphIdentityPrompt.txt
├── knowledgeGraphLateIdentityPrompt.txt
├── knowledgeGraphLinkingPrompt.txt
├── knowledgeGraphReviewPrompt.txt
├── knowledgeGraphEnrichmentPrompt.txt
├── knowledgeGraphLocatorContract.txt
├── knowledgeGraphContextContract.txt
└── knowledgeGraphReviewContract.txt
```

Bundled fallback resources reside in:

```text
src/main/resources/edu/jhuapl/trinity/prompts/
```

`Prompts.java` checks the external resource first and falls back to the bundled resource. External prompt copies must therefore be synchronized with the deployed Java implementation; updating only the bundled resources does not supersede an outdated external override.

Use the bundled prompt resources in the corresponding repository revision as the reference when updating external overrides.

## 7. Java implementation reference

The request assembly methods reside in `SourceSemanticExtractionEngine.java` under `edu.jhuapl.trinity.data.graph.construction.source`.

| Phase or responsibility | Method |
|---|---|
| Local extraction | `prompt()` / `extractLocal()` |
| Identity reconciliation | `resolveIdentities()` |
| Document linking | `linkingPrompt()` |
| Semantic review | `reviewPrompt()` |
| Hierarchy enrichment | `enrichmentPrompt()` |
| Late identity | `LateSemanticIdentityReconciler.plan()`, `accept()`, `resolve()`; phase loop in `extractRun()` |
| Shared context assembly | `contextSuffix()` |
| Typed response deserialization | `readResponse()` |

`Prompts.java` manages resource loading and template variable substitution. `HyperdrivePane.java` manages chat completion request configuration and submission through the REST access layer. `SemanticResponseJackson.java` supplies the dedicated typed response mapper.

**Scope and limitations:** The prompt contracts and phase ordering documented here describe the implementation with typed Jackson deserialization. Keep this reference synchronized with the Java request assembly code and bundled prompt resources. External overrides can change the effective prompt text; a prompt change does not alter the programmatically enforced predicate allowlist or semantic validation contract.

Companion references: [Developer Guide](Trinity-Current-Semantic-Pipeline-Developer-Guide.md) and [Semantic Predicate Design](Trinity-Semantic-Predicate-Design.md).


### Input modes and selective phase execution (M3C/M3D)

No task prompt, supplemental contract or LLM DTO changes are needed for refinement/checkpoint resume. The existing optional phase selection controls the same prompts and typed response classes. Reconstructed graph input skips local extraction, while an exact checkpoint skips all phases through its saved barrier. A zero-request rebuild uses no prompts. Previously completed requests are not counted as new attempts. Original source windows are restored or source-matched; no new evidence locators are invented. See the current pipeline developer guide for source compatibility and checkpoint format.

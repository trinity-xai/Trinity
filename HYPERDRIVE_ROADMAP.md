# Hyperdrive Roadmap

**Purpose:** Track two complementary development programs: embedding/topic analysis and source-grounded semantic knowledge graph extraction.

**Status:** Implemented baselines and proposed work are identified separately. Track A preserves the existing topic-analysis priorities; Track B describes the current semantic extraction development focus. Priorities within one track do not automatically override the other.

---

## 1. Track A — Current embedding/topic baseline

Hyperdrive now supports the following end-to-end workflow, previously verified through interactive runtime use:

1. Import text and structured JSON.
2. Configure JSON field extraction through a reusable schema-mapping profile.
3. Generate embeddings using managed text/image request workflows.
4. Discover candidate topics by clustering original N-dimensional text embeddings.
5. Inspect topic statistics, keywords, and representative passages.
6. Use an LLM to generate a topic name and short description (completion-budget limitations remain possible).
7. Merge, edit, include, or exclude candidate topics.
8. Generate landmark prototypes from selected cluster centroids.
9. Use the existing distance-based classifier to assign text chunks to the nearest valid landmark.

Sections 2–11 extend this working workflow. Future changes must preserve the accepted data-ingestion, batching, model-response, floating-overlay, event-decoupling, and landmark-similarity behavior.

## 2. Prioritization overview

| Priority | Initiative | Main value | Dependencies |
|---|---|---|---|
| P1 | Confidence-aware classification and abstention | Avoid false certainty when a chunk matches no landmark well | Existing similarity engine |
| P1 | Topic quality diagnostics | Distinguish useful semantic clusters from mathematically valid but poor clusters | Existing topic metrics and representatives |
| P2 | Topic experiment comparison | Compare clustering algorithms and parameters without losing prior results | A persistent discovery-result model |
| P2 | Hierarchical topic discovery | Move between broad categories and useful subtopics | Topic hierarchy model and UI |
| P2 | Analyst feedback and prototype refinement | Improve landmarks with human review | Stable record/topic identities and review workflow |
| P3 | Semantic search | Retrieve relevant chunks without requiring a category label | Existing embeddings and model configuration |
| P3 | Duplicate and near-duplicate detection | Detect repetition that distorts topic sizes and review | Text normalization and vector similarity |
| P3 | Richer topic representation | Improve keywords and evidence-grounded summaries | Current c-TF-IDF-style keyword ranking and chat workflow |
| Foundation | Persistent Topic Discovery Result model | Make experiments reproducible and support comparison/refinement | Needed by several P2/P3 items |

Track A recommended sequencing: implement P1 classification reliability first, then topic quality diagnostics. Introduce persistence before building substantial experiment comparison or hierarchical workflows.

---

## 3. P1 — Confidence-aware landmark classification

### Problem

The existing classifier selects the nearest valid landmark. Even when every landmark is a poor semantic match, the chunk still receives the label of the least-distant option. This can create misleading labels that appear definitive.

### Proposed capabilities

- Compute and retain the closest and second-closest landmark distances.
- Report the best-match distance and the margin between the best and runner-up.
- Support a configurable reject/abstain policy that leaves a chunk unclassified when evidence is insufficient.
- Introduce an explicit `Unclassified` result/status rather than inventing a category.
- Identify ambiguous assignments where two or more landmarks are nearly equally close.
- Provide a review list of low-confidence and ambiguous chunks.
- Keep the existing user-selected distance metric and avoid interpreting raw distance as a probability.

### Design notes

- Distance thresholds are model- and dataset-dependent. Do not choose a universal threshold without validation.
- A margin score measures separation between candidate landmarks; it is not a calibrated confidence probability.
- Validate thresholds against human-reviewed examples and show the threshold/metric used for each run.
- Preserve original labels for skipped, invalid, cancelled, or failed cases.
- Do not change the existing nearest-landmark result silently. Provide an explicit configuration or mode for abstention.

### Acceptance criteria

- A record that is close to no landmark can remain unclassified when configured to do so.
- A record almost equally close to two landmarks is flagged as ambiguous when configured.
- Existing nearest-landmark behavior remains available.
- Reports show counts for classified, unclassified, ambiguous, skipped, and failed records.
- Verification covers missing vectors, incompatible dimensions, invalid numeric values, ties, cancellations, and threshold boundaries; add unit tests only when explicitly requested.

---

## 4. P1 — Topic quality diagnostics

### Problem

A clustering algorithm can produce clusters even when the source data does not contain that many coherent semantic topics. Topic names/summaries alone cannot prove quality.

### Proposed capabilities

For each topic, provide:

- member count and proportion of the selected dataset,
- within-topic cohesion,
- distance/similarity to nearest competing topics,
- representative passages nearest to the centroid,
- examples near the cluster boundary (not only central examples),
- keyword overlap with other topics,
- warning indicators for very small clusters, low cohesion, excessive overlap, or mixed representatives.

For a whole clustering run, provide:

- number of topics and noise/unassigned points,
- percentage of source chunks represented,
- topic-size distribution,
- duplicate or near-duplicate topic descriptions,
- optional quality statistics supported by the selected algorithm and metric.

### Design notes

- Treat every score as a diagnostic, not a guarantee of semantic truth.
- Explain the meaning and scale of each statistic in the UI.
- Do not compare scores from different metrics or algorithms as if they had identical scales.
- Keep representative text visible so an analyst can judge quality directly.
- LLM-generated descriptions should be visibly distinguished from algorithmic metrics and analyst-edited content.

### Acceptance criteria

- An analyst can quickly identify dominant, small, diffuse, and overlapping topics.
- A topic can be flagged for review without automatically being discarded.
- The UI exposes enough evidence to diagnose whether poor labels originate in extraction, embeddings, clustering, or representation.

---

## 5. Foundation — Persistent Topic Discovery Result model

### Motivation

Topic discovery runs currently involve a related bundle of source identities, embeddings, cluster assignments, centroids, keywords, summaries, and analyst edits. Persistence would make comparing, revisiting, and refining runs safer and more reproducible.

### Proposed model

A durable discovery result should preserve:

- unique run ID and creation timestamp,
- selected source record/chunk IDs,
- source dataset identity or import-profile reference,
- embedding model identifier and dimensions,
- clustering method and full parameter configuration,
- cluster membership per source record,
- noise/unassigned records,
- centroid/prototype vectors,
- keyword results and topic metrics,
- topic title/summary and whether each is machine-generated or analyst-edited,
- inclusion/exclusion decisions,
- landmarks generated from the run and their provenance.

### Design notes

- Define serialization and versioning deliberately. Avoid storing JavaFX nodes in the result model.
- Keep domain results separate from views.
- Preserve the source identity needed to map a saved topic back to the current FeatureCollection.
- Handle stale/missing source IDs explicitly rather than silently remapping by list position.
- Consider storage size for embeddings and repeated content; avoid duplicating large source strings unnecessarily.

### Acceptance criteria

- A prior run can be reopened without rerunning clustering or LLM summarization.
- The selected method and parameters are visible and reproducible.
- A saved topic's members and prototype can be traced to source records.
- A subsequent experiment does not overwrite an earlier result.

---

## 6. P2 — Topic experiment comparison

### Problem

The number and shape of natural topics are not known in advance. Analysts need to compare parameter sets and algorithms rather than rely on one run.

### Proposed capabilities

- Run and retain multiple clustering configurations against the same embedded dataset.
- Compare K-Means settings (for example K=5 versus K=10) with density-based methods such as HDBSCAN.
- Compare topic count, noise rate, size distribution, cohesion, distinctiveness, keyword overlap, representative passages, and summaries.
- Allow the analyst to promote one run as the current accepted topic set.
- Preserve alternate runs so a change of method does not destroy previous manual topic edits.

### Dependencies

A persistent Topic Discovery Result model is recommended first.

### Acceptance criteria

- Two runs can be compared side by side using the same source dataset.
- The UI clearly flags when runs use different source selections, models, dimensions, or normalization assumptions.
- Promoting a run is explicit and does not immediately relabel source chunks.

---

## 7. P2 — Hierarchical topic discovery

### Motivation

A flat category list forces an analyst to choose between broad and narrow categories. Real datasets often have multilevel semantic structure.

### Proposed capabilities

- Discover or create parent/child relationships among topics.
- Support broader categories and narrower child topics; for example, a synthetic `Materials` topic with `Metals`, `Ceramics` and `Polymers` children.
- Allow the analyst to select whether to generate landmarks at the parent level, child level, or a mixed level.
- Show topic size and representative evidence at each level.
- Support expanding and collapsing topic trees in the Review Topics overlay.

### Possible approaches

- Hierarchically cluster existing topic centroids.
- Recursively cluster members of a selected topic.
- Let the analyst manually group existing topics into a parent category.

Start with a controlled, explainable approach rather than assuming an automatically generated hierarchy is always semantically correct.

### Acceptance criteria

- A topic can have a parent without losing its original membership/provenance.
- Parent centroids/prototypes have a documented derivation.
- Landmark generation clearly identifies the hierarchy level chosen.
- Merging, renaming, or removing a parent does not silently corrupt child topics.

---

## 8. P2 — Analyst feedback and landmark refinement

### Motivation

Topic discovery and landmark classification should become an iterative workflow. Analysts will encounter incorrect labels, mixed topics, missing categories, and useful exceptions.

### Proposed capabilities

- Let analysts mark a classification as correct, incorrect, ambiguous, or unclassified.
- Allow moving a reviewed source chunk to a different category.
- Select verified examples as representative evidence for a topic.
- Recompute a topic prototype from an approved membership set.
- Add a new topic from reviewed examples when they reveal a missing category.
- Use the feedback to refine candidate landmarks or suggest a new discovery run.

### Design notes

- Separate the classifier's prediction from the analyst's accepted label.
- Retain provenance for manual corrections.
- Do not automatically alter an embedding vector when only the display label changes.
- Make prototype recomputation an explicit action and retain the prior version.
- Any future use of reviewed labels for supervised training should be a distinct, explicit feature.

### Acceptance criteria

- The UI can display both the predicted label and analyst-confirmed label.
- Manual corrections survive a rerun of classification unless the user explicitly asks to replace them.
- Prototype refinement documents which records contributed to the vector.
- A feedback action does not silently trigger new embedding requests.

---

## 9. P3 — Semantic search over embedded content

### Motivation

Landmark classification answers, "Which category best fits this chunk?" Semantic search answers, "Which chunks are most relevant to this question?" Both can use the same embedding collection while serving different analytical needs.

### Proposed capabilities

- Enter a natural-language query.
- Embed the query using a compatible text embedding model.
- Compare the query vector with existing text vectors using a chosen supported metric.
- Rank and display the closest chunks with source label, record identity, and metadata.
- Allow opening/inspecting the original source record.
- Optionally filter results by assigned topic/landmark.

### Design notes

- Verify that the query and corpus embeddings use the same model and dimensionality.
- Do not mix vectors from incompatible embedding models.
- Display the metric and score semantics; do not present raw distance as relevance probability.
- Preserve a path from a result to the source file/record when provenance is available.

### Acceptance criteria

- A query returns ranked results without requiring landmark labels.
- Results are traceable to source chunks and metadata.
- Invalid model/dimension combinations are rejected clearly.

---

## 10. P3 — Duplicate and near-duplicate detection

### Motivation

Repeated records and boilerplate can distort cluster sizes, keywords, centroids, and analyst perceptions of topic prevalence.

### Proposed capabilities

- Detect exact duplicates after a configurable text-normalization step.
- Detect near-duplicates using text similarity and/or embedding distance.
- Group duplicates for review rather than deleting them automatically.
- Show how duplicate removal or downweighting would change topic size and representation.
- Preserve links to all source records, even when one representative is chosen.

### Design notes

- Exact duplicates and semantic near-duplicates are different concepts; report them separately.
- Do not automatically delete source records or metadata.
- Avoid hiding repeated records if their repetition is analytically meaningful (for example, event frequency).
- Make normalization rules inspectable and consistent across a run.

### Acceptance criteria

- The analyst can inspect duplicate groups and choose how to handle them.
- Counts distinguish physical records, unique text values, and clustered unique representatives where applicable.
- Source provenance remains intact after any deduplication view.

---

## 11. P3 — Richer topic representation

### Current foundation

Topic Discovery V2 uses contrastive/class-based TF-IDF-style ranking so words that appear across every topic receive less weight than terms distinctive to a specific cluster. The current workflow can also request LLM-generated titles and one-sentence descriptions based on keywords and representative passages.

### Potential improvements

- Extract meaningful multi-word phrases, not just individual tokens.
- Improve stopword configuration for technical and domain-specific datasets.
- Offer a reviewable list of candidate phrases and their scores.
- Use semantic ranking to identify phrases that represent the cluster centroid.
- Provide LLM summaries with explicit evidence excerpts and warn when evidence is sparse or contradictory.
- Retain generated versus manually edited title/description provenance.
- Allow re-running summary generation after merging or changing the member selection, without rerunning embedding generation.

### Acceptance criteria

- Keyword rankings suppress boilerplate and repeated structural terms where appropriate.
- Analysts can see the phrases/evidence that influenced a description.
- A summary does not overwrite a manually edited title without an explicit confirmation.

---

## 12. Cross-cutting requirements

Every roadmap initiative should preserve these constraints:

### UI and architecture

- Use JavaFX/Java 25 conventions already present in Trinity.
- Keep the Similarity tab compact; use floating `LitPathPane` overlays for detailed review/configuration workflows.
- Manage overlays via `AppAsyncManager` and decouple panes through `HyperdriveEvent` or another existing event pattern.
- Avoid direct dependencies from floating panes to `HyperdrivePane`.
- Use no wildcard imports and avoid new inner classes wherever a top-level class is feasible.
- Apply `dialogstyles.css` to actual dialogs/Alerts, not to floating overlays in place of their normal styling.

### Processing and correctness

- Operate on original N-dimensional embeddings, not visualization projections.
- Keep UI operations on the FX thread and heavy calculations in background tasks.
- Preserve separate request batching/concurrency accounting for text and image workflows.
- Keep direct typed Jackson binding in `edu.jhuapl.trinity.data.messages.llm`; no manual tree traversal or per-record tree conversion. Separate binding and semantic validation.
- Preserve record identity, source provenance, and correct response-to-input association.
- Treat invalid vectors and mixed dimensions as validation failures, not as arbitrary distances.
- Distinguish user-correctable model/configuration issues from service and programming errors.

### Notification policy

- Use the bottom-left `CommandTerminalEvent` status line for singleton status changes, partial outcomes, asynchronous errors, and completion summaries.
- Use a blocking Alert for preflight errors that require user correction before work can begin.
- Aggregate skipped/failed record counts rather than showing one dialog per record.
- Put sanitized diagnostic counts, error categories and timings in SLF4J logs. Never log raw prompts, source passages, model responses, reasoning content, credentials or internal endpoints. Do not write diagnostic files or directories without explicit authorization.

### Verification

- Do not add or modify unit tests unless explicitly requested. If requested, unit tests must contain no URLs of any kind and must not require network, REST, HTTP or external services.
- Include authorized integration/runtime checks for the event flow and overlay lifecycle where a workflow spans multiple panes.
- Test both valid and failure paths: blank/malformed content, unsupported model modality, malformed response, timeout, cancellation, stale responses, incompatible embeddings, and out-of-order request completion.
- State clearly whether a deliverable received source inspection, unit/smoke testing, full build verification, or interactive runtime testing.
- Use the latest user-supplied source tree as authoritative. Earlier ZIP snapshots may predate manually accepted corrections.

---

## 13. Track B — Source-grounded semantic graph extraction

The current source-grounded pipeline is implemented through deterministic graph construction and publication, including typed Jackson response handling. The runtime-verified M2.1/typed-Jackson baseline ends with hierarchy enrichment, deterministic construction and publication. Milestone 3.0 was user-runtime-verified for local-only and local-plus-late configurations; 3A candidate planning, request/response processing, flags and rejection handling executed successfully. Neither controlled example demonstrated an accepted merge or contextual distinction. M3C/M3D source delta prepared; integrated Java 25/JavaFX build, real Jackson serialization round-trip and user runtime verification remain pending. The previously proposed final post-enrichment semantic review (3B) is deferred; the existing optional pre-enrichment semantic review remains unchanged. The new full enabled order inserts late identity reconciliation after enrichment and before construction. Preparation and planning precede extraction. Successful execution is not factual validation.

Read the current technical references before implementation:

- [Current semantic pipeline developer guide](docs/semantic-extraction/Trinity-Current-Semantic-Pipeline-Developer-Guide.md)
- [Semantic pipeline prompt mapping](docs/semantic-extraction/Trinity-Semantic-Pipeline-Prompt-Mapping.md)
- [Semantic predicate design](docs/semantic-extraction/Trinity-Semantic-Predicate-Design.md)

### 13.1 Milestone status

| Milestone | Scope | Status |
|---|---|---|
| 1A | Review action contract, validation, audit and safe mutation | Complete |
| 1B | Concurrent local extraction with managed request scheduling | Complete |
| 1C | Phase/request-aware progress and cancellation | Complete |
| 2A | Context-aware document linking | Complete |
| 2B | Targeted hierarchy enrichment | Complete |
| 2C | Context-aware review batching | Complete |
| 2.1 | Source locators, window-only evidence and bounded enrichment syntax recovery | Complete |
| Supplemental | Direct typed Jackson response binding and tolerant field handling | Complete |
| 3.0 | Independent optional extraction phase checkboxes | User-runtime verified for tested configurations |
| 3A | Late context-aware identity reconciliation | Mechanical runtime execution verified; accepted merges/distinctions not yet demonstrated |
| 3B | Relocate and extend final semantic review | Deferred; evaluate existing optional review first |
| 3C | Existing graph refinement from source-matched export | Source delta prepared; integrated build/runtime pending |
| 3D | Explicit phase checkpoints and selective resume | Source delta prepared; integrated build/runtime pending |
| 4 | Later-phase concurrency and performance | Proposed; after semantic quality and replay verification |

An additional local JSON retry proposal was not adopted. Do not assume it is present or required. No new graph builder is required for Milestone 3; the existing deterministic final construction phase is retained.

### 13.2 Milestones 3.0 and 3A — Phase controls and late identity reconciliation

**Problem.** Initial alias reconciliation sees a bounded inventory before document linking and hierarchy enrichment introduce additional entities. Exact name/kind normalization can merge unrelated same-name identities or leave equivalent aliases fragmented. The earlier GUI enabled all optional phases together, making comparison difficult.

**M3.0 source delta.** The Configure tab independently enables initial identity reconciliation, document linking, semantic review, hierarchy enrichment and late identity reconciliation. Local extraction is required for new source runs; final graph construction remains required. Initial identity and linking retain their existing multiple-window gate; late identity also works with a single window. Defaults enable all optional phases; disable the new late phase to reproduce the previous full pipeline. No extra review phase.

**M3A source delta.** `LateSemanticIdentityReconciler` inventories retained mentions and both endpoints, locates literal occurrences, plans bounded same-name/acronym/token/explicit co-mention candidate pairs, and accepts source-anchored `MERGE`, `DISTINGUISH` and advisory `FLAG` proposals through `SourceSemanticLateIdentityResponse`. A deterministic identity overlay feeds the existing builder. Contextually distinguished nodes retain their display name but have distinct IDs and scope metadata. Unassigned occurrences of a split identity remain provisional; contradictory or unlocatable contexts are deferred. Explicit alias merging still requires actual source equivalence; candidate coverage is heuristic. The graph schema and fixed predicates are unchanged.

**Acceptance gates.** Build in the real Java 25 project, verify all combinations of optional phases (including local-only), compare a small source with explicit aliases and repeated component names in distinct systems, inspect evidence/ID integrity and ambiguity audit, test cancellation and reimport, then compare a larger source under the same settings. No unit tests or unauthorized diagnostic persistence. Review performance and factual quality before considering the milestone verified.

### 13.3 Milestone 3B — Final semantic review (deferred)

The existing LLM semantic review remains an independently selectable pre-enrichment phase. Do not move or duplicate it by default. Its additional time and ability to correct or incorrectly remove relationships warrant comparison on the same source with review enabled and disabled; review is not independent factual verification. No implementation of final post-enrichment review was authorized in the 3.0/3A delta. If later reconsidered, explicitly address retired-assertion filtering, complete coverage, resolved endpoint IDs and evidence-preserving corrections.

### 13.4 Milestones 3C and 3D — Refinement and repeatable phase experiments

The source delta supports reconstruction from a matching pre-late single-document V2 graph export and the original source snapshot, and explicit versioned checkpoints after complete LLM phase barriers. Reconstructed graphs retain original evidence and lineage but cannot restore all lost occurrences or retired keys. Exact checkpoints retain ordered candidates, aliases, review state and optional resolved identity overlay. The Configure tab selects the input and remaining phases; Progress & Results exposes explicit Save Checkpoint. Use local-only saved input to compare late reconciliation against a zero-request control. Save and reload a post-late barrier to verify identity preservation. Test graph refinement against the original source with all optional phases off before enabling late identity. No automatic file output. See the current pipeline developer guide for the format, compatibility limits, and detailed acceptance checks.

### 13.5 Milestone 4 — Extended concurrency

After Milestone 3 semantics are established, identify independent linking, review, enrichment and reconciliation batches. Investigate immutable phase snapshots, deterministic merge barriers and conflict policies for dependent batches. Reuse existing request management, Services limits, pacing, timeout, progress and cancellation; no competing executor policy. Measure end-to-end duration, request counts, rejected records and result quality under equivalent inputs. Do not claim speedup solely from increasing in-flight requests or parallelize mutations that depend on earlier results.

### 13.6 Cross-cutting semantic constraints

- Keep exactly the fixed twelve canonical predicates; see the predicate reference for meaning and direction. Source-derived taxonomy/composition and algorithmic communities are not interchangeable.
- Preserve typed Jackson contracts, strict malformed-JSON handling and per-record semantic validation. Keep prompts in external resources with existing fallback loading; do not hard-code new prompt strings or arbitrary output limits.
- Preserve passage/window evidence attribution without claiming a quotation is verified when it is not. Preserve stable identity, review audit, and explicit graph export/publication boundaries.
- Follow root `AGENTS.md` for authorization, tests, logging, file persistence and source-only delivery rules.

---

## 14. Recommended next work by track

**Track B next:** integrate and runtime-validate M3C/M3D. Use a local-only checkpoint for controlled comparisons of 3A and then refine a previously exported large source graph. Do not repeat the expensive full extraction merely to check a new later phase. The accepted merge/split gates for 3A remain open. 3B is deferred. Proceed to Milestone 4 after the integrated M3 baseline is stable. Keep Context Graph visualization milestones on the separate development track.

**Track A retains its prior priorities:** confidence-aware landmark classification followed by topic quality diagnostics, with persistence before substantial experiment comparison or hierarchical topic discovery. This is an independent backlog, not a prerequisite for semantic extraction work. Topic-summary completion budget handling remains a focused defect to verify separately; no resolution is assumed until the current source and runtime confirm it.

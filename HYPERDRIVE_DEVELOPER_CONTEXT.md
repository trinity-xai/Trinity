# Hyperdrive Developer Context and Implementation Guide

**Purpose:** Provide human and AI-agent developers with a shared understanding of Hyperdrive's workflow, its accepted design decisions, and the constraints to preserve when extending it.

**Project:** Trinity XAI — Java 25 / JavaFX application  
**Subsystem:** Hyperdrive data ingestion, embeddings, topic discovery, landmark classification, source-grounded semantic graph extraction, and chat/vision service integration  
**Document status:** Living development handoff. Update it when a workflow or architectural decision changes.

---

## 1. Purpose and scope

Hyperdrive provides two complementary workflows over imported content: embedding-based analysis using high-dimensional `FeatureVector` data, and source-grounded semantic graph extraction using `GraphDirectedCollection`. They share ingestion and managed model services but have distinct domain models and analytical meanings.

The embedding-based workflow is not only "send content to an embedding endpoint." It includes:

1. Load and parse text or structured data.
2. Define which source fields represent semantic content and which should remain metadata.
3. Request embeddings while respecting model-service capacity.
4. Discover possible topics from the embeddings when the analyst does not already know suitable categories.
5. Review, name, summarize, and downselect the discovered topics.
6. Generate topic landmarks from the selected clusters.
7. Use the existing distance-based landmark classifier to assign labels to source chunks.
8. Inspect results and refine the analyst's categories or workflow.

The semantic workflow extracts typed entities and source-supported relationships directly from source content; it does not require embeddings or UMAP coordinates as extraction input. See section 2.8 for its independent processing phases.

Hyperdrive should preserve source identity and metadata wherever possible. It must not silently substitute raw or structurally noisy input when a configured extraction mapping fails.

## 2. End-to-end workflows

### 2.1 Text ingestion and structured JSON extraction

Text loading starts in Hyperdrive's Text tab. Parsing and chunking should be performed by the non-UI processing layer (`TextChunkParser` and related model classes), not embedded in JavaFX view code.

For JSON, Services exposes three processing modes:

- **Disabled:** treat JSON as ordinary text.
- **Legacy:** use the existing automatic/special JSON extraction path.
- **Schema-Mapped:** use a selected `JsonExtractionProfile` to select fields for embedding input, labels, and metadata.

Schema mapping is configured in the dedicated floating JSON Schema Mapping pane. The pane should support loading a representative JSON sample, discovering nested field paths (including array paths), configuring field roles, previewing the exact extracted embedding text, and saving/loading reusable profiles.

Schema mapping is applied during import. Changing a profile does not retroactively alter existing `FeatureVector` objects or their embeddings. To change the representation, reimport and regenerate the embeddings.

A mapping profile separates three concepts:

- **Embedding text:** fields that contribute semantic content to the model input.
- **Label:** the value used as an initial human-readable record label, if configured.
- **Metadata:** source properties retained for traceability and later inspection but not embedded unless explicitly selected.

For a synthetic schema-mapping example, an appropriate initial profile embeds `attribute_name`, `properties.definition`, and `properties.note`; metadata may include datatype, entity name, validation rule, source file, and source field. This is an example, not schema-specific logic that should be hardcoded in the parser.

If a Schema-Mapped profile has no embedding fields, fail visibly. If extraction yields no semantic text for a record, skip/report it rather than silently falling back to serialized JSON.

### 2.2 Embedding requests and service capacity

Services configuration controls request batching and dispatch parameters, including:

- chunks per embedding request (`batchSize` / Request Batch Size),
- maximum concurrent batches (`maxInFlightBatches` / Max In Flight Batches),
- request pacing delay,
- request timeout.

Text embedding requests support multiple input strings per request. The request manager must honor the configured batch size and concurrency, pace dispatches, and release in-flight capacity exactly once for every completion/failure/timeout path.

Text and image embedding workflows use distinct request managers/accounting. Preserve the accepted managed request infrastructure. Avoid reviving the older unbounded one-request-per-chunk text path or creating a second competing throttling mechanism.

Response association must use stable item identities and the embedding response indices where supplied; never assume a filtered input list remains positionally aligned with the original IDs.

The standalone Services model-test buttons are not the same thing as production bulk ingestion. Test paths should reuse the managed REST capabilities where appropriate, but should not register their standalone operation as a fake production batch or interfere with a running job.

### 2.3 Topic discovery

Topic discovery runs on already embedded text chunks. It uses the **original N-dimensional embedding vectors**, not UMAP coordinates or other 2D/3D projections. Projection coordinates can distort distances and must not become the input to semantic clustering.

The implementation uses Trinity's existing clustering library/implementations. Current method choices include K-Means, K-Medoids, DBSCAN, HDBSCAN (enum spelling `HDDBSCAN`), Affinity Propagation, and Gaussian Mixture (`EX_MAX`). Parameter controls are method-specific.

`TopicDiscoveryEngine` is intended to be Java-only and independent of JavaFX so it can run in a worker thread and be tested separately. Its main data model includes:

- `Sample`: source chunk ID, source text, embedding vector.
- `Options`: cluster method and algorithm parameters.
- `Result`: discovered topics, noise count, and sample count.
- `Topic`: members, centroid, representative text, keywords, cohesion, distinctiveness, name, summary, and inclusion state.

The implementation normalizes a working copy of input vectors for clustering. Topic centroid prototypes are computed from the original vectors so that the generated landmark remains on the same embedding scale as the source data and remains compatible with the user-selected landmark distance metric.

Topic representation is distinct from clustering:

- Clustering determines which chunks are members of each topic.
- Contrastive / class-based TF-IDF-style keyword ranking finds terms that distinguish one cluster from the others.
- Optional chat-model summarization creates a readable title and one-sentence description from keywords and representative passages.

The default topic names are placeholders plus keyword suggestions until a human edits the title or the chat model returns a summary. LLM summarization must not be treated as proof that all cluster members are coherent; representative excerpts need review.

K-Means normally returns the requested number of clusters when its input/parameters are valid. Density-based methods may produce fewer topics or noise points. A valid empty/low-topic result must be reported rather than treated automatically as an exception.

### 2.4 Topic review and landmark generation

The Topic Discovery Review view is a **floating `LitPathPane` overlay**, not a modal JavaFX `Dialog`. The JSON Schema Mapping view is also a floating overlay. Overlay lifecycle is managed by `AppAsyncManager`, and panes communicate with Hyperdrive through `HyperdriveEvent`; new panes should not keep a direct `HyperdrivePane` reference.

The review workflow supports inspecting a topic, editing its title and description, optionally asking the configured chat model to summarize it, merging selected topics, and toggling whether a topic is included in landmark generation.

Merging changes membership and recomputes the merged cluster's centroid and representation. Renaming or editing a summary changes descriptive fields, not the vector representation.

`Generate Selected Landmarks` uses topics whose **Include in generated landmarks** option is checked; it is not limited to the currently highlighted row. A generated landmark carries the discovered topic's centroid vector. It should not be refreshed by embedding its display label, because that would overwrite the cluster-derived prototype with an embedding of the name.

Generating landmarks does not automatically classify source chunks. Classification remains a separate, explicit analyst action.

### 2.5 Landmark similarity classification

Hyperdrive already had vector-distance-based nearest-landmark classification before Topic Discovery was added. The new Java-only similarity engine is a refactoring/hardening of that behavior, not a new similarity algorithm.

For each selected source chunk, compare its valid embedding to each valid landmark embedding using Trinity's existing `Metric` framework and the selected Landmark Assignment Metric (cosine distance is the typical/default choice). The nearest valid landmark receives the label.

The engine should validate at least:

- nonempty usable landmark set,
- actual completed embeddings (not placeholder vectors),
- matching vector dimensionality,
- finite values and finite distance results,
- cosine/angular inputs that are not zero vectors.

Similarity calculation should occur away from the FX thread. Apply UI changes/results on the JavaFX Application Thread. Validate before mutation and preserve pre-existing labels for chunks not successfully classified or when the operation is cancelled/aborted.

The current classifier always chooses the nearest valid landmark. A calibrated abstention threshold and a first-class unclassified outcome are future roadmap work, not behavior to assume exists today.

### 2.6 Chat, vision, and embedding REST integration

Trinity uses Jackson `ObjectMapper` typed POJO binding for request/response JSON. All Jackson-annotated LLM DTOs belong in `edu.jhuapl.trinity.data.messages.llm`. Deserialize directly into known response classes; do not manually traverse `JsonNode` or convert individual tree records with `treeToValue`. Semantic extraction uses `SemanticResponseJackson` for tolerant field/record binding with strict JSON syntax and separate semantic validation.

The Chat/Vision response model supports response fields including:

- `generation_parameters.stop` as nested arrays (observed shape: `[[""]]`),
- `message.reasoning_content`,
- token `usage` values (`prompt_tokens`, `completion_tokens`, `total_tokens`).

The response model uses typed classes (including a typed `Stop` wrapper and `ChatUsage`) rather than blindly coercing the response into a string. The outgoing chat request's `stop` field is a separate request concern; do not change it merely because the response's `stop` representation differs.

Services supports configurable model selection, reasoning effort, batching, request pacing, timeout and authentication. `RestAccessLayer` applies optional bearer API-key and Portkey API-key headers from the configuration. Credential fields in the Services UI are masked, but masking is not encryption; the existing configuration-save behavior can persist credentials as plaintext. Do not commit populated credential configuration, expose credentials in logs or introduce provider-specific endpoints into documentation/tests. Check current persistence options before changing them.

Reasoning effort is configurable at runtime. Completion budgets must accommodate both reasoning and visible output where the provider counts both. Semantic extraction does not impose an arbitrary hard-coded completion cap in its current request path. Topic summarization has historically used `input.setMax_tokens(1024)`; reasoning-capable models can exhaust that budget with `finish_reason=length` and no visible summary. The recommended removal of this hard-coded topic-summary cap is not confirmed applied. Verify the current checkout before treating it as fixed. Never substitute `reasoning_content` for the visible summary. Use finish reason, token counts, reasoning length and final content presence as safe diagnostics; do not log the actual content.

Image embedding requests require an image-capable embedding model. A text-only model can return a gateway HTTP 502 that wraps an upstream HTTP 400 such as `is not a multimodal model`. This is a user/model selection issue: report a `CommandTerminalEvent` warning naming the selected model, rather than asserting the image encoder is broken. Other failures should remain errors with diagnostic details.

### 2.7 User notifications

Use Trinity's existing `CommandTerminalEvent` patterns for the bottom-left singleton status line:

- success notifications for completed operations,
- warnings for user-correctable configuration/capability problems and partial outcomes,
- errors for actual failed operations.

Use JavaFX Alerts only for blocking preflight validation that needs user intervention before an operation can start. Do not present one modal alert per failed record. Aggregate partial exclusions and errors into one summary and log detailed diagnostics using SLF4J.

Apply `dialogstyles.css` to actual JavaFX dialogs/Alerts where the codebase convention requires it. The floating JSON Schema Mapping and Topic Review views are `LitPathPane` overlays, not dialogs; do not convert them back to dialogs. Use existing overlay styles and lifecycle patterns.

### 2.8 Source-grounded semantic knowledge graph extraction

Milestone 3.0 was user-runtime-verified for local-only and local-plus-late configurations; 3A candidate planning, request/response processing, flags and rejection handling executed successfully. Neither controlled example demonstrated an accepted merge or contextual distinction. M3C/M3D source delta prepared; integrated Java 25/JavaFX build, real Jackson serialization round-trip and user runtime verification remain pending. The previously proposed final post-enrichment semantic review (3B) is deferred; the existing optional pre-enrichment semantic review remains unchanged.

The semantic extraction workflow constructs a directed, typed graph from a snapshot of one imported source revision. It is separate from topic discovery and nearest-landmark classification. Multiple graphs may be composed through the existing graph model; do not imply that single-run extraction already performs unrestricted cross-document identity reconciliation.

```mermaid
flowchart TD
    A[Source snapshot and window planning] --> B[Concurrent local extraction]
    B --> C[Initial identity reconciliation]
    C --> D[Context-aware document linking]
    D --> E[Semantic review]
    E --> F[Targeted hierarchy enrichment]
    F --> L[Late identity reconciliation]
    L --> G[Deterministic final graph construction]
    G --> H[Graph publication and Context Graph 3D]
```

The diagram shows the full enabled 3.0/3A source-delta path. Five optional phase checkboxes are independent. Initial identity and linking retain the multiple-window gate; late identity also runs on a single window. Local extraction is mandatory for new source input; final graph construction remains mandatory. The current phase responsibilities are:

| Phase | Responsibility |
|---|---|
| Source preparation | Preserve source identity/revision, ordered passages, overlapping source windows and evidence locators. |
| Local extraction | Independent per-window typed entity/relationship requests using existing managed scheduling. Validate records, recover eligible missing endpoints and merge detached worker results in stable order. |
| Initial identity reconciliation | Bounded catalog of mentions; accept only conservative, source-supported alias mappings. |
| Document linking | Revisit each window with relevant typed identities, neighboring claims and bounded contextual excerpts. |
| Semantic review | Partition current claims into contextual batches; validate `CORRECT`, `REMOVE`, `FLAG` and advisory `MERGE_ENTITY` actions before mutation; preserve audit and retired assertion keys. |
| Hierarchy enrichment | Discover source-supported taxonomy, classification and composition; prevent exact retired assertions from being reintroduced. |
| Late identity reconciliation | Bounded comparison of source-attributed occurrence pairs after all enabled discovery stages. Validate explicit aliases and contextual distinctions, preserve evidence and flag uncertainty. |
| Final graph construction | Existing Java builder normalizes identities, consolidates assertions, generates stable IDs, links evidence, indexes hierarchy scopes, validates graph semantics and assigns initial coordinates. No LLM call. |
| Publication | Publish the completed graph using `GraphEvent.NEW_GRAPHDIRECTED_COLLECTION` and `ApplicationEvent.OPEN_CONTEXT_GRAPH`; no partial graph publication on fatal failure or cancellation. Export is an explicit user action. |

**Semantic contract.** The fixed versioned catalog contains exactly twelve canonical predicates in three families. Do not introduce dynamically generated predicate types. Only `SUBCLASS_OF`, `INSTANCE_OF` and `PART_OF` create source-derived hierarchy links. `LOCATED_IN` is structural but not a hierarchy relation. `CONNECTED_TO` is symmetric. The detailed predicate reference defines canonical directions, endpoint constraints and actual enforcement.

**Evidence and response handling.** Distinguish independently matched quotations from LLM-reported passage or window attribution. Preserve evidence IDs, source revision, extraction window and available passage provenance; do not invent passage IDs or claim verified quotations without a match. Context-only excerpts do not authorize unsupported claims. Direct typed Jackson binding tolerates incompatible individual field/record shapes where possible, but malformed JSON is fatal; semantic record validation is separate. A nonempty discovery response with all records rejected fails the run. Local JSON retry is not implemented; enrichment has one bounded additional request on a JSON syntax failure. No hidden retries for transport failures, timeouts or cancellation. See the detailed guide for exact failure conditions and the hierarchy-cycle validation exception.

**Scheduling and UI.** Local extraction is concurrent through the existing `BatchRequestManager` and `SemanticLocalBatchExecutor`; initial identity, linking, review, enrichment and late identity remain sequential in the source delta; review and late-identity batch planning refine request estimates independently. Track logical batches separately from physical attempts. Use `SemanticExtractionProgress` and the existing `KnowledgeGraphExtractionPane` progress indicator/result summary; maintain cancellation and worker/FX boundaries. Do not add a competing scheduler or automatic diagnostic/checkpoint writes. Explicit checkpoint saving is authorized by the user.

**Prompt contracts.** Use `Prompts` to load task templates and supplemental contracts from external `services/` files first, then bundled resources. The primary extraction, initial identity, linking, review, enrichment and late identity prompts map to four typed response DTOs; contracts are appended or prepended to requests rather than sent separately. See the prompt mapping for exact assembly. Keep future prompt changes in resources; the existing inline enrichment syntax-retry suffix is a known inconsistency, not a pattern to extend.

Detailed implementation references (read before modifying this workflow):

- [Current semantic pipeline developer guide](docs/semantic-extraction/Trinity-Current-Semantic-Pipeline-Developer-Guide.md)
- [Semantic pipeline prompt mapping](docs/semantic-extraction/Trinity-Semantic-Pipeline-Prompt-Mapping.md)
- [Semantic predicate design](docs/semantic-extraction/Trinity-Semantic-Predicate-Design.md)

The 3.0/3A source delta retains the existing builder and adds a contextual identity overlay. Final post-enrichment review is deferred; later-phase concurrency remains roadmap work.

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


---

## 3. Key implementation areas

Paths below are relative to `src/main/java/edu/jhuapl/trinity/` unless stated otherwise. Verify exact class locations in the current checkout before editing; source snapshots and deltas may lag local manual changes.

| Area | Important implementation | Responsibility |
|---|---|---|
| Main Hyperdrive UI | `javafx/components/panes/HyperdrivePane.java` | Tabs, Services controls, task orchestration, result application, notifications |
| Text parsing | `javafx/components/hyperdrive/TextChunkParser.java` | Format parsing, chunk creation, JSON profile application, CSV handling |
| JSON field model | `javafx/components/hyperdrive/JsonExtractionProfile.java` and related mapping classes | Selected fields, profile persistence, extraction of text/label/metadata |
| JSON overlay | `javafx/components/hyperdrive/JsonSchemaMappingPane.java` in the latest accepted overlay design | Schema inspection, mapping editor, preview, apply/save/load profile |
| Topic discovery | `javafx/components/hyperdrive/TopicDiscoveryEngine.java` | Clustering on embeddings, topic membership, centroids, representative chunks, topic quality/keywords |
| Topic discovery UI | `javafx/components/hyperdrive/TopicDiscoveryPane.java` | Compact discovery controls and candidate list |
| Topic review overlay | `javafx/components/hyperdrive/TopicDiscoveryReviewPane.java` in the latest accepted overlay design | Inspect/edit/merge/summarize/include topics and request landmark generation |
| Similarity engine | `javafx/components/hyperdrive/TextLandmarkSimilarityEngine.java` | Pure-Java input validation and nearest-landmark calculations |
| Similarity task | `javafx/components/hyperdrive/RequestTextLandmarkSimilarityTask.java` | Worker/task coordination and result application lifecycle |
| Request management | `javafx/components/hyperdrive/BatchRequestManager.java`, launchers and REST access layer | Batching, concurrency, pacing, timeout and completion/failure accounting |
| Event decoupling | `javafx/events/HyperdriveEvent.java` | Typed event types/payload transport between panes and coordinator |
| Overlay ownership | `javafx/AppAsyncManager.java` | Create, attach, close and manage floating panes |
| Status line | `javafx/events/CommandTerminalEvent.java` | Success/warning/error status notifications |
| Chat models | `data/messages/llm/*`, `messages/ChatCompletionCallback.java` | Typed Jackson POJOs and asynchronous response processing |
| Semantic extraction orchestration | `data/graph/construction/source/SourceSemanticExtractionEngine.java` | Window requests, context selection, identity, review and enrichment |
| Semantic extraction inputs | `data/graph/construction/source/KnowledgeGraphExtractionConfig.java`, `SourceDocumentSnapshot.java`, `SourceDocumentIdentity.java` | Immutable run configuration and source identity |
| Semantic progress | `data/graph/construction/source/SemanticExtractionProgress.java`, `javafx/components/panes/KnowledgeGraphExtractionPane.java` | Phase/batch progress, diagnostics and extraction results |
| Local request execution | `javafx/components/hyperdrive/SemanticLocalBatchExecutor.java` | Bridge to existing managed request scheduling |
| Graph construction | `data/graph/construction/source/SourceSemanticGraphBuilder.java`, `SemanticGraphInitialLayout.java` | Stable graph materialization and initial placement |
| Typed semantic responses | `data/messages/llm/SourceSemanticExtractionResponse.java`, `SourceSemanticIdentityResponse.java`, `SourceSemanticReviewResponse.java`, `SemanticResponseJackson.java` | Direct Jackson binding and response shapes |
| Semantic graph model | `data/graph/semantics/GraphSemanticCatalog.java`, `GraphSemanticValidator.java`, `GraphEvidence.java`, `GraphHierarchy.java` | Predicate definitions, graph validation, evidence and hierarchy traversal |
| REST configuration | `messages/RestAccessLayer.java` and Services controls | Model requests and optional authentication |

The current checkout takes precedence over older snapshots. Verify actual class locations, method signatures and event payloads before implementation.

---

## 4. Design and contribution rules

These rules are requirements for future Hyperdrive work.

### 4.1 Preserve separation of concerns

- Keep parsers and pure computation separate from JavaFX controls.
- Perform blocking parsing, clustering, LLM requests, and similarity calculations on background tasks as appropriate.
- Keep JavaFX scene graph updates on the JavaFX Application Thread.
- Treat views as presentation/controller surfaces, not as the source of domain algorithms.
- Avoid mixing source parsing, UI layout, request scheduling, and result classification into a single new class.

### 4.2 Decouple panes with events

- Use `HyperdriveEvent` (extend it when appropriate) for communication between Hyperdrive's independently managed panes.
- Let `AppAsyncManager` manage floating pane creation and lifecycle.
- Do not pass a direct `HyperdrivePane` reference into JSON mapping or topic review overlays.
- Add explicit event types and document payload expectations. Avoid opaque event payloads when a small typed payload record/class would make the contract clearer.
- Unregister listeners and close stale overlays on lifecycle transitions, such as rerunning discovery.

### 4.3 Java code standards

- **Never use wildcard imports.** Import each class explicitly.
- **Avoid inner classes wherever possible.** Put reusable UI rows, mapping rows, event payloads, and domain models in separate top-level files unless there is a compelling, documented reason.
- Prefer the project's existing Java style, explicit types, meaningful names, and minimal scope changes.
- Don't add dependencies or new frameworks when Trinity already provides an applicable implementation.
- Bind LLM JSON directly into typed Jackson DTOs in `edu.jhuapl.trinity.data.messages.llm`; no manual tree traversal or per-record tree conversion. Keep semantic validation separate from binding.
- Keep request DTOs and response DTOs separate where wire schemas differ.
- Externalize all new LLM prompts using the existing prompt loader; preserve external override precedence. Confirm request contracts and package placement before changing architecture.
- Do not log source content, raw prompts/responses, reasoning text, internal endpoints or credentials. Do not create diagnostic files or directories without explicit authorization.

### 4.4 JavaFX UI conventions

- Use `LitPathPane` floating overlays for substantial secondary workspaces, including JSON Schema Mapping and Topic Review.
- Use JavaFX `Dialog`/`Alert` only for concise blocking interaction or validation.
- Apply the established `dialogstyles.css` to dialogs/Alerts as required; overlays should follow the existing `LitPathPane` and stylesheet conventions.
- Keep the Similarity tab's overview controls compact; put detailed mapping and topic review in overlays.
- Avoid introducing an additional main tab for a feature that belongs naturally to an existing workflow.

### 4.5 Correctness and data integrity

- Do not silently fall back to raw JSON when Schema-Mapped extraction is misconfigured or yields no useful text.
- Do not embed schema keys or metadata unless selected intentionally as semantic input.
- Preserve source IDs, labels, source paths, chunk/record indices, and selected metadata where the data model supports them.
- Validate response indices and correlate results to their original request items; do not assume a filtered or reordered list preserves positional identity.
- Do not use unembedded placeholder vectors in clustering or similarity.
- Do not overwrite cluster-derived centroid landmarks by embedding their display names.
- Keep topic discovery and landmark generation non-destructive: discovery must not silently relabel source chunks.
- Preserve existing labels when a classification result is invalid, skipped, cancelled, or fails.
- Distinguish a model-capability/user selection issue from an infrastructure/server failure in status messages.

### 4.6 Testing and verification

- Do not add, modify or include unit tests unless explicitly requested. If requested, tests must contain no URLs of any kind and must not require REST, HTTP, network or external services.
- For authorized verification, cover pure calculation/parsing boundaries, malformed structured content, missing mapping fields, semantic record validation and evidence identity.
- Inspect asynchronous error, timeout, cancellation, malformed response and out-of-order completion paths. Verify event/overlay lifecycle where relevant using approved offline or interactive checks; do not introduce network-dependent tests.
- Verify the target runtime/build where possible. Never describe static inspection or an isolated smoke check as a full Trinity build/runtime test.
- Deliver source-only deltas against the latest authoritative tree when requested, with implementation notes and explicit replacements/deletions. Do not include tests or configuration changes unless requested.

---

## 5. Accepted behavior and current verification

The following have been reported as working by the user and should be preserved unless a new defect is reported:

- Text embedding batching and Services-tab request settings.
- Text ingestion corrections covering PDFs, CSV quoting, JSON object/array handling, chunk boundaries, embedding-text consistency, provenance, and FX-thread UI creation.
- Text landmark similarity validation and stale/incomplete embedding handling.
- Topic discovery using original embedding vectors and the existing clustering implementations.
- Schema-mapped JSON field extraction, nested field selection, preview, profiles, labels, and metadata.
- LLM topic summarization workflow; the hard-coded completion budget remains a known limitation for reasoning-capable models.
- Typed chat response model additions for nested `generation_parameters.stop`, `reasoning_content`, and token `usage`.
- Image embedding test warning when the selected embedding model is not multimodal.
- Floating-overlay approach for JSON Schema Mapping and Topic Review, with event-based decoupling.
- Topic discovery and selected centroid landmark generation producing centroid-derived landmarks without overwriting their vector representation.

The source-grounded extraction pipeline has completed runtime validation through final graph publication, including concurrent local extraction, initial alias reconciliation, context-aware linking and review, targeted enrichment, typed response binding, evidence attribution and final deterministic graph construction. This establishes successful execution, not exhaustive source recall or factual verification. API-key/Portkey configuration and Services reasoning-effort controls are present in the available implementation. Verify any subsequent changes against the checkout.

---

## 6. Current known limitations (not assumed to be fixed)

- Nearest-landmark classification always picks the nearest valid landmark; a calibrated reject/abstain threshold remains proposed work.
- Topic quality measures are useful diagnostics, not proof of semantic coherence or calibrated confidence.
- Chat summaries are based on a small set of representative excerpts, not necessarily every cluster member.
- Topic discovery results/experiments are not yet described as having durable, first-class persistence. Treat a persistent Topic Discovery Result model as a roadmap proposal until verified in the current tree.
- Clustering method quality varies by data and parameters. Density-based methods may label points as noise; K-Means will still partition mixed semantic content if asked to produce a fixed number of groups.
- Initial alias reconciliation is bounded. M3A adds a later bounded occurrence inventory and candidate pass; candidate retrieval is not exhaustive and unresolved homonyms/aliases remain possible. Do not claim source-verified identity solely from LLM interpretation.
- Enrichment follows optional semantic review; new enrichment claims receive programmatic validation and late identity handling, not a subsequent semantic relationship review. 3B is deferred; when review is disabled its retired-assertion set is empty.
- LLM-reported evidence attribution does not prove that quotations or claims are correct. Strict typed graph validation is not factual verification.
- Linking, review, enrichment and late identity are sequential. Later-phase concurrency is not implemented. M3C/M3D add source-matched refinement and explicit phase-level checkpoint/resume; request-level restart is not supported.
- Topic-summary completion limits may terminate before visible output; the proposed correction must be checked in the current source.
- Inspect the latest source tree first; do not infer current behavior from stale documentation.

---

## 7. Quick checklist before making a Hyperdrive change

1. Identify the specific workflow stage: ingestion, embedding, discovery, review, landmark generation, classification, semantic extraction, or reporting.
2. Inspect the latest source tree and existing event/request/overlay conventions.
3. Determine whether the change affects source data, embeddings, labels, or only display metadata.
4. Preserve stable identity between source records, request items, embedding responses, and resulting FeatureVectors.
5. Keep panes decoupled with events; keep algorithms out of UI classes.
6. Use explicit imports and top-level classes; no wildcard imports.
7. Decide how errors are surfaced: blocking Alert for invalid preflight, status-line summary for handled/partial outcomes, logs for diagnostic detail.
8. Run authorized build/runtime checks when available; do not add or modify unit tests unless explicitly requested.
9. Report exactly what was changed and what was actually tested.

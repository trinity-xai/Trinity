# Trinity XAI — Agent and Developer Guide

**Purpose:** Entry point for human developers and AI coding agents working in the Trinity repository. Read this file first, then the relevant subsystem documents. This is a living repository-root guide, not a replacement for current source code.

## 1. Project orientation

Trinity is an explainable AI and analytical visualization desktop application centered on high-dimensional `FeatureVector`/`FeatureCollection` data, interactive JavaFX 3D SubScenes, and supporting 2D floating overlays. It includes Hyperspace, Hypersurface, Projections/Manifolds, Context Graph 3D, Hyperdrive ingestion, embeddings, topic discovery and source-grounded semantic knowledge graph extraction, and related analysis tools.

The Hyperdrive developer guide identifies Java 25/JavaFX as the current target. The public README describes broader Java compatibility and Maven/Gradle build entry points. **Check the active checkout's build configuration and toolchain before choosing language APIs or build commands.** Do not assume older source snapshots reflect the current runtime.

Start with `README.md` for product orientation and existing build/runtime guidance. Consult the actual Maven/Gradle build files and repository scripts for setup and launch instructions; do not assume a separate developer quick-start document exists.

## 2. Repository-root documentation index

| Document | Read when | Contents |
|---|---|---|
| [`README.md`](README.md) | Entering the project | Product overview, 3D projections, FeatureVector/FeatureCollection, build/runtime guidance |
| [`HYPERDRIVE_DEVELOPER_CONTEXT.md`](HYPERDRIVE_DEVELOPER_CONTEXT.md) | Working on Hyperdrive | Ingestion, embeddings, REST, topic discovery, landmarks, semantic extraction, events and overlays |
| [`HYPERDRIVE_ROADMAP.md`](HYPERDRIVE_ROADMAP.md) | Planning Hyperdrive extensions | Independent topic/embedding and semantic graph development tracks, implemented milestones and proposed work |
| [`CONTEXT_GRAPH_3D_DEVELOPER_CONTEXT.md`](CONTEXT_GRAPH_3D_DEVELOPER_CONTEXT.md) | Working on Context Graph 3D | Graph sources, shared-mesh rendering, layout, semantic hierarchy, camera, controls and interaction |
| [`SEMANTIC_KNOWLEDGE_GRAPH_DEVELOPER_CONTEXT.md`](SEMANTIC_KNOWLEDGE_GRAPH_DEVELOPER_CONTEXT.md) | Working on semantic graph architecture | Approved ontology, identity, evidence and historical implementation decisions |
| [`Trinity-Current-Semantic-Pipeline-Developer-Guide.md`](docs/semantic-extraction/Trinity-Current-Semantic-Pipeline-Developer-Guide.md) | Changing semantic extraction | Phase order, provenance, concurrency, validation and deterministic graph construction |
| [`Trinity-Semantic-Pipeline-Prompt-Mapping.md`](docs/semantic-extraction/Trinity-Semantic-Pipeline-Prompt-Mapping.md) | Changing LLM prompts or requests | Template resources, composition, typed response contracts and loading precedence |
| [`Trinity-Semantic-Predicate-Design.md`](docs/semantic-extraction/Trinity-Semantic-Predicate-Design.md) | Changing graph semantics | Canonical predicates, direction, hierarchy scopes and validation |

Keep the root developer/context/roadmap files at the repository root and the three detailed semantic references together under `docs/semantic-extraction/`. Links are relative to this layout. Do not duplicate detailed definitions in competing guides.

## 3. Authority and change control

1. **Current checkout is authoritative.** Ask for the latest source snapshot if working outside the repository. Generated patches, prior chat summaries and historical ZIP archives may predate user-applied fixes.
2. **Preserve verified behavior.** Do not silently regress working camera controls, rendering performance, request throttling, data integrity, or UI interactions to simplify a new feature.
3. **Separate implemented, verified, proposed and experimental.** A roadmap item is not a shipped feature. A generated source file is not a tested change.
4. **Work in approved phases.** Obtain approval for material architectural changes; confirm package placement, prompt loading, request contracts and GUI conventions where uncertain. Do not expand scope across subsystems without agreement.
5. **Prefer minimal deltas.** Avoid broad rewrites, framework changes, new dependencies or unrelated cleanup in a focused fix.

## 4. Coding conventions

- Use explicit Java imports; **no wildcard imports**.
- Prefer reusable top-level classes over inner classes for models, mapping rows, payloads and controllers.
- Do not use `Node.userData` for domain objects, picking, or scene-graph mappings. Use explicit typed maps/registries and JavaFX event handlers.
- Avoid `Consumer`-driven controller APIs when explicit methods and event contracts are clearer.
- Do not introduce arbitrary dataset-size thresholds or caps without a measured requirement.
- Prefer established Trinity utilities, metrics, events, data models and UI conventions over parallel implementations.
- Avoid inline CSS; use existing stylesheets and style classes.
- Keep source identity and metadata intact when converting, projecting, classifying or displaying data.
- Put Jackson-annotated LLM DTOs in `edu.jhuapl.trinity.data.messages.llm`. Bind LLM JSON directly to known typed classes; do not manually traverse `JsonNode` or use per-record `treeToValue` as a substitute. Keep syntax/binding and semantic validation separate. Reject invalid records individually where the contract permits; do not silently repair malformed JSON.
- Keep task prompts and supplemental contracts in prompt resources, with external `services/` overrides and bundled fallbacks via the existing `Prompts` loader. Do not introduce hard-coded prompt text or arbitrary completion-token caps.
- Do not introduce automatic diagnostic file/directory creation, tracing snapshots or intermediate persistence without explicit authorization. Use existing logs, GUI diagnostics or in-memory state.
- Do not log raw source passages, prompts, model responses, reasoning text, credentials or internal service endpoints. Log controlled error categories, counts, identifiers and timing instead.
- Do not add or modify unit tests unless explicitly requested. If requested, tests must not contain URLs of any kind or require REST, HTTP, network or external service requests.

## 5. JavaFX architecture and concurrency

- Heavy parsing, clustering, layout computation, REST calls and geometry preparation belong off the JavaFX Application Thread, usually in a `Task` or the established worker pattern.
- Constructing detached `TriangleMesh` geometry off the FX thread is supported by the project's established design; do not incorrectly insist all mesh construction must occur on the FX thread.
- Attach/mutate active scene-graph nodes and controls on the FX thread. Use `Platform.runLater()` or the existing pulse-based attachment approach as appropriate.
- Preserve cancellation and generation checks so stale background results cannot overwrite a newer view.
- Progress indicators and camera interaction must remain responsive during large operations. Measure pulse gaps and time to responsiveness, not only CPU construction duration.
- Keep domain calculations out of UI controls; communicate between independently managed panes through the relevant event system.
- SubScene controls belong in existing right-click menus and/or `LitPathPane` floating overlays, not arbitrary embedded widgets. Use blocking `Alert` only when appropriate for concise preflight intervention.

## 6. Domain-specific rules and critical baselines

**Hyperdrive:** Read its developer context before changing ingestion, JSON schema mapping, embedding request management, topic discovery, REST response models, landmark classification or semantic extraction. Preserve managed request batching, stable input/response identity, typed Jackson DTOs, original N-dimensional embedding computations, source provenance and event-decoupled floating overlays. Use `CommandTerminalEvent` for status/warnings and sanitized SLF4J diagnostics.

**Semantic extraction:** Read all three linked semantic references before changing phase order, prompts, identity or graph contracts. M3.0/3A source-delta order: local extraction (concurrent), initial identity reconciliation, document linking, semantic review, hierarchy enrichment, late identity reconciliation, deterministic final graph construction, publication. The five middle LLM phases have independent checkboxes; local extraction is required for new source runs; final graph construction remains required. Retain the existing graph builder, strict typed graph validation, evidence and audit records, bounded context, and all-or-nothing publication. Use only the fixed twelve-predicate catalog; never dynamically create predicates. Only `SUBCLASS_OF`, `INSTANCE_OF` and `PART_OF` produce source-derived hierarchy links; `LOCATED_IN` is structural but not hierarchical. Milestone 3.0 was user-runtime-verified for local-only and local-plus-late configurations; 3A candidate planning, request/response processing, flags and rejection handling executed successfully. Neither controlled example demonstrated an accepted merge or contextual distinction. M3C/M3D source delta prepared; integrated Java 25/JavaFX build, real Jackson serialization round-trip and user runtime verification remain pending. Final post-enrichment review (3B) is deferred. Treat entity IDs as opaque; distinct contextual entities can share display names. Coordinate shared graph-model and documentation changes with the separate visualization development track. M3C/3D introduce source-matched exported graph refinement and explicit typed phase checkpoints. Preserve the distinction between reconstructed graph input and exact intermediate state; do not rerun predecessor phases on resume. Checkpoint files include source content and are written only by explicit user save actions. The roadmap governs future sequencing.

**Context Graph 3D:** Preserve dedicated `ContextGraphNode3D` shared unit-sphere and `ContextGraphEdge3D` shared unit-cylinder mesh architecture, local scale-before-rotate ordering, independent per-object styling, progressive edge attachment (default 100 per pulse), orbital camera and Fit Graph. Preserve hover-driven Content Navigator, selection, search, label filtering, neighborhood exploration and the accepted Classic Poincaré default within hyperbolic projection. Keep similarity graphs, source-derived hierarchies and algorithmic communities semantically distinct. Do not globally replace `AnimatedSphere` or treat old performance measurements as current guarantees.

**Projections and other 3D views:** Audit existing `Sphere`-specific API, label-color updates, selection, texture and event behavior before introducing `MeshView` replacements. Do not assume scaling relaxations for solid-color Context Graph edges apply to textured objects.

## 7. Verification and delivery

Before implementation, identify affected classes, event contracts, threading boundaries and regression risks. Do not add or modify unit tests unless explicitly requested; for JavaFX changes, verify runtime behavior on representative datasets and check camera responsiveness, picking, colors/opacity, scale/layout updates and cancellation. Run the project build where possible and report build and runtime verification separately.

For performance work, retain a reproducible dataset, measure preparation time, FX attachment time, pulse gaps and end-to-end completion. Compare against the last verified baseline; do not infer native GPU allocation details solely from FX callback intervals.

Deliver complete files or source-only deltas as requested. Name all replacements/deletions, avoid unrequested unrelated files, and state clearly when code has not been compiled or runtime-tested. When a change is accepted, update the relevant context guide and roadmap so the next developer inherits the current state.

## 8. Quick-start workflow for incoming agents

1. Read `README.md`, this `AGENTS.md`, and the relevant subsystem context document.
2. Inspect the actual current source and build configuration; identify stale documentation or conflicts.
3. Summarize the affected architecture, accepted behavior and proposed minimal change.
4. Confirm requirements and compatibility boundaries before implementation.
5. Implement in the correct worker/FX-thread layers, retaining generation and cancellation protections.
6. Build and perform authorized verification to the extent possible; clearly distinguish static checks from user-verified runtime behavior.
7. Update the appropriate subsystem document and roadmap when decisions or verified functionality change.

**Principle:** Optimize and extend Trinity without erasing working behavior, data provenance, or the measured gains already achieved.

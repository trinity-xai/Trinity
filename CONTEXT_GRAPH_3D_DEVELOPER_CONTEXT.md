# Context Graph 3D — Developer Context and Implementation Guide

**Project:** Trinity XAI — Java / JavaFX (current subsystem guidance targets Java 25; confirm toolchain in checkout)  
**Status:** Living architectural and implementation context  
**Audience:** Human contributors and coding agents  
**Scope:** Dedicated Context Graph 3D viewer, graph model, layouts, rendering, controls, camera, interactions, performance and planned improvements.

> This document records accepted behavior and measured results, not a claim that every source snapshot is current. Always inspect the latest checkout and preserve user-verified changes. Proposed items are explicitly labeled.

## 1. Purpose and scope

Context Graph 3D is Trinity's dedicated interactive 3D graph projection for exploring relationships and multiscale contextual hierarchies, including semantic connections between document chunks. It is a distinct `SubScene` projection rather than a feature embedded in Hypersurface. Graph structure is represented by `GraphDirectedCollection`, `GraphNode` and `GraphEdge`; visualization and interaction must not become the authoritative graph data model.

The viewer supports imported explicit graphs, graphs derived from embeddings/UMAP, and source-grounded semantic graphs constructed by Hyperdrive. Graphs may contain document structure, semantic relationships and/or algorithmically computed community structure; those interpretations are not interchangeable. The viewer must preserve graph provenance and stable domain identity independently of layout and scene geometry.

Read the [Hyperdrive developer context](HYPERDRIVE_DEVELOPER_CONTEXT.md) for ingestion and extraction orchestration, and the [Hyperdrive roadmap](HYPERDRIVE_ROADMAP.md) for planned semantic quality work.

## 2. System architecture and important classes

Paths are relative to `src/main/java/edu/jhuapl/trinity/`; verify locations in the current checkout.

| Class / area | Responsibility |
|---|---|
| `javafx/javafx3d/contextgraph/ContextGraph3DPane.java` | SubScene, camera hierarchy, mouse/keyboard navigation, context menu, Fit Graph, pulse diagnostics |
| `javafx/javafx3d/contextgraph/ContextGraphController.java` | Rendering layers, graph loading, background preparation, progressive attachment, style/material state, layout and coordinate updates |
| `javafx/javafx3d/contextgraph/ContextGraphEdge3D.java` | Dedicated edge `MeshView`, shared unit-cylinder mesh, per-edge orientation/position/size |
| `javafx/javafx3d/contextgraph/ContextGraphInteractionController.java` | Node/edge interaction event routing and graph-related analytical signals |
| `javafx/components/panes/ContextGraphControlsPane.java` | Floating `LitPathPane` with Projection, Communities, Graph Style, Exploration, Search and Relationships tabs |
| `javafx/components/GraphStyleControlsView.java` | Node/edge global color, radius/width and opacity controls; `GraphEvent` synchronization |
| `javafx/components/GraphControlsView.java` | Layout algorithm and parameter controls |
| `data/graph/GraphDirectedCollection.java`, `GraphNode.java`, `GraphEdge.java` | Graph model and stable node/edge identities |
| `data/graph/GraphFeatureCollectionAdapter.java` | Graph/FeatureCollection integration |
| `utils/graph/GraphLayoutParams.java`, `GraphStyleParams.java` | Layout/style parameters |
| `utils/graph/ForceFrLayout3D.java`, `GraphNetworkLayouts3D.java`, `GraphTopologyLayouts3D.java` | Layout computations |
| `javafx/events/GraphEvent.java`, `CommandTerminalEvent.java` | Graph control and notification events |
| `javafx/javafx3d/contextgraph/ContextGraphNode3D.java` | Dedicated `MeshView` with shared unit-sphere geometry and per-node interaction state |
| `data/graph/semantics/GraphSemanticCatalog.java`, `GraphSemanticValidator.java`, `GraphHierarchy.java`, `GraphEvidence.java` | Typed predicates, semantic validation, hierarchy traversal and evidence provenance |
| `data/graph/construction/source/SourceSemanticGraphBuilder.java` | Deterministic source-grounded graph construction |
| `javafx/javafx3d/animated/AnimatedSphere.java` | General-purpose interactive `Sphere` retained for other projections |
| `javafx/javafx3d/Projections3DPane.java` | Separate projection with heavy `AnimatedSphere` use; compatibility-sensitive |

`ContextGraphController` owns `graphLayer`, `nodeLayer`, `edgeLayer`, typed `nodeViews` and `edgeViews` registries, `layoutPositions`, `coordinateScale`, `styleParams`, and render/layout generation counters. Never use `Node.userData` for model-to-view mapping. The dedicated `ContextGraphNode3D` class is implemented; maintain separate domain and view identities. The controller also owns topology, community/layout state, selection and relationship display state; inspect the current source before changing ownership.

## 3. Loading and rendering pipeline

1. Import/deserialize `GraphDirectedCollection` away from the FX thread where possible.
2. `loadGraph()` establishes current graph and starts `rebuildGraph()`.
3. A background JavaFX `Task` prepares detached node and edge objects and computes positions. Constructing `TriangleMesh` off the FX thread is accepted in this codebase.
4. Attach nodes to the scene graph on the FX thread. The established `Platform.runLater()` pattern is intentional; do not replace it based on an unmeasured assumption that many callbacks are inherently problematic.
5. Prepare all edges off-thread and attach them progressively using an FX-thread `AnimationTimer`, reading a configurable batch size on each callback. **Verified default: 100 edges per pulse.**
6. Use `renderGeneration` checks so stale loads cannot attach geometry after a replacement load. Keep layout-generation checks for stale layout results.
7. Preserve progress-indicator animation and camera responsiveness; never move expensive geometry preparation or layout computation back onto the FX thread.

### 3.1 Shared edge mesh — accepted optimization

`ContextGraphEdge3D` extends `MeshView`, not `Cylinder`. Edge instances share a cached unit-cylinder `TriangleMesh` (potentially keyed by radial divisions), but retain separate `MeshView` instances, transforms and materials. The unit cylinder is Y-aligned. Per-edge dimensions use local `Scale` (X/Z radius, Y length), a `Rotate` to align Y to the endpoint direction, and midpoint translation. **Transform ordering is essential:** scale in local cylinder coordinates before rotation; the wrong order previously produced vertical, parallel, distorted edges. The corrected order is user-verified.

The earlier restriction against Scale transforms was explicitly relaxed for solid-color Context Graph geometry, where texture distortion is not a concern. Do not assume the relaxation applies to textured meshes elsewhere.

**Mesh sharing and material sharing are separate choices.** Reusing one mesh does not require reusing one mutable material. Dynamic per-object coloration needs careful material ownership or a palette cache.

### 3.2 Node rendering — implemented

`ContextGraphNode3D extends MeshView implements Selectable3D` uses cached shared unit-sphere `TriangleMesh` geometry keyed by divisions, a local dimension `Scale`, and independent material and interaction state. Radius changes use the dedicated node size API, without mutating a shared mesh. Keep hover enlargement within 10% and preserve normal/selected/neighborhood styling. Shared geometry does not imply shared mutable material state.

`AnimatedSphere extends Sphere` remains important in other projections, including `Projections3DPane`. Its hover, radius, selection and texture APIs are not interchangeable with `MeshView`. Do not globally migrate it as a shortcut; a separate migration requires independent design approval and regression verification.

## 4. Performance engineering and historical findings

Controlled engineering experiments established that built-in cylinders incurred expensive initialization and UI stalls, while adaptive batch scheduling alone did not solve the underlying cost. Sharing unit-cylinder mesh geometry substantially improved progressive loading and responsiveness. The shared unit-sphere node approach is now implemented as well. Preserve fixed progressive attachment with a default of 100 edges per pulse unless new measurements justify a change.

Retain the engineering method, not a machine-specific performance guarantee. Use reproducible synthetic graphs at multiple sizes; compare node-only, edge-only and full-graph loading, background geometry/layout preparation, FX attachment, pulse gaps, time to responsiveness, camera interaction and end-to-end completion. Distinguish background preparation and FX callbacks from native rendering/GPU timing. Measure selection, styling, layout and coordinate updates on large graphs, not just initial loading. Avoid arbitrary graph-size thresholds and unnecessary geometry rebuilds.

The historic cylinder optimization measurements are not a current performance baseline; repeat them against the active checkout before asserting numerical improvements.

## 5. Camera and Fit Graph — verified behavior

Camera uses a `CameraTransformer` parent for orbital pivot and yaw/pitch/roll, with `PerspectiveCamera` local translations. Negative camera-local Z represents orbital distance. Zoom changes camera-local Z, not the world pivot; this must work from behind the graph as well as in front. Pattern was reconciled with `Projections3DPane`.

Controls: mouse drag rotates; mouse wheel zooms; Shift accelerates wheel zoom; on platforms that remap Shift-wheel to horizontal scrolling, use X delta when Y delta is zero; Ctrl offers fine zoom. W/S moves along local Z, A/D strafes, Space/X moves vertically; Shift accelerates movement. Preserve the existing orbital feel.

Fit Graph computes the **displayed** graph bounds, including layout positions and coordinate scale, and accounts for camera orientation, SubScene dimensions/aspect ratio, field of view and desired viewport occupancy. It recenters the orbital pivot, resets camera-local X/Y offsets as appropriate, and calculates viewing distance. The editable **Fit Graph Percentage** spinner defaults to **85%** (10–100%, step 1%); it applies to the next Fit Graph operation, not automatically on spinner changes. The user verified these updates.

## 6. Controls, styling and state

`ContextGraphControlsPane` is a floating `LitPathPane`, not a modal dialog or embedded control inside the SubScene. The accepted control organization is a six-tab layout (verify actual labels in the active checkout):

| Tab | Purpose |
|---|---|
| Projection | Coordinate projection, layout algorithm, projection actions and collapsed advanced layout/grid settings |
| Communities | Community detection, resolution and optional community packing/context controls |
| Graph Style | Node/edge style, display, coordinate scale, progressive batch size and Fit Graph percentage |
| Exploration | Neighborhood highlighting, focus/isolation and related navigation actions |
| Search | Find and Select Entity, optional focus on result |
| Relationships | Relationship type visibility and edge disclosure/focused cross-links |

Use existing right-click menus and floating overlays, not arbitrary embedded controls. Keep advanced settings collapsed where established; avoid adding unnecessary controls. Preserve editable numeric spinners and current compact layout. Defaults to preserve include edge attachment batch 100 (range 1–1,000), coordinate scale 1.0 (0.1–100.0), Fit Graph 85%, node radius and edge width minimum 0.25 where configured, and default label-based node/edge coloration. The accepted controller default edge opacity is 0.5; inspect actual controller and style-parameter initialization rather than assuming every generic style constructor uses that default.

Node and edge colors integrate with the Labels/Colors mechanism, including label/category visibility. Preserve global-versus-label styling, selection restoration and live style changes without rebuilding all geometry. `GraphStyleControlsView` emits `GRAPH_STYLE_PARAMS_CHANGED`. An earlier diagnostic material override prevented color and opacity controls from applying; do not reintroduce a global test material in production paths.

For JavaFX 3D transparency, follow the established `SolidColorTexture`/illumination-map technique where applicable; `Node.setOpacity()` is not a reliable substitute for mesh material transparency. Preserve material ownership and verify actual rendering. Reference-grid opacity has known unresolved behavior; do not describe it as fixed. Reference artifacts should be subtle and configurable through existing advanced settings; do not proliferate controls.

## 7. Layout and graph data semantics

The controller supports Euclidean and hyperbolic projection/layout families, including force-directed, network, hierarchy and community-aware approaches. Validate exact algorithm availability against the current checkout. Layout computations run off the FX thread, with separate `layoutPositions`, generation protection and displayed coordinate scaling. Preserve original vectors and domain relationships; geometry is not authoritative graph state.

**Hyperbolic baseline:** Classic Poincaré is the accepted default within hyperbolic projection. Preserve its behavior and keep experimental multilevel, relationship-aware or spectral community alternatives optional. Do not replace the default merely because another algorithm looks preferable on one dataset. A visible Poincaré boundary is not required by default. Community layouts may aid navigation but do not establish source-derived semantics.

### 7.1 Graph construction sources

```mermaid
flowchart TD
    A[Imported graph JSON] --> D[GraphDirectedCollection]
    B[Embedding or UMAP similarity graph] --> D
    C[Hyperdrive source-grounded extraction] --> D
    D --> E[ContextGraphController]
    E --> F[Context Graph 3D]
```

| Source | Relationship interpretation |
|---|---|
| Explicit graph JSON | Relationships supplied by the graph producer; may use legacy import contracts. |
| UMAP / embeddings | Computed similarity or fuzzy graph connections, not source-asserted facts; preserve source text/images and vector/projection provenance. |
| Hyperdrive semantic extraction | Typed source-supported claims with evidence, canonical predicates and source hierarchy scopes. |

The UMAP-to-Context-Graph workflow is available through the projection data actions when compatible data exists. Preserve availability/disabled-state behavior and source imagery/content links. Do not claim that a similarity link is a canonical factual predicate. When composing graphs, preserve IDs, evidence and source attribution without silently merging incompatible semantics.

### 7.2 Semantic predicate and hierarchy integration

The finite semantic catalog defines exactly twelve source-extractable predicates:

| Family | Canonical predicates | Visual family |
|---|---|---|
| Structural | `SUBCLASS_OF`, `INSTANCE_OF`, `PART_OF`, `LOCATED_IN` | Green |
| Functional and contextual | `USES`, `OPERATED_BY`, `PARTICIPATES_IN`, `CONNECTED_TO` | Blue |
| Dependencies and outcomes | `DEPENDS_ON`, `PRODUCES`, `AFFECTS`, `CAUSES` | Red |

Only the first three structural predicates establish source-derived conceptual hierarchy links. `SUBCLASS_OF` points from narrower class to broader class; `INSTANCE_OF` from instance to class; `PART_OF` from component/member to whole. `LOCATED_IN` is contextual placement, not automatic hierarchy. `CONNECTED_TO` is symmetric. Do not infer hierarchy solely from edge color, node kind or spatial proximity. Do not dynamically create predicate types during extraction; legacy graph import has its own compatibility contract.

Use `GraphHierarchy`/semantic hierarchy indexes and explicit scoped typed links for hierarchy traversal. Support multiple parents and meaningful paths; a graph need not be a single tree. Distinguish source-derived taxonomy, classification and composition from algorithmic communities and source/document containment. Avoid silently collapsing overlapping scopes into an invented universal hierarchy. The semantic validator and builder have defined cycle-handling behavior; do not assume every imported or extracted graph is acyclic. Consult the predicate reference for enforced versus intended semantics.

### 7.3 Source-grounded construction and evidence

Hyperdrive's existing extraction engine produces a final `GraphDirectedCollection` via deterministic `SourceSemanticGraphBuilder` and semantic validation, then publishes `GraphEvent.NEW_GRAPHDIRECTED_COLLECTION` and `ApplicationEvent.OPEN_CONTEXT_GRAPH`. The viewer consumes that result; it is not responsible for LLM extraction, semantic reconciliation or rewriting assertions. Preserve evidence IDs, source window/passage references, review flags and audit/provenance metadata. LLM-reported attribution is not independently verified evidence. Do not treat initial placement as a semantic claim or mark all retained edges verified.

Read the detailed references before changing typed graph semantics or extraction integration:

- [Current semantic pipeline developer guide](docs/semantic-extraction/Trinity-Current-Semantic-Pipeline-Developer-Guide.md)
- [Semantic pipeline prompt mapping](docs/semantic-extraction/Trinity-Semantic-Pipeline-Prompt-Mapping.md)
- [Semantic predicate design](docs/semantic-extraction/Trinity-Semantic-Predicate-Design.md)

Graph-to-FeatureCollection adaptation must preserve stable node identity, source metadata and linked text/image content where supported. Layout or label changes must not mutate the underlying graph facts. Profile `refreshEdges()`, endpoint updates and layout/scale changes before introducing broader geometry rewrites.

## 8. Interaction and semantic exploration — implemented baseline

Node and edge picking, hover and selection are implemented. `ContextGraphInteractionController` reports graph events/status; picking/selection are coordinated by the pane/controller using typed view-to-model registries. Preserve hover-driven Content Navigator updates, click/selection feedback, background deselection and selection continuity across layout changes where supported by the current controller. Do not switch the navigator to click-only behavior or rely on `Node.userData`.

The Search tab supports finding/selecting entities and optional focus. Neighborhood exploration supports graph-hop depth, highlight/dim/isolate behavior and selection callouts. Relationship display controls filter visible predicate/type labels and support focused cross-links. Preserve original node visibility in summarized relationship modes unless an explicit user filter hides nodes. Distinguish selected entities, community references and aggregate relationship visualizations from original graph model objects.

Community exploration and alternate community-aware layouts are implemented. Prefer retaining original nodes and summarizing relationships rather than replacing source entities with arbitrary community centroids. Any experimental aggregate glyph paths must not be mistaken for extracted entities or authoritative hierarchy. Keep the accepted Classic Poincaré default. Source-derived conceptual hierarchy support in the graph model does not guarantee that every layout uses those scopes for spatial placement; evaluate each layout's actual inputs and preserve distinctions.

## 9. Current development boundaries

The earlier shared-node mesh, selection recovery, per-label coloration and community/navigation initiatives are no longer unimplemented proposals. Preserve the dedicated node/edge mesh architecture and established interactions. Continue regression verification of layout changes, visibility, progressive loading, camera fit, source content and selection. The current semantic extraction roadmap focuses on late identity reconciliation and final semantic review; the graph viewer should not become a second extraction engine or replace the existing builder.

A dedicated Projections-specific mesh migration remains separate, not an approved automatic next step. Inventory `AnimatedSphere`/`Sphere` API usage, texture behavior, label/gradient coloring, selection and drag/drop before proposing any migration. Require independent approval and measured regression verification.

## 10. Remaining backlog and known limitations

- Verify style persistence through progressive loading, reload, layout changes and resets, including transparency/material ownership. Reference-grid opacity remains unresolved; do not reopen it without agreed scope.
- Benchmark larger synthetic graphs, endpoint updates, material cache growth, and responsiveness; no arbitrary hard limits or historical speed guarantees.
- Evaluate source-derived hierarchy placement and navigation separately from community clustering. Preserve alternate layouts and polyhierarchy semantics.
- Preserve meaningful edge inspection and evidence provenance; improve review affordances only with an approved design. Do not infer that every evidence/semantic review diagnostic has a dedicated viewer control.
- Resolve extraction identity fragmentation/conflation and post-enrichment review in the semantic pipeline (see roadmap), not by changing visual node labels alone.
- For any MDS-based layout, reuse existing Trinity SuperMDS/metrics infrastructure rather than duplicating distance algorithms.

## 11. Contribution rules and threading

- **Use the latest authoritative source checkout.** Prior generated variants may differ, and manually verified fixes take precedence over old patches.
- No wildcard imports; avoid inner classes for reusable models/controllers; avoid controller `Consumer` patterns; prefer explicit types.
- No `Node.userData` for model relationships. Maintain typed registries/maps.
- Keep computational work and detached mesh preparation off the FX thread; scene attachment, controls and scene-graph mutations on the FX thread. A `Task` need not originate on the FX thread. Preserve progress animation and generation/cancellation checks.
- Use the existing `GraphEvent`, `ApplicationEvent` and `CommandTerminalEvent` conventions. Use `LitPathPane` for substantial floating overlays, not ad hoc modal dialogs. Avoid inline CSS.
- Do not introduce new dependencies or architectural rewrites without evidence and approval. Preserve working shared node/edge meshes, progressive loader and camera behavior. Do not introduce diagnostic filesystem writes or log source content/credentials. Follow root test-authorization rules.
- Instrument using `System.nanoTime()` and existing `Utils.printTotalTime()` conventions; distinguish background preparation, FX attachment, pulse gaps and user-visible responsiveness. Pulse callback intervals are not direct GPU presentation timestamps.
- Report what was actually built/tested; never equate source inspection with an integrated runtime test.

## 12. Agent checklist before changes

1. Read root `AGENTS.md`, this document and the latest source files.
2. Identify whether the change affects graph model, geometry, rendering, layout, camera, controls, or interactions.
3. Confirm current APIs and data ownership, especially `AnimatedSphere` compatibility and per-object material behavior.
4. Specify the smallest change that preserves the shared-mesh architecture and default 100-edge progressive loader.
5. Plan FX-thread boundaries, cancellation/generation checks and timing measurements.
6. Implement only the approved phase; do not silently modify `Projections3DPane` during Context Graph node work.
7. Verify rendering, styles, scaling, layout, camera, progress, graph reloads and source/evidence links using authorized checks. Do not add or modify unit tests unless explicitly requested.
8. Update this document when accepted architecture or measured baseline changes; put speculative initiatives in a roadmap rather than claiming they are implemented.

**Source of truth:** current code and user runtime verification override older handoffs and historical generated files.

package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphEdge;
import edu.jhuapl.trinity.data.graph.GraphNode;
import edu.jhuapl.trinity.data.graph.semantics.GraphEvidence;
import edu.jhuapl.trinity.data.graph.semantics.GraphRelationshipSemantics;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Source-first evidence inspector: no ontology scope IDs, inferred ancestry,
 * raw UUID floods, or diagnostics. Original typed graph data is read-only.
 */
final class ContextGraphEvidenceInspector {
    private final ContextGraph3DPane view;
    private Dialog<Void> dialog;

    ContextGraphEvidenceInspector(ContextGraph3DPane view) { this.view = view; }

    void close() {
        if (dialog != null) dialog.close();
        dialog = null;
    }

    boolean canInspect() {
        GraphDirectedCollection graph = view.getGraphController().getCurrentGraph();
        return graph != null && graph.getEvidenceRecords() != null
            && !graph.getEvidenceRecords().isEmpty()
            && (view.getGraphController().getSelectedEdge() != null
                || view.getGraphController().getSelectedNodeId() != null);
    }

    void show() {
        if (!canInspect()) return;
        close();
        GraphDirectedCollection graph = view.getGraphController().getCurrentGraph();
        String nodeId = view.getGraphController().getSelectedNodeId();
        GraphEdge selectedEdge = view.getGraphController().getSelectedEdge();
        Map<String, GraphNode> nodes = new HashMap<>();
        for (GraphNode node : graph.getNodes()) nodes.put(node.getEntityID(), node);
        Map<String, GraphEvidence> evidence = new HashMap<>();
        for (GraphEvidence record : graph.getEvidenceRecords()) {
            evidence.put(record.getEvidenceId(), record);
        }
        List<GraphEdge> related = new ArrayList<>();
        if (selectedEdge != null) related.add(selectedEdge);
        else for (GraphEdge edge : graph.getEdges()) {
            if (nodeId != null && (nodeId.equals(edge.getStartID()) || nodeId.equals(edge.getEndID()))) {
                related.add(edge);
            }
        }
        String sourceName = graph.getRunProvenance() == null
            || graph.getRunProvenance().getParameters() == null ? null
            : String.valueOf(graph.getRunProvenance().getParameters().getOrDefault("sourceName", "Imported source"));
        Dialog<Void> window = new Dialog<>();
        dialog = window;
        window.setTitle("Context Graph - Source Evidence");
        if (view.getScene() != null && view.getScene().getWindow() != null) {
            window.initOwner(view.getScene().getWindow());
        }
        window.initModality(Modality.NONE);
        window.setResizable(true);
        window.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        Label heading = new Label("Select a relationship to inspect its source evidence");
        heading.setWrapText(true);
        Label status = new Label("Model-reported quotations are not independently text-matched. "
            + "Extracted claims remain UNREVIEWED.");
        status.setWrapText(true);
        ListView<GraphEdge> relations = new ListView<>();
        relations.setPrefHeight(135);
        relations.getItems().addAll(related);
        relations.setCellFactory(list -> new javafx.scene.control.ListCell<>() {
            @Override protected void updateItem(GraphEdge edge, boolean empty) {
                super.updateItem(edge, empty);
                if (empty || edge == null) setText(null);
                else {
                    var sem = edge.getRelationship() == null ? null
                        : edge.getRelationship().getSemantics();
                    String predicate = sem == null ? "RELATED_TO" : sem.getPredicateId();
                    setText(name(nodes.get(edge.getStartID())) + "  " + predicate
                        + "  " + name(nodes.get(edge.getEndID())));
                }
            }
        });
        TextArea details = new TextArea();
        details.setEditable(false);
        details.setWrapText(true);
        details.setPrefRowCount(15);
        relations.getSelectionModel().selectedItemProperty().addListener((obs, previous, edge) -> {
            if (edge != null) {
                heading.setText(name(nodes.get(edge.getStartID())) + "  ->  "
                    + name(nodes.get(edge.getEndID())));
                details.setText(detailsFor(edge, evidence, sourceName));
                details.positionCaret(0);
            }
        });
        if (!related.isEmpty()) {
            relations.getSelectionModel().selectFirst();
        } else {
            heading.setText(name(nodes.get(nodeId)));
            GraphNode node = nodes.get(nodeId);
            details.setText(nodeEvidence(node, evidence, sourceName));
        }
        VBox content = new VBox(8, heading, status, relations, details);
        content.setPadding(new Insets(12));
        VBox.setVgrow(details, Priority.ALWAYS);
        window.getDialogPane().setContent(content);
        window.getDialogPane().setPrefSize(600, 520);
        window.setOnHidden(e -> { if (dialog == window) dialog = null; });
        window.show();
    }

    private static String name(GraphNode node) {
        if (node == null) return "(unknown entity)";
        return node.getProperties() == null ? node.getEntityID()
            : String.valueOf(node.getProperties().getOrDefault("name", node.getEntityID()));
    }

    private static String detailsFor(GraphEdge edge, Map<String, GraphEvidence> records, String source) {
        StringBuilder out = new StringBuilder();
        GraphRelationshipSemantics semantics = edge.getRelationship() == null ? null
            : edge.getRelationship().getSemantics();
        out.append("Source: ").append(source).append("\n");
        if (semantics != null) {
            out.append("Predicate: ").append(semantics.getPredicateId()).append("\n");
            out.append("Origin: ").append(semantics.getOrigin()).append("\n");
            out.append("Source quote is not a factual verification; review each claim.\n");
            if (edge.getRelationship().getProperties() != null
                    && edge.getRelationship().getProperties().get("sourceQuote") instanceof String completeQuote) {
                out.append("\nComplete quote across source passages:\n\"")
                    .append(completeQuote).append("\"\n");
            }
            appendEvidence(out, semantics.getEvidenceIds(), records);
        } else {
            out.append("No typed evidence for this relationship.\n");
        }
        return out.toString();
    }

    private static String nodeEvidence(GraphNode node, Map<String, GraphEvidence> records, String source) {
        StringBuilder out = new StringBuilder("Source: ").append(source).append("\n");
        if (node != null && node.getProperties() != null) {
            Object ids = node.getProperties().get("mentionEvidenceIds");
            if (ids instanceof List<?> list) {
                List<String> refs = list.stream().filter(String.class::isInstance)
                    .map(String.class::cast).toList();
                appendEvidence(out, refs, records);
            } else out.append("No quoted entity mentions available.\n");
        }
        return out.toString();
    }

    private static void appendEvidence(StringBuilder out, List<String> ids,
                                       Map<String, GraphEvidence> records) {
        if (ids == null || ids.isEmpty()) {
            out.append("No supporting quotes recorded.\n");
            return;
        }
        Set<String> distinct = new LinkedHashSet<>(ids);
        int count = 0;
        for (String id : distinct) {
            GraphEvidence evidence = records.get(id);
            if (evidence == null) continue;
            count++;
            out.append("\nReported quotation ").append(count);
            if (evidence.getPageNumber() != null) out.append(" | PDF page ").append(evidence.getPageNumber());
            if (evidence.getStartOffset() != null) {
                out.append(" | extracted-text span ").append(evidence.getStartOffset())
                   .append("..").append(evidence.getEndOffset());
            }
            if (evidence.getReviewStatus() != null) {
                out.append(" | ").append(evidence.getReviewStatus());
            }
            out.append("\n\"").append(evidence.getQuote() == null || evidence.getQuote().isBlank()
                ? "[No quotation returned]" : evidence.getQuote()).append("\"\n");
        }
        if (count == 0) out.append("Referenced evidence records were not found.\n");
    }
}

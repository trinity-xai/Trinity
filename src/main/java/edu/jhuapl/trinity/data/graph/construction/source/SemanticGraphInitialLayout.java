package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphEdge;
import edu.jhuapl.trinity.data.graph.GraphNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Deterministic, view-only initial positions for a semantic relationship graph.
 * No node, evidence or hierarchy assertions are modified by the placement.
 * The existing Context Graph controls can subsequently apply any 3D layout.
 */
public final class SemanticGraphInitialLayout {
    private SemanticGraphInitialLayout() { }

    public static void assign(GraphDirectedCollection graph, BooleanSupplier cancelled) {
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Map<String, Set<String>> neighbors = new HashMap<>();
        for (GraphNode node : graph.getNodes()) {
            nodes.put(node.getEntityID(), node);
            neighbors.put(node.getEntityID(), new HashSet<>());
        }
        for (GraphEdge edge : graph.getEdges()) {
            if (neighbors.containsKey(edge.getStartID()) && neighbors.containsKey(edge.getEndID())) {
                neighbors.get(edge.getStartID()).add(edge.getEndID());
                neighbors.get(edge.getEndID()).add(edge.getStartID());
            }
        }
        List<List<String>> components = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        for (String first : nodes.keySet().stream().sorted().toList()) {
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            if (!visited.add(first)) continue;
            List<String> component = new ArrayList<>();
            ArrayDeque<String> queue = new ArrayDeque<>();
            queue.add(first);
            while (!queue.isEmpty()) {
                String next = queue.removeFirst();
                component.add(next);
                for (String other : neighbors.get(next).stream().sorted().toList()) {
                    if (visited.add(other)) queue.addLast(other);
                }
            }
            components.add(component);
        }
        components.sort(Comparator.<List<String>>comparingInt(List::size).reversed()
            .thenComparing(list -> list.stream().sorted().findFirst().orElse("")));
        int count = components.size();
        int columns = Math.max(1, (int) Math.ceil(Math.sqrt(count)));
        double spacing = 360.0;
        for (int c = 0; c < count; c++) {
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            List<String> component = components.get(c);
            component.sort(Comparator.<String>comparingInt(id -> neighbors.get(id).size())
                .reversed().thenComparing(id -> id));
            double centerX = ((c % columns) - (columns - 1) / 2.0) * spacing;
            double centerZ = ((c / columns) - (Math.ceil((double) count / columns) - 1) / 2.0) * spacing;
            for (int i = 0; i < component.size(); i++) {
                double angle = i * Math.PI * (3.0 - Math.sqrt(5.0));
                double radius = i == 0 ? 0 : Math.min(140.0, 22.0 * Math.sqrt(i));
                double y = 24.0 * Math.sin(angle * 0.7);
                GraphNode node = nodes.get(component.get(i));
                node.setVector(new ArrayList<>(List.of(
                    centerX + radius * Math.cos(angle), y,
                    centerZ + radius * Math.sin(angle))));
            }
        }
    }
}

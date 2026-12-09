package edu.jhuapl.trinity.javafx.components.panes;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphEdge;
import edu.jhuapl.trinity.data.graph.GraphNode;
import edu.jhuapl.trinity.data.graph.construction.source.KnowledgeGraphExtractionConfig;
import edu.jhuapl.trinity.data.graph.construction.source.SourceDocumentSnapshot;
import edu.jhuapl.trinity.data.graph.construction.source.SourceSemanticExtractionEngine;
import edu.jhuapl.trinity.data.graph.construction.source.SemanticExtractionProgress;
import edu.jhuapl.trinity.data.graph.construction.source.SemanticExtractionCheckpoint;
import edu.jhuapl.trinity.data.graph.construction.source.SemanticGraphRefinement;
import edu.jhuapl.trinity.data.graph.semantics.GraphPredicateDefinition;
import edu.jhuapl.trinity.data.graph.semantics.GraphPredicateFamily;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticCatalog;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import javafx.stage.FileChooser;

import java.io.File;
import java.util.ArrayList;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Resizable, modeless Hyperdrive workspace for one-document semantic extraction.
 * Only configures and presents the operation: HyperdrivePane owns transport,
 * cancellation, authentication, and publication into Context Graph 3D.
 */
public final class KnowledgeGraphExtractionPane extends LitPathPane {
    public record RunRequest(SourceDocumentSnapshot source, KnowledgeGraphExtractionConfig config,
                             boolean diagnostic, SemanticExtractionCheckpoint input) {
        public RunRequest(SourceDocumentSnapshot source, KnowledgeGraphExtractionConfig config, boolean diagnostic) {
            this(source, config, diagnostic, null);
        }
    }

    private final ChoiceBox<SourceDocumentSnapshot> sourceChoice = new ChoiceBox<>();
    private final ChoiceBox<KnowledgeGraphExtractionConfig.WindowStrategy> strategy = new ChoiceBox<>();
    private final Spinner<Integer> windowCharacters = new Spinner<>(512, 40000, 6000, 250);
    private final Spinner<Integer> overlapCharacters = new Spinner<>(0, 10000, 600, 100);
    private final Spinner<Integer> maxEntities = new Spinner<>(1, 500, 40, 5);
    private final Spinner<Integer> maxRelations = new Spinner<>(1, 500, 40, 5);
    private final ChoiceBox<String> executionMode = new ChoiceBox<>();
    private final MenuButton inputActions = new MenuButton("Extraction Input");
    private final Label inputStatus = new Label("New extraction from source");
    private final ChoiceBox<SemanticExtractionCheckpoint> checkpointChoice = new ChoiceBox<>();
    private final Button saveCheckpoint = new Button("Save Checkpoint...");
    private final Label checkpointStatus = new Label("No completed phase available.");
    private SemanticExtractionCheckpoint input;
    private List<SourceDocumentSnapshot> availableSources = List.of();
    private boolean loadingInput;
    private boolean savingCheckpoint;
    private final CheckBox initialIdentity = new CheckBox("Initial identity reconciliation (multiple windows)");
    private final CheckBox documentLinking = new CheckBox("Document linking (multiple windows)");
    private final CheckBox semanticReview = new CheckBox("Semantic review");
    private final CheckBox hierarchyEnrichment = new CheckBox("Hierarchy enrichment");
    private final CheckBox lateIdentity = new CheckBox("Late identity reconciliation");
    private final Label modelLabel = new Label();
    private final Label planLabel = new Label();
    private final Label validationLabel = new Label();
    private final ListView<String> windowPreview = new ListView<>();
    private final Label activityLabel = new Label("Not running");
    private final Label acceptedLabel = new Label("0 entities / 0 claims / 0 rejected");
    private final ProgressBar progressBar = new ProgressBar(0);
    private final TextArea resultSummary = new TextArea();
    private final Button start = new Button("Start Extraction");
    private final Button cancel = new Button("Cancel");
    private final Button openGraph = new Button("Open in Context Graph 3D");
    private final TabPane tabs = new TabPane();
    private final Tab configureTab = new Tab("Configure");
    private final Tab progressResultsTab = new Tab("Progress & Results");
    private final Consumer<RunRequest> runAction;
    private final Runnable cancelAction;
    private final Runnable openGraphAction;
    private KnowledgeGraphExtractionConfig lastValidConfig;
    private boolean running;

    public KnowledgeGraphExtractionPane(Scene scene, Pane parent,
            List<SourceDocumentSnapshot> sources, String model, String effort,
            KnowledgeGraphExtractionConfig initial,
            Consumer<RunRequest> runAction, Runnable cancelAction, Runnable openGraphAction) {
        super(scene, parent, 760, 650, new BorderPane(),
            "Knowledge Graph Extraction", " Source-Grounded", 250.0, 350.0);
        this.runAction = runAction;
        this.cancelAction = cancelAction;
        this.openGraphAction = openGraphAction;
        this.lastValidConfig = initial;
        setMinWidth(550);
        setMinHeight(430);
        setPickOnBounds(false);
        setFocusTraversable(false);

        for (Spinner<Integer> spinner : List.of(windowCharacters, overlapCharacters,
                maxEntities, maxRelations)) {
            spinner.setEditable(true);
            spinner.setPrefWidth(135);
            spinner.setMaxWidth(Double.MAX_VALUE);
            spinner.valueProperty().addListener((obs, oldValue, value) -> refreshPlan());
            spinner.getEditor().textProperty().addListener((obs, oldText, text) -> refreshPlan());
            spinner.getEditor().focusedProperty().addListener((obs, wasFocused, focused) -> {
                if (!focused) commitSpinner(spinner);
            });
        }
        strategy.getItems().setAll(KnowledgeGraphExtractionConfig.WindowStrategy.SEMANTIC,
            KnowledgeGraphExtractionConfig.WindowStrategy.FIXED);
        strategy.setConverter(new StringConverter<>() {
            @Override public String toString(KnowledgeGraphExtractionConfig.WindowStrategy value) {
                return value == null ? "" : value == KnowledgeGraphExtractionConfig.WindowStrategy.SEMANTIC
                    ? "Semantic-aware" : "Fixed character windows";
            }
            @Override public KnowledgeGraphExtractionConfig.WindowStrategy fromString(String value) {
                return value != null && value.startsWith("Semantic")
                    ? KnowledgeGraphExtractionConfig.WindowStrategy.SEMANTIC
                    : KnowledgeGraphExtractionConfig.WindowStrategy.FIXED;
            }
        });
        strategy.setMaxWidth(Double.MAX_VALUE);
        strategy.valueProperty().addListener((obs, oldValue, value) -> refreshPlan());

        sourceChoice.setConverter(new StringConverter<>() {
            @Override public String toString(SourceDocumentSnapshot source) {
                return source == null ? "" : source.sourceName() + " ("
                    + source.passages().size() + " passages)";
            }
            @Override public SourceDocumentSnapshot fromString(String value) { return null; }
        });
        sourceChoice.setMaxWidth(Double.MAX_VALUE);
        sourceChoice.valueProperty().addListener((obs, oldValue, value) -> refreshPlan());
        executionMode.getItems().setAll("Diagnose first window", "Extract entire document");
        executionMode.getSelectionModel().selectLast();
        executionMode.setMaxWidth(Double.MAX_VALUE);
        executionMode.valueProperty().addListener((obs, oldValue, value) -> {
            start.setText(input != null ? "Run Selected Phases" : "Diagnose first window".equals(value) ? "Run Diagnostic" : "Start Extraction");
        });

        VBox configuration = new VBox(10);
        configuration.setPadding(new Insets(12));
        MenuItem newExtraction = new MenuItem("New extraction from source");
        newExtraction.setOnAction(e -> clearInput());
        MenuItem refine = new MenuItem("Refine exported graph JSON...");
        refine.setOnAction(e -> chooseInput(true));
        MenuItem resume = new MenuItem("Resume extraction checkpoint...");
        resume.setOnAction(e -> chooseInput(false));
        inputActions.getItems().addAll(newExtraction, refine, resume);
        inputStatus.setWrapText(true);
        configuration.getChildren().addAll(inputActions, inputStatus,
            new Label("Source document"), sourceChoice,
            new Label("Model and reasoning setting"), modelLabel,
            new Label("Window strategy"), strategy);
        GridPane options = new GridPane();
        options.setHgap(14);
        options.setVgap(7);
        addOption(options, 0, "Maximum window characters", windowCharacters);
        addOption(options, 1, "Overlap characters", overlapCharacters);
        addOption(options, 2, "Target entities per request", maxEntities);
        addOption(options, 3, "Target relationships per request", maxRelations);
        configuration.getChildren().addAll(options,
            new Label("Targets guide the model; valid responses may exceed them."));
        configuration.getChildren().add(new Label("Optional extraction phases (in execution order)"));
        for (CheckBox phase : List.of(initialIdentity, documentLinking, semanticReview, hierarchyEnrichment, lateIdentity)) {
            phase.selectedProperty().addListener((obs, oldValue, value) -> refreshPlan());
            configuration.getChildren().add(phase);
        }
        configuration.getChildren().add(new Label("Local extraction is required only for new runs. Graph construction is always required."));
        Button reset = new Button("Reset defaults");
        reset.setOnAction(e -> {
            applyConfig(input == null ? KnowledgeGraphExtractionConfig.defaults() : input.config());
            refreshInputControls();
        });
        configuration.getChildren().addAll(reset, planLabel, validationLabel,
            new Label("Planned windows (source locations; text is not modified)"), windowPreview,
            new Label("Execution mode"), executionMode, start);
        windowPreview.setPrefHeight(130);
        windowPreview.setMinHeight(75);
        VBox.setVgrow(windowPreview, Priority.ALWAYS);
        start.setMaxWidth(Double.MAX_VALUE);
        start.setOnAction(e -> {
            commitSpinner(windowCharacters);
            commitSpinner(overlapCharacters);
            commitSpinner(maxEntities);
            commitSpinner(maxRelations);
            KnowledgeGraphExtractionConfig config = readConfig();
            SourceDocumentSnapshot source = sourceChoice.getValue();
            if (config != null && source != null && !running) {
                lastValidConfig = config;
                runAction.accept(new RunRequest(source, config,
                    input == null && "Diagnose first window".equals(executionMode.getValue()), input));
            }
        });
        ScrollPane configScroll = new ScrollPane(configuration);
        configScroll.setFitToWidth(true);
        configScroll.setFitToHeight(true);
        configureTab.setContent(configScroll);

        progressBar.setMaxWidth(Double.MAX_VALUE);
        activityLabel.setWrapText(true);
        acceptedLabel.setWrapText(true);
        cancel.setDisable(true);
        cancel.setOnAction(e -> cancelAction.run());
        resultSummary.setEditable(false);
        resultSummary.setWrapText(true);
        resultSummary.setMinHeight(260);
        resultSummary.setPrefRowCount(19);
        resultSummary.setText("No extraction has been run in this workspace.");
        openGraph.setDisable(true);
        openGraph.setOnAction(e -> openGraphAction.run());

        checkpointChoice.setConverter(new StringConverter<>() {
            @Override public String toString(SemanticExtractionCheckpoint value) {
                if (value == null) return "";
                if (value.parentGraph() != null && value.history().isEmpty()) return "Reconstructed parent graph";
                return (value.parentGraph() == null ? "After " : "Refinement after ")
                    + value.after().name().replace('_', ' ') + " (" + value.claims().size() + " claims)";
            }
            @Override public SemanticExtractionCheckpoint fromString(String value) { return null; }
        });
        checkpointChoice.setMaxWidth(Double.MAX_VALUE);
        checkpointChoice.valueProperty().addListener((obs, oldValue, value) -> updateCheckpointControls());
        saveCheckpoint.setDisable(true);
        saveCheckpoint.setOnAction(e -> saveSelectedCheckpoint());
        checkpointStatus.setWrapText(true);
        VBox progressResultsContent = new VBox(12,
            new Label("Knowledge extraction status"), activityLabel, progressBar,
            acceptedLabel, cancel, new Label("Completed phase checkpoints (explicit save; includes source content)"),
            checkpointChoice, saveCheckpoint, checkpointStatus,
            new Label("Results and diagnostics"), resultSummary, openGraph);
        progressResultsContent.setPadding(new Insets(12));
        VBox.setVgrow(resultSummary, Priority.ALWAYS);
        ScrollPane progressResultsScroll = new ScrollPane(progressResultsContent);
        progressResultsScroll.setFitToWidth(true);
        progressResultsScroll.setFitToHeight(true);
        progressResultsTab.setContent(progressResultsScroll);

        tabs.getTabs().addAll(configureTab, progressResultsTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        ((BorderPane) contentPane).setCenter(tabs);
        applyConfig(initial);
        setAvailableSources(sources, model, effort);
    }

    private static void addOption(GridPane options, int row, String title, Spinner<Integer> spinner) {
        options.add(new Label(title), 0, row);
        options.add(spinner, 1, row);
    }

    private static void commitSpinner(Spinner<Integer> spinner) {
        try { spinner.commitValue(); }
        catch (RuntimeException invalid) { /* readConfig reports invalid settings before submission. */ }
    }

    private void applyConfig(KnowledgeGraphExtractionConfig config) {
        strategy.setValue(config.windowStrategy());
        windowCharacters.getValueFactory().setValue(config.maxWindowCharacters());
        overlapCharacters.getValueFactory().setValue(config.overlapCharacters());
        maxEntities.getValueFactory().setValue(config.maxEntities());
        maxRelations.getValueFactory().setValue(config.maxRelations());
        initialIdentity.setSelected(config.initialIdentityReconciliation());
        documentLinking.setSelected(config.documentLinking());
        semanticReview.setSelected(config.semanticReview());
        hierarchyEnrichment.setSelected(config.hierarchyEnrichment());
        lateIdentity.setSelected(config.lateIdentityReconciliation());
        refreshPlan();
    }

    public KnowledgeGraphExtractionConfig lastValidConfig() { return lastValidConfig; }

    public void setAvailableSources(List<SourceDocumentSnapshot> sources, String model, String effort) {
        availableSources = List.copyOf(sources);
        SourceDocumentSnapshot selected = sourceChoice.getValue();
        sourceChoice.getItems().setAll(sources);
        if (input != null && !sourceChoice.getItems().contains(input.source())) sourceChoice.getItems().add(input.source());
        SourceDocumentSnapshot match = sources.stream()
            .filter(s -> selected != null && s.documentId().equals(selected.documentId())
                && s.documentRevision().equals(selected.documentRevision()))
            .findFirst().orElse(sources.isEmpty() ? null : sources.get(0));
        sourceChoice.setValue(input == null ? match : input.source());
        modelLabel.setText((model == null ? "Not selected" : model)
            + "    |    reasoning: " + (effort == null ? "provider default" : effort));
        refreshPlan();
    }

    private KnowledgeGraphExtractionConfig readConfig() {
        try {
            // Read editor text so an uncommitted, invalid value is not silently
            // replaced by the previous valid spinner value at execution time.
            KnowledgeGraphExtractionConfig selected = new KnowledgeGraphExtractionConfig(strategy.getValue(),
                editorInteger(windowCharacters), editorInteger(overlapCharacters),
                editorInteger(maxEntities), editorInteger(maxRelations),
                initialIdentity.isSelected(), documentLinking.isSelected(),
                semanticReview.isSelected(), hierarchyEnrichment.isSelected(), lateIdentity.isSelected());
            return input == null ? selected : input.remaining(selected);
        } catch (RuntimeException invalid) {
            validationLabel.setText(invalid.getMessage());
            return null;
        }
    }

    private static int editorInteger(Spinner<Integer> spinner) {
        return Integer.parseInt(spinner.getEditor().getText().strip().replace(",", ""));
    }

    private void refreshPlan() {
        if (planLabel == null || sourceChoice == null) return;
        KnowledgeGraphExtractionConfig config = readConfig();
        SourceDocumentSnapshot source = sourceChoice.getValue();
        windowPreview.getItems().clear();
        if (config == null || source == null) {
            planLabel.setText("Unable to plan windows");
            start.setDisable(true);
            return;
        }
        try {
            List<List<SourceSemanticExtractionEngine.Window>> planned =
                SourceSemanticExtractionEngine.batches(source, config);
            int requests = SourceSemanticExtractionEngine.remainingRequestCount(source, config, input);
            planLabel.setText(planned.size() + " source windows / " + source.passages().size()
                + " original passages; " + requests + " estimated new model requests; review and late identity counts determined during extraction");
            int show = Math.min(40, planned.size());
            for (int i = 0; i < show; i++) {
                var window = planned.get(i).get(0);
                var first = window.segments().get(0);
                windowPreview.getItems().add(window.windowId() + "  " + window.text().length()
                    + " chars  |  " + window.segments().size() + " source slices  |  "
                    + first.passageId() + ":" + first.offsetWithinPassage());
            }
            if (planned.size() > show) {
                windowPreview.getItems().add("... " + (planned.size() - show) + " more windows");
            }
            validationLabel.setText("");
            start.setDisable(running || loadingInput || planned.isEmpty());
        } catch (RuntimeException invalid) {
            planLabel.setText("Unable to plan windows");
            validationLabel.setText(invalid.getMessage());
            start.setDisable(true);
        }
    }

    private void clearInput() {
        if (running || loadingInput) return;
        input = null;
        SourceDocumentSnapshot selected = sourceChoice.getValue();
        sourceChoice.getItems().setAll(availableSources);
        sourceChoice.setValue(selected != null && availableSources.contains(selected) ? selected
            : availableSources.isEmpty() ? null : availableSources.get(0));
        inputStatus.setText("New extraction from source");
        applyConfig(KnowledgeGraphExtractionConfig.defaults());
        refreshInputControls();
    }

    private void chooseInput(boolean refine) {
        if (running || loadingInput) return;
        SourceDocumentSnapshot selected = sourceChoice.getValue();
        if (refine && selected == null) {
            inputStatus.setText("Import and select the original source document before refining its graph.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle(refine ? "Load exported source graph" : "Load semantic extraction checkpoint");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        File file = chooser.showOpenDialog(getScene() == null ? null : getScene().getWindow());
        if (file == null) return;
        loadingInput = true;
        inputStatus.setText("Validating input...");
        refreshInputControls();
        Task<SemanticExtractionCheckpoint> load = new Task<>() {
            @Override protected SemanticExtractionCheckpoint call() throws Exception {
                return refine ? SemanticGraphRefinement.read(file, selected) : SemanticExtractionCheckpoint.read(file);
            }
        };
        load.setOnSucceeded(e -> {
            loadingInput = false;
            input = load.getValue();
            if (!sourceChoice.getItems().contains(input.source())) sourceChoice.getItems().add(input.source());
            sourceChoice.setValue(input.source());
            applyConfig(input.config());
            executionMode.setValue("Extract entire document");
            inputStatus.setText((refine ? "Reconstructed graph; local extraction skipped. Original retired-assertion keys are unavailable; enrichment may reintroduce earlier removed assertions. "
                : "Checkpoint loaded after " + input.after().name().replace('_', ' ') + ". ")
                + input.mentions().size() + " mentions / " + input.claims().size() + " claims. Select remaining phases.");
            refreshInputControls();
            refreshPlan();
        });
        load.setOnFailed(e -> {
            loadingInput = false;
            // Only our controlled validation errors may be shown; Jackson exceptions can contain source content.
            Throwable failure = load.getException();
            String detail = failure instanceof SemanticExtractionCheckpoint.InputValidationException
                ? failure.getMessage() : "Input could not be read or validated.";
            inputStatus.setText(detail + " Previous input unchanged. Check original revision and window settings.");
            refreshInputControls();
            refreshPlan();
        });
        Thread worker = new Thread(load, "trinity-semantic-input-load");
        worker.setDaemon(true); worker.start();
    }

    private void refreshInputControls() {
        boolean busy = running || loadingInput;
        inputActions.setDisable(busy);
        sourceChoice.setDisable(busy || input != null);
        strategy.setDisable(busy || input != null);
        windowCharacters.setDisable(busy || input != null);
        overlapCharacters.setDisable(busy || input != null);
        executionMode.setDisable(busy || input != null);
        maxEntities.setDisable(busy); maxRelations.setDisable(busy);
        List<CheckBox> boxes = List.of(initialIdentity, documentLinking, semanticReview, hierarchyEnrichment, lateIdentity);
        var phases = SemanticExtractionCheckpoint.Phase.values();
        for (int i = 0; i < boxes.size(); i++) {
            boolean permitted = input == null || input.permits(phases[i + 1]);
            if (!permitted) boxes.get(i).setSelected(false);
            boxes.get(i).setDisable(busy || !permitted);
        }
        start.setText(input != null ? "Run Selected Phases" : "Diagnose first window".equals(executionMode.getValue())
            ? "Run Diagnostic" : "Start Extraction");
        start.setDisable(busy || sourceChoice.getValue() == null);
    }

    /** Called only with a complete detached phase barrier on the JavaFX thread. */
    public void checkpointAvailable(SemanticExtractionCheckpoint checkpoint) {
        checkpointChoice.getItems().removeIf(old -> old.after() == checkpoint.after());
        checkpointChoice.getItems().add(checkpoint);
        checkpointChoice.setValue(checkpoint);
        checkpointStatus.setText("Completed phase available. Save explicitly to retain across sessions.");
        updateCheckpointControls();
    }

    private void updateCheckpointControls() {
        saveCheckpoint.setDisable(savingCheckpoint || checkpointChoice.getValue() == null);
    }

    private void saveSelectedCheckpoint() {
        var checkpoint = checkpointChoice.getValue();
        if (checkpoint == null || savingCheckpoint) return;
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save semantic extraction checkpoint (contains source content)");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Semantic checkpoint JSON", "*.json"));
        chooser.setInitialFileName("semantic-checkpoint-" + checkpoint.after().name().toLowerCase(java.util.Locale.ROOT) + ".json");
        File destination = chooser.showSaveDialog(getScene() == null ? null : getScene().getWindow());
        if (destination == null) return;
        savingCheckpoint = true;
        updateCheckpointControls();
        Task<Void> save = new Task<>() {
            @Override protected Void call() throws Exception { checkpoint.write(destination); return null; }
        };
        save.setOnSucceeded(e -> {
            savingCheckpoint = false; updateCheckpointControls(); checkpointStatus.setText("Checkpoint saved.");
        });
        save.setOnFailed(e -> {
            savingCheckpoint = false; updateCheckpointControls(); checkpointStatus.setText("Checkpoint save failed. Destination may be incomplete.");
        });
        Thread worker = new Thread(save, "trinity-semantic-checkpoint-save");
        worker.setDaemon(true); worker.start();
    }

    /** Bind the new run's state to the *same* JavaFX Task used by Hyperdrive's circular indicator. */
    public void beginRun(Task<?> task, boolean diagnostic, int planned) {
        running = true;
        checkpointChoice.getItems().clear();
        checkpointStatus.setText("Completed phase states will appear here; nothing is saved automatically.");
        refreshInputControls();
        start.setDisable(true);
        cancel.setDisable(false);
        openGraph.setDisable(true);
        progressBar.progressProperty().unbind();
        progressBar.progressProperty().bind(task.progressProperty());
        activityLabel.textProperty().unbind();
        activityLabel.textProperty().bind(task.messageProperty());
        acceptedLabel.setText("0 entities / 0 claims / 0 rejected; " + (diagnostic ? "1 request" : "estimated " + planned + " requests"));
        resultSummary.setText("Extraction in progress. The configured source and model are frozen for this run.");
        tabs.getSelectionModel().select(progressResultsTab);
    }

    public void updateCounts(SourceSemanticExtractionEngine.WindowProgress counts) {
        acceptedLabel.setText(counts.acceptedEntities()
            + " merged mentions / " + counts.acceptedRelations() + " candidate claims / "
            + counts.rejectedRecords() + " rejected");
    }

    private void finishRun() {
        running = false;
        refreshInputControls();
        progressBar.progressProperty().unbind();
        activityLabel.textProperty().unbind();
        cancel.setDisable(true);
        refreshPlan();
        tabs.getSelectionModel().select(progressResultsTab);
    }

    public void diagnosticComplete(SourceSemanticExtractionEngine.Diagnostic result) {
        finishRun();
        activityLabel.setText("Diagnostic complete");
        progressBar.setProgress(1);
        resultSummary.setText("Diagnostic completed successfully. No graph was published.\n\n"
            + "Window: " + result.windowId() + "\n"
            + "Source characters: " + result.sourceCharacters() + "\n"
            + "Accepted entities: " + result.acceptedEntities() + "\n"
            + "Accepted relationships: " + result.acceptedRelations() + "\n"
            + "Relationship endpoint entities recovered: " + result.endpointEntitiesRecovered() + "\n"
            + "Entity/endpoint kinds inferred: " + result.endpointKindsInferred() + "\n"
            + "Unresolved kinds retained as OTHER: " + result.endpointKindsUnresolved() + "\n"
            + "Conflicting explicit kinds (not merged): " + result.endpointKindConflicts() + "\n"
            + "Rejected records: " + result.rejectedRecords() + "\n"
            + "Quotations are LLM-reported; no text-match validation is required.\n\n"
            + formatRejectionReasons(result.rejectionReasons()));
    }

    public void extractionComplete(SourceSemanticExtractionEngine.Result result) {
        finishRun();
        activityLabel.setText("Extraction complete");
        progressBar.setProgress(1);
        GraphDirectedCollection graph = result.graph();
        resultSummary.setText(summarize(graph, result));
        openGraph.setDisable(false);
    }

    public void executionFailed(String message) { executionFailed(message, null); }

    public void executionFailed(String message, SemanticExtractionProgress.Snapshot snapshot) {
        finishRun();
        activityLabel.setText("Extraction failed");
        progressBar.setProgress(snapshot == null ? 0 : Math.min(0.99, snapshot.overallProgress()));
        resultSummary.setText("Extraction failed; no partial graph published.\n\n" + message
            + terminalRequestSummary(snapshot));
    }

    public void executionCancelled() { executionCancelled(null); }

    public void executionCancelled(SemanticExtractionProgress.Snapshot snapshot) {
        finishRun();
        activityLabel.setText("Extraction cancelled");
        progressBar.setProgress(snapshot == null ? 0 : Math.min(0.99, snapshot.overallProgress()));
        resultSummary.setText("Extraction cancelled; no partial graph published." + terminalRequestSummary(snapshot));
    }

    private static String terminalRequestSummary(SemanticExtractionProgress.Snapshot snapshot) {
        if (snapshot == null) return "";
        // Cancellation may reach the FX handler before the coordinator publishes its terminal snapshot.
        return "\n\nPhase: " + snapshot.phase() + "\nValidated: " + snapshot.completed()
            + "/" + snapshot.planned() + "\nFailed: " + snapshot.failed()
            + "\nAborted: " + (snapshot.cancelled() + snapshot.active() + snapshot.queued())
            + "\nTotal validated batches: " + snapshot.totalValidated() + "/" + snapshot.totalPlanned()
            + "\nAdditional JSON retry attempts: " + snapshot.retryAttempts();
    }

    private static String formatRejectionReasons(Map<String, Integer> reasons) {
        if (reasons.isEmpty()) return "  None\n";
        StringBuilder builder = new StringBuilder();
        reasons.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
            .forEach(entry -> builder.append("  ").append(entry.getKey())
                .append(": ").append(entry.getValue()).append('\n'));
        return builder.toString();
    }

    private static String summarize(GraphDirectedCollection graph,
                                    SourceSemanticExtractionEngine.Result result) {
        Map<String, Set<String>> neighbors = new HashMap<>();
        Map<String, Integer> kinds = new HashMap<>();
        for (GraphNode node : graph.getNodes()) {
            neighbors.put(node.getEntityID(), new HashSet<>());
            kinds.merge(node.getNodeKind() == null ? "OTHER" : node.getNodeKind(), 1, Integer::sum);
        }
        Map<String, Integer> predicates = new HashMap<>();
        Map<GraphPredicateFamily, Integer> families = new HashMap<>();
        GraphSemanticCatalog catalog = GraphSemanticCatalog.forGraph(graph);
        int hierarchical = 0;
        int classifications = 0;
        for (GraphEdge edge : graph.getEdges()) {
            Set<String> a = neighbors.get(edge.getStartID());
            Set<String> b = neighbors.get(edge.getEndID());
            if (a != null && b != null) {
                a.add(edge.getEndID());
                b.add(edge.getStartID());
            }
            var resolved = catalog.resolve(edge.getRelationship());
            String predicate = resolved.predicateId() == null ? "UNKNOWN" : resolved.predicateId();
            predicates.merge(predicate, 1, Integer::sum);
            GraphPredicateDefinition definition = resolved.definition();
            if (definition != null) families.merge(definition.getFamily(), 1, Integer::sum);
            if (definition != null && Boolean.TRUE.equals(definition.getHierarchy())) hierarchical++;
            if ("INSTANCE_OF".equals(predicate)) classifications++;
        }
        int isolated = 0;
        for (Set<String> set : neighbors.values()) if (set.isEmpty()) isolated++;
        int components = 0;
        int largest = 0;
        Set<String> seen = new HashSet<>();
        for (String id : neighbors.keySet()) {
            if (!seen.add(id)) continue;
            components++;
            int count = 0;
            ArrayDeque<String> queue = new ArrayDeque<>();
            queue.add(id);
            while (!queue.isEmpty()) {
                String current = queue.removeFirst();
                count++;
                for (String next : neighbors.get(current)) if (seen.add(next)) queue.addLast(next);
            }
            largest = Math.max(largest, count);
        }
        StringBuilder summary = new StringBuilder("Source-grounded graph extraction completed\n\n");
        if (graph.getRunProvenance() != null && graph.getRunProvenance().getParameters().containsKey("extractionInputMode")) {
            var params = graph.getRunProvenance().getParameters();
            summary.append("Input mode: ").append(params.get("extractionInputMode")).append('\n')
                .append("Resumed after: ").append(params.get("resumedAfterPhase")).append('\n')
                .append("Inherited mentions / candidate claims: ").append(params.get("inheritedCandidateMentions"))
                .append(" / ").append(params.get("inheritedCandidateClaims")).append('\n')
                .append("Request and rejection counts below describe this execution; prior history is in provenance.\n");
            if (Boolean.TRUE.equals(params.get("identityResolutionReplay")))
                summary.append("Late identity decisions below were restored, not requested again.\n");
            summary.append('\n');
        }
        summary.append("Validated request batches: ").append(result.requests()).append('\n')
            .append("Network request attempts: ").append(graph.getRunProvenance() == null ? result.requests() : graph.getRunProvenance()
                .getParameters().getOrDefault("extractionNetworkAttempts", result.requests())).append('\n')
            .append("Additional enrichment JSON retry attempts: ").append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("hierarchyEnrichmentJsonRetries", 0)).append('\n')
            .append("Window-only mention records (passage unresolved): ").append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("windowOnlyMentionRecords", 0)).append('\n')
            .append("Window-only claim records (passage unresolved): ").append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("windowOnlyClaimRecords", 0)).append('\n')
            .append("Initial verified aliases: ").append(result.explicitAliases()).append('\n')
            .append("Document-wide relationship candidates: ").append(result.documentLinkClaims()).append('\n')
            .append("Document-wide hierarchy candidates: ").append(result.documentHierarchyClaims()).append('\n')
            .append("Initial catalog entities absent from all linking prompts: ").append(result.contextNamesOmitted()).append('\n')
            .append("New document-wide entity identities: ").append(result.newDocumentLinkEntities()).append('\n')
            .append("Relationship endpoint entities recovered: ").append(result.endpointEntitiesRecovered()).append('\n')
            .append("Entity/endpoint kinds inferred: ").append(result.endpointKindsInferred()).append('\n')
            .append("Unresolved kinds initially retained as OTHER: ").append(result.endpointKindsUnresolved()).append('\n')
            .append("Unresolved kinds upgraded on later evidence: ").append(result.endpointKindsUpgraded()).append('\n')
            .append("Conflicting explicit kinds (not merged): ").append(result.endpointKindConflicts()).append('\n')
            .append("Classification endpoint kinds normalized: ")
            .append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("classificationEndpointKindsNormalized", 0)).append('\n')
            .append("Identity names with conflicting kinds (review): ")
            .append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("identityNamesWithConflictingKinds", 0)).append('\n')
            .append("Semantic review requests: ").append(result.reviewRequests()).append('\n')
            .append("Review claims assigned / eligible: ").append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("semanticReviewAssignedClaims", 0)).append(" / ")
            .append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("semanticReviewEligibleClaims", 0)).append('\n')
            .append("Model review actions returned: ").append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("semanticReviewModelActionsReturned", 0)).append('\n')
            .append("Rejected review actions: ").append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("semanticReviewRejectedActions", 0)).append('\n')
            .append("Review claims omitted due to prompt limits: ")
            .append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("semanticReviewClaimsOmittedFromPrompt", 0)).append('\n')
            .append("LLM review corrections applied (UNREVIEWED): ").append(result.reviewCorrections()).append('\n')
            .append("LLM review claims removed with audit trail: ").append(result.reviewRemovals()).append('\n')
            .append("LLM review claims flagged for inspection: ").append(result.reviewFlags()).append('\n')
            .append("LLM identity merge suggestions (NOT applied): ").append(result.reviewMergeSuggestions()).append('\n')
            .append("Hierarchy enrichment requests: ").append(result.enrichmentRequests()).append('\n')
            .append("Enrichment candidate claims: ").append(result.enrichmentClaims()).append('\n')
            .append("Enrichment assertions skipped after review: ").append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("hierarchyEnrichmentRetiredAssertionsSkipped", 0)).append('\n')
            .append("Enrichment new entity identities: ").append(result.enrichmentNewEntities()).append('\n')
            .append("New enrichment identities without an accepted enrichment relationship: ")
            .append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("hierarchyEnrichmentStandaloneNewIdentities", 0)).append('\n')
            .append("Late identity requests: ").append(runMetric(graph, "lateIdentityRequests")).append('\n')
            .append("Late identity typed names selected / total: ")
            .append(runMetric(graph, "lateIdentityCandidateTypedNames")).append(" / ")
            .append(runMetric(graph, "lateIdentityTypedNames")).append('\n')
            .append("Late identity repeated names screened / suspected: ")
            .append(runMetric(graph, "lateIdentityScreenedRepeatedNames")).append(" / ")
            .append(runMetric(graph, "lateIdentitySuspiciousRepeatedNames")).append('\n')
            .append("Late identity scope / explicit alias pairs: ")
            .append(runMetric(graph, "lateIdentityScopePairs")).append(" / ")
            .append(runMetric(graph, "lateIdentityAliasPairs")).append('\n')
            .append("Late identity weak alias lookups skipped: ")
            .append(runMetric(graph, "lateIdentityWeakAliasLookupsSkipped")).append('\n')
            .append("Late identity occurrence groups / candidate pairs: ")
            .append(runMetric(graph, "lateIdentityOccurrenceGroups")).append(" / ")
            .append(runMetric(graph, "lateIdentityCandidatePairs")).append('\n')
            .append("Late identity occurrences with / without candidates: ")
            .append(runMetric(graph, "lateIdentityOccurrencesWithCandidates")).append(" / ")
            .append(runMetric(graph, "lateIdentityOccurrencesWithoutCandidates")).append('\n')
            .append("Late identity merges / distinctions / flags: ")
            .append(runMetric(graph, "lateIdentityMerges")).append(" / ")
            .append(runMetric(graph, "lateIdentityDistinctions")).append(" / ")
            .append(runMetric(graph, "lateIdentityFlags")).append('\n')
            .append("Consistent scoped occurrence consolidations: ").append(runMetric(graph, "lateIdentityScopedConsolidations")).append('\n')
            .append("Contextual identities / provisional identities: ")
            .append(runMetric(graph, "lateIdentityContextualNodes")).append(" / ")
            .append(runMetric(graph, "lateIdentityProvisionalNodes")).append('\n')
            .append("Late identity deferred occurrences / merges: ")
            .append(runMetric(graph, "lateIdentityDeferredOccurrences")).append(" / ")
            .append(runMetric(graph, "lateIdentityDeferredMerges")).append('\n')
            .append("Late identity rejected actions: ").append(runMetric(graph, "lateIdentityRejectedActions")).append('\n')
            .append("Unresolved self assertions retained in audit: ").append(runMetric(graph, "lateIdentityUnresolvedSelfAssertionCount")).append('\n')
            .append("Duplicate exact assertions consolidated: ")
            .append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("duplicateAssertionsConsolidated", 0)).append('\n')
            .append("Identities consolidated from formatting variants: ")
            .append(graph.getRunProvenance() == null ? 0 : graph.getRunProvenance()
                .getParameters().getOrDefault("identityFormattingVariantGroups", 0)).append('\n')
            .append("Entities: ").append(graph.getNodes().size()).append('\n')
            .append("LLM-extracted claims (UNREVIEWED): ").append(graph.getEdges().size()).append('\n')
            .append("Reported evidence records: ").append(graph.getEvidenceRecords() == null ? 0 : graph.getEvidenceRecords().size()).append('\n')
            .append("Rejected model records (contract/identity validation): ").append(result.rejectedRecords()).append('\n')
            .append("Connected components (undirected): ").append(components).append('\n')
            .append("Largest component: ").append(largest).append(" entities\n")
            .append("Isolated entities: ").append(isolated).append('\n')
            .append("Hierarchical predicate edges: ").append(hierarchical).append('\n')
            .append("INSTANCE_OF classifications: ").append(classifications)
            .append(" (indexed in classification scope)\n")
            .append("Canonical catalog: ").append(GraphSemanticCatalog.EXTRACTION_CATALOG_VERSION)
            .append("\n\n")
            .append("Predicate families (RGB)\n")
            .append("  Structural (green): ").append(families.getOrDefault(GraphPredicateFamily.STRUCTURAL, 0)).append('\n')
            .append("  Functional & Contextual (blue): ").append(families.getOrDefault(GraphPredicateFamily.FUNCTIONAL_CONTEXTUAL, 0)).append('\n')
            .append("  Dependencies & Outcomes (red): ").append(families.getOrDefault(GraphPredicateFamily.DEPENDENCIES_OUTCOMES, 0)).append('\n')
            .append("\nPredicates\n");
        predicates.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
            .forEach(entry -> summary.append("  ").append(entry.getKey()).append(": ")
                .append(entry.getValue()).append('\n'));
        summary.append("\nRejection reasons\n")
            .append(formatRejectionReasons(result.rejectionReasons()));
        summary.append("\nEntity kinds\n");
        kinds.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
            .forEach(entry -> summary.append("  ").append(entry.getKey()).append(": ")
                .append(entry.getValue()).append('\n'));
        summary.append("\nAll retained extracted claims remain UNREVIEWED, including LLM-corrected or enriched claims. "
            + "Review proposals are not human validation. Quotations are LLM-reported, not verified source spans.");
        return summary.toString();
    }
    private static Object runMetric(GraphDirectedCollection graph, String key) {
        return graph.getRunProvenance() == null ? 0
            : graph.getRunProvenance().getParameters().getOrDefault(key, 0);
    }
}

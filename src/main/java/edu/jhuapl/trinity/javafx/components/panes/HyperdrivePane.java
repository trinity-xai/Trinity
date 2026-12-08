package edu.jhuapl.trinity.javafx.components.panes;

import com.fasterxml.jackson.core.JsonProcessingException;
import edu.jhuapl.trinity.css.StyleResourceProvider;
import edu.jhuapl.trinity.data.files.FeatureCollectionFile;
import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.App;
import edu.jhuapl.trinity.data.graph.construction.source.KnowledgeGraphExtractionConfig;
import edu.jhuapl.trinity.data.graph.construction.source.SourceDocumentSnapshot;
import edu.jhuapl.trinity.data.graph.construction.source.SourceSemanticExtractionEngine;
import edu.jhuapl.trinity.data.messages.llm.AiModel;
import edu.jhuapl.trinity.data.messages.llm.AliveModels;
import edu.jhuapl.trinity.data.messages.llm.ChatCaptionResponse;
import edu.jhuapl.trinity.data.messages.llm.ChatCompletionsInput;
import edu.jhuapl.trinity.data.messages.llm.ChatMessage;
import edu.jhuapl.trinity.data.messages.llm.Content;
import edu.jhuapl.trinity.data.messages.llm.ChatCompletionsOutput;
import edu.jhuapl.trinity.data.messages.llm.ChatCompletionChoice;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageBatchInput;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageData;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageInput;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageOutput;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageUrl;
import edu.jhuapl.trinity.data.messages.llm.Prompts;
import edu.jhuapl.trinity.data.messages.xai.FeatureCollection;
import edu.jhuapl.trinity.data.messages.xai.FeatureVector;
import edu.jhuapl.trinity.javafx.components.hyperdrive.EmbeddingBatchResponseValidator;
import edu.jhuapl.trinity.javafx.components.hyperdrive.BatchRequestManager;
import edu.jhuapl.trinity.javafx.components.hyperdrive.SemanticLocalBatchExecutor;
import edu.jhuapl.trinity.data.graph.construction.source.SemanticExtractionProgress;
import edu.jhuapl.trinity.data.graph.construction.source.SemanticExtractionCheckpoint;
import edu.jhuapl.trinity.javafx.components.hyperdrive.CaptionChooserBox;
import edu.jhuapl.trinity.javafx.components.hyperdrive.ChooseCaptionsTask;
import edu.jhuapl.trinity.javafx.components.hyperdrive.HyperdriveTask.REQUEST_STATUS;
import edu.jhuapl.trinity.javafx.components.hyperdrive.ImageEmbeddingsBatchLauncher;
import edu.jhuapl.trinity.javafx.components.hyperdrive.TextEmbeddingsBatchLauncher;
import edu.jhuapl.trinity.javafx.components.hyperdrive.TopicDiscoveryEngine;
import edu.jhuapl.trinity.javafx.components.hyperdrive.TopicDiscoveryPane;
import edu.jhuapl.trinity.javafx.components.hyperdrive.TextLandmarkSimilarityEngine;
import edu.jhuapl.trinity.javafx.components.hyperdrive.LoadImagesTask;
import edu.jhuapl.trinity.javafx.components.hyperdrive.LoadTextTask;
import edu.jhuapl.trinity.javafx.components.hyperdrive.TextChunkParser;
import edu.jhuapl.trinity.javafx.components.hyperdrive.JsonExtractionProfile;
import edu.jhuapl.trinity.javafx.components.hyperdrive.RequestCaptionsTask;
import edu.jhuapl.trinity.javafx.components.hyperdrive.RequestEmbeddingsTask;
import edu.jhuapl.trinity.javafx.components.hyperdrive.RequestLandmarkSimilarityTask;
import edu.jhuapl.trinity.javafx.components.hyperdrive.RequestTextEmbeddingsTask;
import edu.jhuapl.trinity.javafx.components.hyperdrive.RequestTextLandmarkSimilarityTask;
import edu.jhuapl.trinity.javafx.components.listviews.EmbeddingsImageListItem;
import edu.jhuapl.trinity.javafx.components.listviews.EmbeddingsTextListItem;
import edu.jhuapl.trinity.javafx.components.listviews.LandmarkImageBuilderBox;
import edu.jhuapl.trinity.javafx.components.listviews.LandmarkListItem;
import edu.jhuapl.trinity.javafx.components.listviews.LandmarkTextBuilderBox;
import edu.jhuapl.trinity.javafx.components.listviews.LandmarkTextListItem;
import edu.jhuapl.trinity.javafx.components.radial.CircleProgressIndicator;
import edu.jhuapl.trinity.javafx.components.radial.ProgressStatus;
import edu.jhuapl.trinity.javafx.events.FeatureVectorEvent;
import edu.jhuapl.trinity.javafx.events.ApplicationEvent;
import edu.jhuapl.trinity.javafx.events.GraphEvent;
import edu.jhuapl.trinity.javafx.events.HyperdriveEvent;
import edu.jhuapl.trinity.javafx.events.ImageEvent;
import edu.jhuapl.trinity.javafx.events.RestEvent;
import edu.jhuapl.trinity.messages.RestAccessLayer;
import edu.jhuapl.trinity.utils.JavaFX3DUtils;
import edu.jhuapl.trinity.utils.ResourceUtils;
import edu.jhuapl.trinity.utils.metric.Metric;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.MenuButton;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Tooltip;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Separator;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.DragEvent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.Background;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.TextAlignment;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.StageStyle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageUrl.imageUrlFromImage;
import static edu.jhuapl.trinity.messages.RestAccessLayer.currentChatModel;
import static edu.jhuapl.trinity.messages.RestAccessLayer.currentEmbeddingsModel;
import static edu.jhuapl.trinity.javafx.events.CommandTerminalEvent.notifyTerminalSuccess;
import static edu.jhuapl.trinity.javafx.events.CommandTerminalEvent.notifyTerminalWarning;
import static edu.jhuapl.trinity.javafx.events.CommandTerminalEvent.notifyTerminalError;
import static edu.jhuapl.trinity.messages.RestAccessLayer.stringToChatCaptionResponse;

/**
 * @author Sean Phillips
 */
public class HyperdrivePane extends LitPathPane {
    private static final Logger LOG = LoggerFactory.getLogger(HyperdrivePane.class);
    private static int EMBEDDINGS_IMAGE_TESTID = -9001;
    private static int EMBEDDINGS_TEXT_TESTID = -9002;
    private static int CHAT_CHAT_TESTID = -9003;
    private static int CHAT_VISION_TESTID = -9004;
    private static final String REASONING_PROVIDER_DEFAULT = "Provider default (omit)";
    public static int PANE_WIDTH = 1200;
    public static int PANE_HEIGHT = 575;
    Image waitingImage;
    public BorderPane borderPane;
    HBox imageryTabHBox;
    HBox textTabHBox;
    Image baseImage;
    ImageView baseImageView;
    BorderPane embeddingsBorderPane;
    StackPane embeddingsCenterStack;
    TextArea baseTextArea;

    TabPane tabPane;
    Tab imageryEmbeddingsTab;
    Tab textEmbeddingsTab;
    Tab similarityTab;
    Tab servicesTab;
    Tab filesTab;
    CheckBox renderIconsCheckBox;
    private ChoiceBox<String> jsonProcessingModeChoice;
    private JsonExtractionProfile activeJsonProfile;

    ArrayList<FeatureVector> currentFeatureList;
    ArrayList<FeatureVector> currentTextFeatureList;
    ArrayList<File> imageFilesList;
    ArrayList<File> textFilesList;
    ListView<EmbeddingsImageListItem> imageEmbeddingsListView;
    ListView<EmbeddingsTextListItem> textEmbeddingsListView;
    private Task<SourceSemanticExtractionEngine.Result> knowledgeExtractionTask;
    private KnowledgeGraphExtractionPane knowledgeExtractionPane;
    private KnowledgeGraphExtractionConfig knowledgeExtractionConfig = KnowledgeGraphExtractionConfig.defaults();
    private GraphDirectedCollection lastExtractedKnowledgeGraph;
    // Runtime Hyperdrive setting, scoped to this pane. New requests snapshot its value.
    // Null sends no reasoning_effort parameter for models that do not support it.
    private String chatReasoningEffort = "low";

    Label imageFilesCountLabel;
    Label textFilesCountLabel;
    CircleProgressIndicator textEmbeddingRequestIndicator;
    CircleProgressIndicator imageEmbeddingRequestIndicator;
    LandmarkTextBuilderBox landmarkTextBuilderBox;
    TopicDiscoveryPane topicDiscoveryPane;
    private final Map<Integer, PendingTopicSummary> pendingTopicSummaries = new HashMap<>();
    private record PendingTopicSummary(TopicDiscoveryEngine.Topic topic, String titleAtRequest) { }

    LandmarkImageBuilderBox landmarkImageBuilderBox;
    TextField embeddingsLocationTextField;
    TextField chatLocationTextField;
    PasswordField apiKeyPasswordField;
    PasswordField portkeyPasswordField;
    ChoiceBox<String> metricChoiceBox;
    AtomicInteger requestNumber;
    AtomicInteger batchNumber;

    Map<Integer, REQUEST_STATUS> outstandingRequests;
    ImageEmbeddingsBatchLauncher imageBatchLauncher;
    BatchRequestManager<List<EmbeddingsImageListItem>> imageEmbeddingManager;
    TextEmbeddingsBatchLauncher textBatchLauncher;
    BatchRequestManager<List<EmbeddingsTextListItem>> textEmbeddingManager;
    Map<Integer, REQUEST_STATUS> imageOutstandingRequests = new HashMap<>();
    Map<Integer, REQUEST_STATUS> textOutstandingRequests = new HashMap<>();
    AtomicInteger textPreparationGeneration = new AtomicInteger();
    AtomicInteger imageJobGeneration = new AtomicInteger();
    AtomicInteger textJobGeneration = new AtomicInteger();
    boolean textPreparationInProgress;

    /** Only accessed on the JavaFX thread. */
    private final Map<Integer, PendingTextLandmarkRequest> pendingTextLandmarkRequests = new HashMap<>();
    private final Map<Integer, TextLandmarkRefreshStats> textLandmarkRefreshRuns = new HashMap<>();
    private int textLandmarkRefreshSequence;
    private record PendingTextLandmarkRequest(int id, long revision, String requestedText,
                                              String model, int runId) { }
    private enum LandmarkRefreshOutcome { SUCCESS, FAILED, STALE }
    private static final class TextLandmarkRefreshStats {
        int total;
        int complete;
        int success;
        int failed;
        int stale;
        int skipped;
    }
    private RequestTextLandmarkSimilarityTask activeTextSimilarityTask;


    int batchSize = 1;
    int maxInFlightBatches = 10;
    long requestDelay = 50;
    long requestTimeoutMS = 180000;
    int chunkSize = 16384;
    DateTimeFormatter format;

    private static BorderPane createContent() {
        BorderPane bpOilSpill = new BorderPane();
        return bpOilSpill;
    }

    public HyperdrivePane(Scene scene, Pane parent) {
        super(scene, parent, PANE_WIDTH, PANE_HEIGHT, createContent(),
            "Hyperdrive", " Embeddings Service", 300.0, 400.0);
        this.scene = scene;
        format = DateTimeFormatter.ofPattern("HH.mm.ss");
        currentFeatureList = new ArrayList<>();
        currentTextFeatureList = new ArrayList<>();
        imageFilesList = new ArrayList<>();
        textFilesList = new ArrayList<>();

        outstandingRequests = Collections.synchronizedMap(new HashMap<>());

        requestNumber = new AtomicInteger(0);
        batchNumber = new AtomicInteger(0);
        waitingImage = ResourceUtils.loadIconFile("waitingforimage");
        setBackground(Background.EMPTY);
        //container for the floating window itself
        borderPane = (BorderPane) this.contentPane;
        imageryEmbeddingsTab = new Tab("Imagery");
        textEmbeddingsTab = new Tab("Text");
        similarityTab = new Tab("Similarity");
        servicesTab = new Tab("Services");
        filesTab = new Tab("Files");

        tabPane = new TabPane(imageryEmbeddingsTab, textEmbeddingsTab,
            similarityTab, servicesTab, filesTab);
        tabPane.setPadding(Insets.EMPTY);
        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabPane.setTabDragPolicy(TabPane.TabDragPolicy.FIXED);
        borderPane.setCenter(tabPane);

        textTabHBox = new HBox(20);
        textTabHBox.setAlignment(Pos.CENTER);
        textEmbeddingsTab.setContent(textTabHBox);

        ImageView textEmbeddingsPlaceholderIV = ResourceUtils.loadIcon("console", 50);
        HBox textEmbeddingsPlaceholder = new HBox(10, textEmbeddingsPlaceholderIV, new Label("No Data Sources Marked"));
        textEmbeddingsPlaceholder.setAlignment(Pos.CENTER);
        textEmbeddingsListView = new ListView<>();
        textEmbeddingsListView.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        textEmbeddingsListView.setPlaceholder(textEmbeddingsPlaceholder);
        textEmbeddingsListView.getSelectionModel().selectedIndexProperty().addListener(cl -> {
            if (!textEmbeddingsListView.getSelectionModel().isEmpty()) {
                String text = textEmbeddingsListView.getSelectionModel()
                    .getSelectedItems().get(0).contents;
                if (null == text) {
                    EmbeddingsTextListItem selected = textEmbeddingsListView.getSelectionModel()
                        .getSelectedItems().get(0);
                    selected.readText();
                    text = selected.contents;
                }
                baseTextArea.setText(text);
            }
        });

        MenuItem selectAllTextMenuItem = new MenuItem("Select All");
        selectAllTextMenuItem.setOnAction(e ->
            textEmbeddingsListView.getSelectionModel().selectAll());

        MenuItem setTextLabelItem = new MenuItem("Set Label Manually");
        setTextLabelItem.setOnAction(e -> {
            if (!textEmbeddingsListView.getSelectionModel().getSelectedItems().isEmpty()) {
                TextInputDialog td = new TextInputDialog("enter any text");
                td.setHeaderText("Manually set Label for "
                    + textEmbeddingsListView.getSelectionModel().getSelectedItems().size()
                    + " items.");
                td.setGraphic(ResourceUtils.loadIcon("console", 75));
                td.initStyle(StageStyle.TRANSPARENT);
                DialogPane dialogPane = td.getDialogPane();
                dialogPane.setBackground(Background.EMPTY);
                dialogPane.getScene().setFill(Color.TRANSPARENT);
                String DIALOGCSS = StyleResourceProvider.getResource("dialogstyles.css").toExternalForm();
                dialogPane.getStylesheets().add(DIALOGCSS);
                Optional<String> captionOptional = td.showAndWait();
                if (captionOptional.isPresent()) {
                    textEmbeddingsListView.getSelectionModel().getSelectedItems()
                        .forEach(i -> i.setFeatureVectorLabel(captionOptional.get()));
                }
            }
        });

        MenuItem textEmbbedingsTextLandmarkCaptionItem = new MenuItem("Label by Text Landmark Similarity");
        textEmbbedingsTextLandmarkCaptionItem.setOnAction(e -> {
            requestTextLandmarkSimilarityTask(textEmbeddingsListView.getSelectionModel().getSelectedItems(),
                    landmarkTextBuilderBox.getItems());
        });
        MenuItem imageEmbeddingsImageLandmarkCaptionItem = new MenuItem("Label by Image Landmark Similarity");
        imageEmbeddingsImageLandmarkCaptionItem.setOnAction(e -> {
            requestTextLandmarkSimilarityTask(textEmbeddingsListView.getSelectionModel().getSelectedItems(),
                landmarkImageBuilderBox.getItems());
        });

        MenuItem clearTextRequestsItem = new MenuItem("Clear Requests");
        clearTextRequestsItem.setOnAction(e -> {
            if (activeTextSimilarityTask != null) activeTextSimilarityTask.cancel();
            textPreparationGeneration.incrementAndGet();
            textJobGeneration.incrementAndGet();
            textPreparationInProgress = false;
            textEmbeddingManager.stopAndClear();
            textOutstandingRequests.clear();
            textEmbeddingRequestIndicator.spin(false);
            textEmbeddingRequestIndicator.fadeBusy(true);
        });
        MenuItem extractKnowledgeItem = new MenuItem("Extract Knowledge Graph 3D");
        extractKnowledgeItem.setOnAction(e -> extractSelectedKnowledgeGraph());
        ContextMenu textEmbeddingsContextMenu =
            new ContextMenu(extractKnowledgeItem, selectAllTextMenuItem, setTextLabelItem,
                textEmbbedingsTextLandmarkCaptionItem,
                imageEmbeddingsImageLandmarkCaptionItem, clearTextRequestsItem);
        textEmbeddingsContextMenu.setOnShowing(e -> extractKnowledgeItem.setDisable(
            textEmbeddingsListView.getItems().stream().noneMatch(
                item -> item.getSourceDocumentSnapshot() != null)));
        textEmbeddingsListView.setContextMenu(textEmbeddingsContextMenu);

        BorderPane textEmbeddingsBorderPane = new BorderPane(textEmbeddingsListView);
        textEmbeddingsBorderPane.setPrefWidth(600);

        Label textFilesLabel = new Label("Total Text Files: ");
        textFilesCountLabel = new Label("0");
        HBox textFileControlsBox = new HBox(10, textFilesLabel, textFilesCountLabel);
        textFileControlsBox.setAlignment(Pos.CENTER);
        textEmbeddingsBorderPane.setTop(textFileControlsBox);

        // Keep the five existing Text actions without occupying the full bottom row.
        MenuItem requestTextEmbeddingsItem = new MenuItem("Request Embeddings");
        requestTextEmbeddingsItem.setOnAction(e -> {
            if (!textEmbeddingsListView.getItems().isEmpty()) {
                requestTextEmbeddingsTask();
            }
        });

        MenuItem clearTextEmbeddingsItem = new MenuItem("Clear All");
        clearTextEmbeddingsItem.setOnAction(e -> {
            if (activeTextSimilarityTask != null) activeTextSimilarityTask.cancel();
            textPreparationGeneration.incrementAndGet();
            textJobGeneration.incrementAndGet();
            textPreparationInProgress = false;
            textEmbeddingManager.stopAndClear();
            textOutstandingRequests.clear();
            textEmbeddingRequestIndicator.spin(false);
            textEmbeddingRequestIndicator.fadeBusy(true);
            if (knowledgeExtractionTask != null) knowledgeExtractionTask.cancel(true);
            currentTextFeatureList.clear();
            textEmbeddingsListView.getItems().clear();
            refreshTextFileCount();
            baseTextArea.clear();
        });

        MenuItem clearCompleteTextEmbeddingsItem = new MenuItem("Clear Complete");
        clearCompleteTextEmbeddingsItem.setOnAction(e -> {
            List<EmbeddingsTextListItem> keep = textEmbeddingsListView.getItems()
                .stream().filter(i -> !i.embeddingsReceived()).toList();
            textEmbeddingsListView.getItems().clear();
            currentTextFeatureList.clear();
            textEmbeddingsListView.getItems().addAll(keep);
            refreshTextFileCount();
        });

        MenuItem injectTextFeaturesItem = new MenuItem("Inject Features");
        injectTextFeaturesItem.setOnAction(e -> {
            currentTextFeatureList.clear();
            currentTextFeatureList.addAll(textEmbeddingsListView.getItems().stream()
                .filter(EmbeddingsTextListItem::embeddingsReceived)
                .map(EmbeddingsTextListItem::getFeatureVector)
                .toList());
            FeatureCollection fc = new FeatureCollection();
            fc.setFeatures(currentTextFeatureList);
            textEmbeddingsBorderPane.getScene().getRoot().fireEvent(
                new FeatureVectorEvent(FeatureVectorEvent.NEW_FEATURE_COLLECTION, fc));
        });

        MenuItem extractKnowledgeActionItem = new MenuItem("Extract Knowledge Graph 3D");
        extractKnowledgeActionItem.setOnAction(e -> extractSelectedKnowledgeGraph());

        MenuButton textActionsMenuButton = new MenuButton("Text Actions");
        textActionsMenuButton.getItems().addAll(requestTextEmbeddingsItem,
            clearTextEmbeddingsItem, clearCompleteTextEmbeddingsItem,
            injectTextFeaturesItem, extractKnowledgeActionItem);
        HBox textControlsBox = new HBox(10, textActionsMenuButton);
        textControlsBox.setAlignment(Pos.CENTER);
        textEmbeddingsBorderPane.setBottom(textControlsBox);

        textEmbeddingRequestIndicator = new CircleProgressIndicator();
        ProgressStatus ps = new ProgressStatus("Working", 0.5);
        ps.fillStartColor = Color.AZURE;
        ps.fillEndColor = Color.LIME;
        ps.innerStrokeColor = Color.AZURE;
        ps.outerStrokeColor = Color.LIME;
        textEmbeddingRequestIndicator.updateStatus(ps);
        textEmbeddingRequestIndicator.defaultOpacity = 1.0;
        textEmbeddingRequestIndicator.setOpacity(0.0); ///instead of setVisible(false)
        baseTextArea = new TextArea();
        baseTextArea.setPrefWidth(512);
        baseTextArea.setPrefHeight(512);
        StackPane baseTextStackPane = new StackPane(baseTextArea, textEmbeddingRequestIndicator);
        textTabHBox.getChildren().addAll(textEmbeddingsBorderPane, baseTextStackPane);

        // Image Import Controls ///////////////////////////////////////////////
        imageryTabHBox = new HBox(20);
        imageryTabHBox.setAlignment(Pos.CENTER);
        imageryEmbeddingsTab.setContent(imageryTabHBox);

        //Add controls to manipulate Image File ListView on the top
        Label imageFilesLabel = new Label("Total Image Files: ");
        imageFilesCountLabel = new Label("0");
        renderIconsCheckBox = new CheckBox("Render Icons");
        renderIconsCheckBox.setSelected(true);

        HBox fileControlsBox = new HBox(10,
            imageFilesLabel, imageFilesCountLabel, renderIconsCheckBox
        );
        fileControlsBox.setAlignment(Pos.CENTER);

        Button imageEmbeddingsButton = new Button("Request Embeddings");
        imageEmbeddingsButton.setWrapText(true);
        imageEmbeddingsButton.setTextAlignment(TextAlignment.CENTER);

        imageEmbeddingsButton.setOnAction(e -> {
            if (imageEmbeddingManager.isBusy()) {
                LOG.warn("Image embedding job already in progress");
                return;
            }
            List<EmbeddingsImageListItem> items = new ArrayList<>(
                imageEmbeddingsListView.getSelectionModel().getSelectedItems());
            if (items.isEmpty()) return;
            List<List<EmbeddingsImageListItem>> batches = new ArrayList<>();
            for (int i = 0; i < items.size(); i += batchSize) {
                batches.add(new ArrayList<>(items.subList(i, Math.min(i + batchSize, items.size()))));
            }
            imageJobGeneration.incrementAndGet();
            imageOutstandingRequests.clear();
            for (EmbeddingsImageListItem item : items) {
                imageOutstandingRequests.put(item.imageID, REQUEST_STATUS.REQUESTED);
            }
            imageEmbeddingRequestIndicator.setPercentComplete(0);
            imageEmbeddingRequestIndicator.setTopLabelLater("Received 0 of " + items.size());
            imageEmbeddingRequestIndicator.spin(true);
            if (!imageEmbeddingRequestIndicator.inView()) imageEmbeddingRequestIndicator.fadeBusy(false);
            imageBatchLauncher.setCurrentEmbeddingsModel(currentEmbeddingsModel);
            if (!imageEmbeddingManager.enqueue(batches)) LOG.warn("Unable to enqueue image job while busy");
        });

        ImageView embeddingsPlaceholderIV = ResourceUtils.loadIcon("data", 50);
        HBox embeddingsPlaceholder = new HBox(10, embeddingsPlaceholderIV, new Label("No Data Sources Marked"));
        embeddingsPlaceholder.setAlignment(Pos.CENTER);
        imageEmbeddingsListView = new ListView<>();
        imageEmbeddingsListView.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        imageEmbeddingsListView.setPlaceholder(embeddingsPlaceholder);
        imageEmbeddingsListView.getSelectionModel().selectedIndexProperty().addListener(cl -> {
            if (!imageEmbeddingsListView.getSelectionModel().isEmpty()) {
                baseImage = imageEmbeddingsListView.getSelectionModel()
                    .getSelectedItems().get(0).getCurrentImage();
                baseImageView.setImage(baseImage);
            }
        });

        MenuItem selectAllMenuItem = new MenuItem("Select All");
        selectAllMenuItem.setOnAction(e ->
            imageEmbeddingsListView.getSelectionModel().selectAll());

        MenuItem setLabelItem = new MenuItem("Set Label");
        setLabelItem.setOnAction(e -> {
            if (!imageEmbeddingsListView.getSelectionModel().getSelectedItems().isEmpty()) {
                TextInputDialog td = new TextInputDialog("enter any text");
                td.setHeaderText("Manually set Label for "
                    + imageEmbeddingsListView.getSelectionModel().getSelectedItems().size()
                    + " items.");
                td.setGraphic(ResourceUtils.loadIcon("console", 75));
                td.initStyle(StageStyle.TRANSPARENT);
                DialogPane dialogPane = td.getDialogPane();
                dialogPane.setBackground(Background.EMPTY);
                dialogPane.getScene().setFill(Color.TRANSPARENT);
                String DIALOGCSS = StyleResourceProvider.getResource("dialogstyles.css").toExternalForm();
                dialogPane.getStylesheets().add(DIALOGCSS);
                Optional<String> captionOptional = td.showAndWait();
                if (captionOptional.isPresent()) {
                    imageEmbeddingsListView.getSelectionModel().getSelectedItems()
                        .forEach(i -> i.setFeatureVectorLabel(captionOptional.get()));
                }
            }
        });

        MenuItem requestCaptionItem = new MenuItem("Request Label/Captions");
        requestCaptionItem.setOnAction(e -> {
            if (!imageEmbeddingsListView.getSelectionModel().getSelectedItems().isEmpty())
                requestCaptionsTask(imageEmbeddingsListView.getSelectionModel().getSelectedItems());
        });
        MenuItem chooseCaptionItem = new MenuItem("Auto-choose Caption");
        chooseCaptionItem.setOnAction(e -> {
            if (!imageEmbeddingsListView.getSelectionModel().getSelectedItems().isEmpty()) {
                imageEmbeddingRequestIndicator.setLabelLater("Choose Captions...");
                imageEmbeddingRequestIndicator.spin(true);
                if (!imageEmbeddingRequestIndicator.inView())
                    imageEmbeddingRequestIndicator.fadeBusy(false);                //LOG.info("Prompting User for Labels...");
                Platform.runLater(() -> {
                    CaptionChooserBox box = new CaptionChooserBox();
                    box.setChoices(landmarkTextBuilderBox.getChoices());
                    Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
                    alert.setHeaderText("Add Labels for model to choose from");
                    alert.setGraphic(ResourceUtils.loadIcon("console", 75));
                    alert.initStyle(StageStyle.TRANSPARENT);
                    DialogPane dialogPane = alert.getDialogPane();
                    dialogPane.setBackground(Background.EMPTY);
                    dialogPane.getScene().setFill(Color.TRANSPARENT);
                    dialogPane.setContent(box);
                    String DIALOGCSS = StyleResourceProvider.getResource("dialogstyles.css").toExternalForm();
                    dialogPane.getStylesheets().add(DIALOGCSS);
                    Optional<ButtonType> captionOptional = alert.showAndWait();
                    if (captionOptional.get() == ButtonType.OK) {
                        //@DEBUG SMP
                        //System.out.println("Choices from user: " + box.getChoices());
                        landmarkTextBuilderBox.setChoices(box.getChoices());
                        if (!box.getChoices().isEmpty()) {
                            chooseCaptionsTask(imageEmbeddingsListView.getSelectionModel().getSelectedItems(),
                                box.getChoices());
                        }
                    }
                });
            }
        });

        MenuItem textLandmarkCaptionItem = new MenuItem("Label by Text Landmark Similarity");
        textLandmarkCaptionItem.setOnAction(e -> {
            if (!imageEmbeddingsListView.getSelectionModel().getSelectedItems().isEmpty())
                requestLandmarkSimilarityTask(imageEmbeddingsListView.getSelectionModel().getSelectedItems()
                    , landmarkTextBuilderBox.getItems().stream()
                        .map(LandmarkListItem::getFeatureVector).toList());
        });
        MenuItem imageLandmarkCaptionItem = new MenuItem("Label by Image Landmark Similarity");
        imageLandmarkCaptionItem.setOnAction(e -> {
            if (!imageEmbeddingsListView.getSelectionModel().getSelectedItems().isEmpty()) {
                requestLandmarkSimilarityTask(imageEmbeddingsListView.getSelectionModel().getSelectedItems(),
                    landmarkImageBuilderBox.getItems().stream()
                        .map(LandmarkListItem::getFeatureVector).toList()
                );
            }
        });

        MenuItem clearRequestsItem = new MenuItem("Clear Requests");
        clearRequestsItem.setOnAction(e -> {
            imageJobGeneration.incrementAndGet();
            imageEmbeddingManager.stopAndClear();
            imageOutstandingRequests.clear();
            imageEmbeddingRequestIndicator.spin(false);
            imageEmbeddingRequestIndicator.fadeBusy(true);
        });
        MenuItem stopAndClearMenuItem = new MenuItem("Stop and Clear Enqueued");
        stopAndClearMenuItem.setOnAction(e -> {
            imageEmbeddingManager.stopAndClear();
            // Clear GUI progress and outstandingRequests map too, if desired
            imageOutstandingRequests.clear();
            imageEmbeddingRequestIndicator.setPercentComplete(0);
            imageEmbeddingRequestIndicator.setTopLabelLater("Stopped");
            imageEmbeddingRequestIndicator.spin(false);
            imageEmbeddingRequestIndicator.fadeBusy(true);
        });
        MenuItem exportEmbeddingsMenuItem = new MenuItem("Export Completed to Collection");
        exportEmbeddingsMenuItem.setOnAction(e -> {
            if (!imageEmbeddingsListView.getSelectionModel().getSelectedItems().isEmpty()) {
                List<EmbeddingsImageListItem> complete = imageEmbeddingsListView.getItems()
                    .stream().filter(i -> i.embeddingsReceived()).toList();
                List<FeatureVector> features = (complete.stream()
                    .map(EmbeddingsImageListItem::getFeatureVector).toList());
                FeatureCollection fc = new FeatureCollection();
                fc.getFeatures().addAll(features);
                exportFeatureCollection("Save FeatureCollecdtion as...", fc);
            }

        });
        ContextMenu embeddingsContextMenu =
            new ContextMenu(selectAllMenuItem, setLabelItem, requestCaptionItem,
                chooseCaptionItem, textLandmarkCaptionItem, imageLandmarkCaptionItem,
                exportEmbeddingsMenuItem, clearRequestsItem, stopAndClearMenuItem);
        imageEmbeddingsListView.setContextMenu(embeddingsContextMenu);

        embeddingsCenterStack = new StackPane();
        embeddingsCenterStack.setAlignment(Pos.CENTER);
        embeddingsBorderPane = new BorderPane(embeddingsCenterStack);
        imageEmbeddingRequestIndicator = new CircleProgressIndicator();
        imageEmbeddingRequestIndicator.updateStatus(ps);
        imageEmbeddingRequestIndicator.defaultOpacity = 1.0;
        imageEmbeddingRequestIndicator.setOpacity(0.0); ///instead of setVisible(false)

        embeddingsCenterStack.getChildren().addAll(imageEmbeddingsListView);

        //add controls to execute over embeddings to the bottom
        Button clearImageEmbeddingsButton = new Button("Clear embeddings");
        clearImageEmbeddingsButton.setWrapText(true);
        clearImageEmbeddingsButton.setTextAlignment(TextAlignment.CENTER);
        clearImageEmbeddingsButton.setOnAction(e -> {
            currentFeatureList.clear();
            imageEmbeddingsListView.getItems().clear();
        });
        clearImageEmbeddingsButton.setCancelButton(true);

        Button clearCompleteImageEmbeddingsButton = new Button("Clear Complete");
        clearCompleteImageEmbeddingsButton.setWrapText(true);
        clearCompleteImageEmbeddingsButton.setTextAlignment(TextAlignment.CENTER);
        clearCompleteImageEmbeddingsButton.setOnAction(e -> {
            List<EmbeddingsImageListItem> keep = imageEmbeddingsListView.getItems()
                .stream().filter(i -> !i.embeddingsReceived()).toList();
            imageEmbeddingsListView.getItems().clear();
            currentFeatureList.clear();
            imageEmbeddingsListView.getItems().addAll(keep);
        });

        Button injectFeaturesButton = new Button("Inject Features");
        injectFeaturesButton.setWrapText(true);
        injectFeaturesButton.setTextAlignment(TextAlignment.CENTER);
        injectFeaturesButton.setOnAction(e -> {
            currentFeatureList.clear();
            currentFeatureList.addAll(imageEmbeddingsListView.getItems().stream()
                .map(EmbeddingsImageListItem::getFeatureVector).toList());
            FeatureCollection fc = new FeatureCollection();
            fc.getFeatures().addAll(currentFeatureList);
            injectFeaturesButton.getScene().getRoot().fireEvent(
                new FeatureVectorEvent(FeatureVectorEvent.NEW_FEATURE_COLLECTION, fc));
        });

        HBox controlsBox = new HBox(10,
            imageEmbeddingsButton, clearImageEmbeddingsButton,
            clearCompleteImageEmbeddingsButton, injectFeaturesButton
        );
        controlsBox.setAlignment(Pos.CENTER);
        embeddingsBorderPane.setBottom(controlsBox);
        embeddingsBorderPane.setTop(new VBox(5, fileControlsBox));

        baseImage = waitingImage;
        baseImageView = new ImageView(baseImage);
        baseImageView.setPreserveRatio(true);
        baseImageView.setFitWidth(512);
        baseImageView.setFitHeight(512);
        ScrollPane baseImageScrollPane = new ScrollPane(baseImageView);
        baseImageScrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        baseImageScrollPane.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        baseImageScrollPane.setPannable(true);
        baseImageScrollPane.setFitToHeight(true);
        baseImageScrollPane.setFitToWidth(true);
        baseImageScrollPane.setPrefSize(512, 512);
        StackPane baseImageStackPane = new StackPane(baseImageScrollPane, imageEmbeddingRequestIndicator);

        MenuItem captionMenuItem = new MenuItem("Caption");
        captionMenuItem.setOnAction(e -> {
            ChatCompletionsInput input;
            try {
                input = ChatCompletionsInput.defaultImageInput(baseImage);
                if (null != currentChatModel)
                    input.setModel(currentChatModel);
                RestAccessLayer.requestChatCompletion(input, baseImageScrollPane.getScene(), 666, 9001);
            } catch (IOException ex) {
                LOG.error(null, ex);
            }
        });
        ContextMenu baseImageContextMenu = new ContextMenu(captionMenuItem);
        baseImageScrollPane.setContextMenu(baseImageContextMenu);
        baseImageScrollPane.addEventHandler(DragEvent.DRAG_OVER, event -> {
            if (ResourceUtils.canDragOver(event)) {
                event.acceptTransferModes(TransferMode.COPY);
            } else {
                event.consume();
            }
        });
        baseImageScrollPane.addEventHandler(DragEvent.DRAG_DROPPED, event -> {
            event.consume();
            Dragboard db = event.getDragboard();
            if (db.hasFiles()) {
                final File file = db.getFiles().get(0);
                if (JavaFX3DUtils.isTextureFile(file)) {
                    try {
                        baseImage = new Image(file.toURI().toURL().toExternalForm());
                        baseImageView.setImage(baseImage);
                        baseImageScrollPane.setHvalue(0);
                        baseImageScrollPane.setVvalue(0);
                    } catch (MalformedURLException ex) {
                        LOG.error(null, ex);
                    }
                }
            }
        });
        embeddingsBorderPane.setPrefWidth(600);
        imageryTabHBox.getChildren().addAll(embeddingsBorderPane, baseImageStackPane);

        //Landmarks And Similarity Tab ////////////////////////////////////////////////
        landmarkTextBuilderBox = new LandmarkTextBuilderBox();
        metricChoiceBox = new ChoiceBox<>();
        metricChoiceBox.getItems().addAll(Metric.getMetricNames());
        int defaultSelection = metricChoiceBox.getItems().indexOf("cosine");
        if (defaultSelection >= 0)
            metricChoiceBox.getSelectionModel().select(defaultSelection);
        else
            metricChoiceBox.getSelectionModel().selectFirst();

        landmarkImageBuilderBox = new LandmarkImageBuilderBox();

        //Controls to choose metric and refresh current landmark embeddings
        Button refreshLandmarkEmbeddingsButton = new Button("Refresh Embeddings");
        refreshLandmarkEmbeddingsButton.setOnAction(e -> {
            List<LandmarkTextListItem> landmarks = List.copyOf(landmarkTextBuilderBox.getItems());
            if (landmarks.isEmpty() || landmarks.stream().noneMatch(i ->
                !i.isDiscoveredCentroid() && !i.getFeatureVectorLabel().isBlank())) {
                showTextSimilarityAlert(Alert.AlertType.WARNING, "No Text Landmark Requests",
                    "Add at least one nonblank text landmark before refreshing embeddings.");
                return;
            }
            int runId = ++textLandmarkRefreshSequence;
            TextLandmarkRefreshStats stats = new TextLandmarkRefreshStats();
            stats.total = (int) landmarks.stream().filter(i -> !i.isDiscoveredCentroid()).count();
            textLandmarkRefreshRuns.put(runId, stats);
            for (LandmarkTextListItem item : landmarks) {
                if (item.isDiscoveredCentroid()) continue;
                String text = item.getFeatureVectorLabel();
                if (text == null || text.isBlank()) {
                    stats.skipped++;
                    stats.complete++;
                    continue;
                }
                int requestId = requestNumber.getAndIncrement();
                long revision = item.beginEmbeddingRequest();
                PendingTextLandmarkRequest pending = new PendingTextLandmarkRequest(
                    item.landmarkID, revision, text, currentEmbeddingsModel, runId);
                pendingTextLandmarkRequests.put(requestId, pending);
                try {
                    EmbeddingsImageInput input = EmbeddingsImageInput.defaultTextInput(text);
                    if (currentEmbeddingsModel != null) input.setModel(currentEmbeddingsModel);
                    RestAccessLayer.requestLandmarkTextEmbeddings(
                        input, scene, List.of(item.landmarkID), requestId);
                } catch (IOException | RuntimeException ex) {
                    pendingTextLandmarkRequests.remove(requestId);
                    stats.failed++;
                    stats.complete++;
                    LOG.error("Unable to submit text landmark embedding request {}", requestId, ex);
                }
            }
            finishTextLandmarkRefreshIfComplete(runId);
        });
        Button refreshImageLandmarkEmbeddingsButton = new Button("Refresh Embeddings");
        refreshImageLandmarkEmbeddingsButton.setOnAction(e -> {
            landmarkImageBuilderBox.getItems().stream()
                .filter(i -> !i.getFeatureVectorLabel().isBlank())
                .forEach(item -> {
                    try {
                        List<EmbeddingsImageUrl> inputs = new ArrayList<>();
                        inputs.add(imageUrlFromImage.apply(item.getCurrentImage()));
                        EmbeddingsImageBatchInput input = new EmbeddingsImageBatchInput();
                        input.setInput(inputs);
                        input.setDimensions(512);
                        input.setEmbedding_type("all");
                        input.setEncoding_format("float");
                        input.setModel(currentEmbeddingsModel);
                        input.setUser("string");

                        if (null != currentEmbeddingsModel)
                            input.setModel(currentEmbeddingsModel);
                        List<Integer> inputIDs = new ArrayList<>();
                        inputIDs.add(item.landmarkID);
                        RestAccessLayer.requestLandmarkImageEmbeddings(
                            input, scene, inputIDs, requestNumber.getAndIncrement());
                    } catch (IOException ex) {
                        LOG.error(null, ex);
                    }
                });
        });

        // Topic Discovery occupies the left column; assignment metric and clustering method
        // remain accessible across the top without consuming ListView height.
        topicDiscoveryPane = new TopicDiscoveryPane(scene);
        scene.getRoot().addEventHandler(HyperdriveEvent.REQUEST_TOPIC_DISCOVERY,
            event -> discoverTextTopics());
        scene.getRoot().addEventHandler(HyperdriveEvent.GENERATE_TOPIC_LANDMARKS, event -> {
            if (event.object1 instanceof List<?> list
                && list.stream().allMatch(TopicDiscoveryEngine.Topic.class::isInstance)) {
                List<TopicDiscoveryEngine.Topic> approved = new ArrayList<>();
                for (Object candidate : list) approved.add((TopicDiscoveryEngine.Topic) candidate);
                installDiscoveredTextLandmarks(approved);
            }
        });
        scene.getRoot().addEventHandler(HyperdriveEvent.SUMMARIZE_DISCOVERED_TOPIC, event -> {
            if (event.object1 instanceof TopicDiscoveryEngine.Topic topic)
                summarizeDiscoveredTextTopic(topic);
        });
        HBox metricToolbar = new HBox(14,
            new Label("Landmark Assignment Metric"), metricChoiceBox,
            new Label("Clustering Method"), topicDiscoveryPane.methodSelector());
        metricToolbar.setAlignment(Pos.CENTER_LEFT);
        VBox discoveryColumn = new VBox(5, new Label("Topic Discovery"), topicDiscoveryPane);
        VBox textLandmarksColumn = new VBox(5,
            new Label("Text Landmarks / Caption Labels"), landmarkTextBuilderBox, refreshLandmarkEmbeddingsButton);
        VBox imageLandmarksColumn = new VBox(5,
            new Label("Image Landmarks"), landmarkImageBuilderBox, refreshImageLandmarkEmbeddingsButton);
        discoveryColumn.setPrefWidth(335);
        textLandmarksColumn.setPrefWidth(345);
        imageLandmarksColumn.setPrefWidth(420);
        VBox.setVgrow(topicDiscoveryPane, javafx.scene.layout.Priority.ALWAYS);
        VBox.setVgrow(landmarkTextBuilderBox, javafx.scene.layout.Priority.ALWAYS);
        VBox.setVgrow(landmarkImageBuilderBox, javafx.scene.layout.Priority.ALWAYS);
        HBox visionHBox = new HBox(12, discoveryColumn, textLandmarksColumn, imageLandmarksColumn);
        visionHBox.setAlignment(Pos.TOP_LEFT);
        VBox similarityLayout = new VBox(12, metricToolbar, visionHBox);
        similarityLayout.setPadding(new Insets(10));
        VBox.setVgrow(visionHBox, javafx.scene.layout.Priority.ALWAYS);
        similarityTab.setContent(similarityLayout);

        //Services Tab ////////////////////////////////////////////////
        Button isAliveButton = new Button("Check Status");
        isAliveButton.setOnAction(e -> {
            RestAccessLayer.requestRestIsAlive(isAliveButton.getScene());
        });
        Button chatStatusButton = new Button("Check Status");
        chatStatusButton.setOnAction(e -> {
            RestAccessLayer.requestChatModels(chatStatusButton.getScene());
        });

        TextField serviceDirTextField = new TextField(RestAccessLayer.SERVICES_DEFAULT_PATH);
        serviceDirTextField.setEditable(false);
        Button browseServiceDirButton = new Button("Browse Services");
        browseServiceDirButton.setOnAction(e -> {
            DirectoryChooser dc = new DirectoryChooser();
            dc.setTitle("Browse to Desired Services Directory");
            File dir = dc.showDialog(null);
            if (null != dir) {
                RestAccessLayer.SERVICES_DEFAULT_PATH = dir.getAbsolutePath() + File.separator;
                Prompts.PROMPTS_DEFAULT_PATH = dir.getAbsolutePath();
                serviceDirTextField.setText(dir.getAbsolutePath() + File.separator);
            }
        });
        Button applyServiceDirButton = new Button("Reload Services");
        applyServiceDirButton.setOnAction(e -> applyServiceDir());

        HBox serviceDirHBox = new HBox(20, browseServiceDirButton, applyServiceDirButton);
        VBox serviceDirVBox = new VBox(10,
            new Label("Services Directory"), serviceDirTextField, serviceDirHBox);

        Spinner<Integer> batchSizeSpinner = new Spinner(1, 256, batchSize, 1);
        batchSizeSpinner.valueProperty().addListener(c -> {
            batchSize = batchSizeSpinner.getValue();
        });
        batchSizeSpinner.setEditable(true);
        batchSizeSpinner.setPrefWidth(100);

        Spinner<Integer> timeoutSpinner = new Spinner(1, 600, requestTimeoutMS / 1000, 1);
        timeoutSpinner.valueProperty().addListener(c -> {
            requestTimeoutMS = timeoutSpinner.getValue() * 1000; //spinner is in seconds
            imageEmbeddingManager.setTimeoutMillis(requestTimeoutMS);
            textEmbeddingManager.setTimeoutMillis(requestTimeoutMS);
        });
        timeoutSpinner.setEditable(true);
        timeoutSpinner.setPrefWidth(100);

        Spinner requestDelaySpinner = new Spinner(1, 1000, requestDelay, 1);
        requestDelaySpinner.valueProperty().addListener(c -> {
            Double delay = (Double) requestDelaySpinner.getValue();
            requestDelay = delay.longValue();
            imageEmbeddingManager.setRequestDelayMillis(requestDelay);
            textEmbeddingManager.setRequestDelayMillis(requestDelay);
        });
        requestDelaySpinner.setEditable(true);
        requestDelaySpinner.setPrefWidth(100);

        VBox requestsSpinnerVBox = new VBox(20,
            new VBox(5, new Label("Request Batch Size"), batchSizeSpinner),
            new VBox(5, new Label("Request Delay ms"), requestDelaySpinner)
        );

        Spinner<Integer> outstandingSpinner = new Spinner(1, 256, maxInFlightBatches, 1);
        outstandingSpinner.valueProperty().addListener(c -> {
            maxInFlightBatches = outstandingSpinner.getValue();
            imageEmbeddingManager.setMaxInFlight(maxInFlightBatches);
            textEmbeddingManager.setMaxInFlight(maxInFlightBatches);
        });
        outstandingSpinner.setEditable(true);
        outstandingSpinner.setPrefWidth(100);

        VBox outstandingSpinnerVBox = new VBox(20,
            new VBox(5, new Label("Max In Flight Batches"), outstandingSpinner),
            new VBox(5, new Label("Request Timeout (Seconds)"), timeoutSpinner)
        );

        // Explicitly distinguish plain text, the accepted legacy JSON parser, and
        // schema-mapped extraction. The mapper is configured in a styled dialog.
        jsonProcessingModeChoice = new ChoiceBox<>();
        jsonProcessingModeChoice.getItems().setAll("Disabled", "Legacy", "Schema-Mapped");
        jsonProcessingModeChoice.getSelectionModel().select("Disabled");
        jsonProcessingModeChoice.setPrefWidth(148);
        Label jsonProfileLabel = new Label("No mapping selected");
        jsonProfileLabel.setMaxWidth(165);
        Button configureJsonButton = new Button("Configure...");
        configureJsonButton.disableProperty().bind(jsonProcessingModeChoice.valueProperty().isNotEqualTo("Schema-Mapped"));
        configureJsonButton.setOnAction(e -> scene.getRoot().fireEvent(
            new HyperdriveEvent(HyperdriveEvent.OPEN_JSON_SCHEMA_MAPPING,
                activeJsonProfile == null ? null : activeJsonProfile.copy())));
        scene.getRoot().addEventHandler(HyperdriveEvent.JSON_SCHEMA_MAPPING_APPLIED, event -> {
            if (!(event.object1 instanceof JsonExtractionProfile profile)) return;
            activeJsonProfile = profile.copy();
            jsonProfileLabel.setText(activeJsonProfile.getName());
            notifyTerminalSuccess("Active JSON mapping: " + activeJsonProfile.getName(), scene);
        });
        jsonProcessingModeChoice.valueProperty().addListener((obs, oldValue, mode) -> {
            boolean enabled = !"Disabled".equals(mode);
            EmbeddingsTextListItem.ENABLE_JSON_PROCESSING = enabled;
            scene.getRoot().fireEvent(new HyperdriveEvent(HyperdriveEvent.ENABLE_JSON_PROCESSING, enabled));
        });
        HBox jsonProcessingControls = new HBox(10,
            new Label("JSON Processing"), jsonProcessingModeChoice,
            configureJsonButton, jsonProfileLabel);
        jsonProcessingControls.setAlignment(Pos.CENTER_LEFT);
        CheckBox enableCSVCheckBox = new CheckBox("Enable CSV Expansion");
        enableCSVCheckBox.selectedProperty().addListener(e -> {
            EmbeddingsTextListItem.ENABLE_CSV_EXPANSION = enableCSVCheckBox.isSelected();
            enableCSVCheckBox.getScene().getRoot().fireEvent(
                new HyperdriveEvent(HyperdriveEvent.ENABLE_CSV_EXPANSION, enableCSVCheckBox.isSelected()));
        });

        CheckBox labelFromColumnCheckBox = new CheckBox("Auto-label from CSV Column");
        labelFromColumnCheckBox.selectedProperty().addListener(e -> {
            EmbeddingsTextListItem.AUTOLABEL_FROM_CSVCOLUMN = labelFromColumnCheckBox.isSelected();
            labelFromColumnCheckBox.getScene().getRoot().fireEvent(
                new HyperdriveEvent(HyperdriveEvent.AUTOLABEL_FROM_CSVCOLUMN, labelFromColumnCheckBox.isSelected()));
        });

        Spinner<Integer> csvColumnSpinner = new Spinner(0, 9001, 0, 1);
        csvColumnSpinner.valueProperty().addListener(c -> {
            EmbeddingsTextListItem.CSV_DEFAULTLABEL_COLUMN = csvColumnSpinner.getValue();
            csvColumnSpinner.getScene().getRoot().fireEvent(
                new HyperdriveEvent(HyperdriveEvent.SET_CSV_DEFAULTLABELCOLUMN, csvColumnSpinner.getValue()));
        });
        csvColumnSpinner.setEditable(true);
        csvColumnSpinner.setPrefWidth(100);
        VBox selectColumnHBox = new VBox(5, new Label("Default CSV Label Column"), csvColumnSpinner);
        selectColumnHBox.disableProperty().bind(labelFromColumnCheckBox.selectedProperty().not());

        CheckBox breakOnNewLineCheckBox = new CheckBox("Force Break on New Lines");
        breakOnNewLineCheckBox.selectedProperty().addListener(e -> {
            EmbeddingsTextListItem.BREAK_ON_NEWLINES = breakOnNewLineCheckBox.isSelected();
            breakOnNewLineCheckBox.getScene().getRoot().fireEvent(
                new HyperdriveEvent(HyperdriveEvent.BREAK_ON_NEWLINES, breakOnNewLineCheckBox.isSelected()));
        });

        Spinner<Integer> chunkSizeSpinner = new Spinner(256, 262144, chunkSize, 256);
        chunkSizeSpinner.valueProperty().addListener(c -> {
            chunkSize = chunkSizeSpinner.getValue();
            EmbeddingsTextListItem.LARGEFILE_SPLIT_SIZE = chunkSize;
            chunkSizeSpinner.getScene().getRoot().fireEvent(
                new HyperdriveEvent(HyperdriveEvent.SET_CHUNK_SIZE, chunkSize));
        });
        chunkSizeSpinner.setEditable(true);
        chunkSizeSpinner.setPrefWidth(100);

        VBox chunkingSpinnerVBox = new VBox(12,
            jsonProcessingControls,
            new HBox(12, enableCSVCheckBox, labelFromColumnCheckBox, selectColumnHBox),
            new HBox(16, breakOnNewLineCheckBox,
                new VBox(5, new Label("Chunk Size (characters)"), chunkSizeSpinner))
        );

        GridPane servicesGrid = new GridPane(20, 10);
        servicesGrid.setPadding(new Insets(10));
        servicesGrid.setAlignment(Pos.TOP_LEFT);
        ScrollPane servicesScrollPane = new ScrollPane(servicesGrid);
        servicesScrollPane.setFitToWidth(true);
        servicesTab.setContent(servicesScrollPane);
        servicesGrid.addEventHandler(DragEvent.DRAG_OVER, event -> {
            if (ResourceUtils.canDragOverDirectory(event)) {
                event.acceptTransferModes(TransferMode.COPY);
            } else {
                event.consume();
            }
        });
        servicesGrid.addEventHandler(DragEvent.DRAG_DROPPED, event -> {
            event.consume();
            Dragboard db = event.getDragboard();
            if (db.hasFiles()) {
                File file = db.getFiles().get(0); //only support the first
                if (file.isDirectory()) {
                    RestAccessLayer.SERVICES_DEFAULT_PATH = file.getAbsolutePath() + File.separator;
                    Prompts.PROMPTS_DEFAULT_PATH = file.getAbsolutePath();
                    serviceDirTextField.setText(file.getAbsolutePath() + File.separator);
                    applyServiceDir();
                }
            }
        });

        Button mergeButton = new Button("Merge FeatureCollections");
        mergeButton.setOnAction(e -> {
            FileChooser fc = new FileChooser();
            fc.setTitle("Browse and Select FeatureCollections to Merge");
            List<File> files = fc.showOpenMultipleDialog(getScene().getWindow());
            if (!files.isEmpty()) {
                ArrayList<FeatureCollection> collections = new ArrayList<>();
                for (File file : files) {
                    try {
                        if (FeatureCollectionFile.isFeatureCollectionFile(file)) {
                            FeatureCollectionFile fcf = new FeatureCollectionFile(file.getAbsolutePath(), true);
                            collections.add(fcf.featureCollection);
                        }
                    } catch (IOException ex) {
                        LOG.error(null, ex);
                    }
                }
                if (!collections.isEmpty()) {
                    FeatureCollection merged = FeatureCollection.merge(collections);
                    exportFeatureCollection("Save " + collections.size() + " merged files as...", merged);
                }
            }
        });
        VBox filesVBox = new VBox(10, mergeButton);

        filesTab.setContent(filesVBox);

        //Image Embeddings Service
        embeddingsLocationTextField = new TextField(
            RestAccessLayer.restAccessLayerconfig.getBaseRestURL() +
                RestAccessLayer.restAccessLayerconfig.getImageEmbeddingsEndpoint()
        );
        embeddingsLocationTextField.setPrefWidth(500);
        embeddingsLocationTextField.setEditable(false);

        ChoiceBox<String> embeddingsModelChoiceBox = new ChoiceBox();
        embeddingsModelChoiceBox.getItems().add(currentEmbeddingsModel);
        embeddingsModelChoiceBox.getSelectionModel().selectFirst();
        embeddingsModelChoiceBox.setPrefWidth(400);
        embeddingsModelChoiceBox.setOnAction(e -> {
            String selectedModel = embeddingsModelChoiceBox.getSelectionModel().getSelectedItem();
            if (null != selectedModel && !selectedModel.isBlank()) {
                currentEmbeddingsModel = selectedModel;
                imageBatchLauncher.setCurrentEmbeddingsModel(currentEmbeddingsModel);
                textBatchLauncher.setModel(currentEmbeddingsModel);
            }
        });

        //Multimodal Embedding Service
        Button refreshEmbeddingsModelsButton = new Button("Refresh");
        refreshEmbeddingsModelsButton.setOnAction(e -> {
            RestAccessLayer.requestRestIsAlive(refreshEmbeddingsModelsButton.getScene());
        });
        Button testEmbeddingsImageButton = new Button("Test Image");
        testEmbeddingsImageButton.setOnAction(e -> {
            final String model = currentEmbeddingsModel;
            if (model == null || model.isBlank()) {
                notifyTerminalWarning("Select an embeddings model before testing image embeddings.", scene);
                return;
            }
            try {
                // Use the same managed REST path and request payload as production image batches,
                // without enqueueing a test into the user's active image processing job.
                EmbeddingsImageBatchInput input = new EmbeddingsImageBatchInput();
                input.setInput(List.of(imageUrlFromImage.apply(
                    ResourceUtils.load3DTextureImage("carl-b-portrait"))));
                input.setDimensions(512);
                input.setEmbedding_type("all");
                input.setEncoding_format("float");
                input.setModel(model);
                input.setUser("string");

                notifyTerminalWarning("Sent Image Embeddings Request test using Carl-b.", scene);
                RestAccessLayer.requestManagedImageEmbeddings(input, requestTimeoutMS, (output, error) -> {
                    Exception failure = error;
                    if (failure == null) {
                        try {
                            EmbeddingBatchResponseValidator.validate(output, 1);
                        } catch (RuntimeException ex) {
                            failure = ex;
                        }
                    }
                    if (failure != null) {
                        reportImageEmbeddingsTestFailure(model, failure);
                    } else {
                        notifyTerminalSuccess("Image Embeddings Test Successful: " + model, scene);
                    }
                });
            } catch (IOException | RuntimeException ex) {
                reportImageEmbeddingsTestFailure(model, ex);
            }
        });
        Button testTextEmbeddingButton = new Button("Test Text");
        testTextEmbeddingButton.setOnAction(e -> {
            try {
                EmbeddingsImageInput input = EmbeddingsImageInput.hellocarlTextEmbeddingsImageInput();
                if (null != currentEmbeddingsModel)
                    input.setModel(currentEmbeddingsModel);
                List<Integer> inputIDs = new ArrayList<>();
                inputIDs.add(EMBEDDINGS_TEXT_TESTID);
                RestAccessLayer.requestTextEmbeddings(input, scene, inputIDs, 666);
                notifyTerminalWarning("Sent Text Embeddings Request Test.", scene);
            } catch (IOException ex) {
                LOG.error(null, ex);
            }
        });

        //Chat Completion Service
        chatLocationTextField = new TextField(
            RestAccessLayer.restAccessLayerconfig.getBaseRestURL() +
                RestAccessLayer.restAccessLayerconfig.getChatCompletionEndpoint()
        );
        chatLocationTextField.setPrefWidth(500);
        chatLocationTextField.setEditable(false);

        ChoiceBox<String> chatModelChoiceBox = new ChoiceBox();
        chatModelChoiceBox.getItems().add(currentChatModel);
        chatModelChoiceBox.getSelectionModel().selectFirst();
        chatModelChoiceBox.setPrefWidth(400);
        chatModelChoiceBox.setOnAction(e -> {
            String selectedModel = chatModelChoiceBox.getSelectionModel().getSelectedItem();
            if (null != selectedModel && !selectedModel.isBlank())
                currentChatModel = selectedModel;
        });

        ChoiceBox<String> reasoningEffortChoiceBox = new ChoiceBox<>();
        reasoningEffortChoiceBox.getItems().addAll(
            REASONING_PROVIDER_DEFAULT, "none", "low", "medium", "high", "max", "xhigh");
        reasoningEffortChoiceBox.getSelectionModel().select(chatReasoningEffort);
        reasoningEffortChoiceBox.setPrefWidth(190);
        reasoningEffortChoiceBox.setTooltip(new Tooltip(
            "Controls reasoning_effort for new Hyperdrive chat requests. "
            + "Support is model-dependent; choose Provider default to omit the parameter."));
        reasoningEffortChoiceBox.setOnAction(e -> {
            String selected = reasoningEffortChoiceBox.getSelectionModel().getSelectedItem();
            chatReasoningEffort = REASONING_PROVIDER_DEFAULT.equals(selected) ? null : selected;
        });

        Button refreshChatModelsButton = new Button("Refresh");
        refreshChatModelsButton.setOnAction(e -> {
            RestAccessLayer.requestChatModels(refreshChatModelsButton.getScene());
        });
        Button testChatModelButton = new Button("Test Chat");
        testChatModelButton.setOnAction(e -> {
            ChatCompletionsInput input = ChatCompletionsInput.helloworldChatCompletionsInput();
            if (null != currentChatModel)
                input.setModel(currentChatModel);
            applyChatReasoningEffort(input);
            try {
                RestAccessLayer.requestChatCompletion(input, testChatModelButton.getScene(), CHAT_CHAT_TESTID, 9001);
                notifyTerminalWarning("Sent Chat Completions Test.", scene);
            } catch (JsonProcessingException ex) {
                LOG.error(null, ex);
            }
        });
        Button testVisionModelButton = new Button("Test Vision");
        testVisionModelButton.setOnAction(e -> {
            try {
                ChatCompletionsInput input = ChatCompletionsInput.hellocarlChatCompletionsInput();
                if (null != currentChatModel)
                    input.setModel(currentChatModel);
                applyChatReasoningEffort(input);
                RestAccessLayer.requestChatCompletion(input, testVisionModelButton.getScene(), CHAT_VISION_TESTID, 9001);
                notifyTerminalWarning("Sent Vision Test using Carl-b.", scene);
            } catch (JsonProcessingException ex) {
                LOG.error(null, ex);
            } catch (IOException ex) {
                LOG.error(null, ex);
            }
        });

        //Map components into GridPane container
        servicesGrid.add(new VBox(5,
            new Label("Embeddings Service Location"),
            embeddingsLocationTextField,
            isAliveButton), 0, 0);

        servicesGrid.add(new VBox(5,
                new Label("Current Embeddings Model"),
                embeddingsModelChoiceBox,
                new HBox(10, refreshEmbeddingsModelsButton, testEmbeddingsImageButton, testTextEmbeddingButton)),
            1, 0);

        servicesGrid.add(new VBox(5,
            new Label("Chat Service Location"),
            chatLocationTextField,
            chatStatusButton), 0, 1);

        servicesGrid.add(new VBox(5,
                new Label("Current Chat Model"),
                chatModelChoiceBox,
                new HBox(10, refreshChatModelsButton, testChatModelButton, testVisionModelButton),
                new Label("Reasoning Effort (Chat)"),
                reasoningEffortChoiceBox),
            1, 1);

        // Gateway credentials are optional, including for the unauthenticated OPAL service.
        // PasswordField masks the values; a user must explicitly save to persist them to JSON.
        apiKeyPasswordField = new PasswordField();
        apiKeyPasswordField.setPromptText("Optional API key");
        apiKeyPasswordField.setPrefWidth(500);
        portkeyPasswordField = new PasswordField();
        portkeyPasswordField.setPromptText("Optional Portkey API key");
        portkeyPasswordField.setPrefWidth(400);
        refreshServiceCredentials();

        Button applyCredentialsButton = new Button("Apply Credentials");
        applyCredentialsButton.setOnAction(e -> {
            applyServiceCredentials();
            notifyTerminalSuccess("REST service credentials applied for this session.", scene);
        });
        Button saveCredentialsButton = new Button("Save to Services Config");
        saveCredentialsButton.setTooltip(new Tooltip(
            "Stores API and Portkey credentials as plaintext in defaultRestAccessLayer.json"));
        saveCredentialsButton.setOnAction(e -> {
            applyServiceCredentials();
            try {
                RestAccessLayer.saveDefaultRestConfig();
                notifyTerminalSuccess("REST service configuration saved to the services directory.", scene);
            } catch (IOException ex) {
                LOG.error("Failed to save REST configuration", ex);
                notifyTerminalError("Could not save REST configuration; check services directory permissions.", scene);
            }
        });
        servicesGrid.add(new VBox(5, new Label("API Key (Bearer)"), apiKeyPasswordField), 0, 2);
        servicesGrid.add(new VBox(5, new Label("Portkey API Key"), portkeyPasswordField,
            new HBox(10, applyCredentialsButton, saveCredentialsButton)), 1, 2);

        serviceDirVBox.setAlignment(Pos.CENTER_LEFT);
        servicesGrid.add(serviceDirVBox, 0, 3);

        Separator separator = new Separator();
        GridPane.setColumnSpan(separator, GridPane.REMAINING);
        servicesGrid.add(separator, 0, 4);

        requestsSpinnerVBox.setAlignment(Pos.TOP_LEFT);
        outstandingSpinnerVBox.setAlignment(Pos.TOP_LEFT);
        //@TODO SMP sorry for the magic numbers
        HBox requestsHBox = new HBox(75, requestsSpinnerVBox, outstandingSpinnerVBox);
        requestsHBox.setAlignment(Pos.TOP_LEFT);
        servicesGrid.add(requestsHBox, 0, 5);

        chunkingSpinnerVBox.setAlignment(Pos.CENTER_LEFT);
        servicesGrid.add(chunkingSpinnerVBox, 1, 5);

        textEmbeddingsBorderPane.addEventHandler(DragEvent.DRAG_OVER, event -> {
            if (ResourceUtils.canDragOver(event)) {
                event.acceptTransferModes(TransferMode.COPY);
            } else {
                event.consume();
            }
        });
        textEmbeddingsBorderPane.addEventHandler(DragEvent.DRAG_DROPPED, event -> {
            event.consume();
            Dragboard db = event.getDragboard();
            if (db.hasFiles()) {
                loadTextTask(db.getFiles());
            }
        });
        borderPane.addEventHandler(DragEvent.DRAG_OVER, event -> {
            if (ResourceUtils.canDragOver(event)) {
                event.acceptTransferModes(TransferMode.COPY);
            } else {
                event.consume();
            }
        });
        borderPane.addEventHandler(DragEvent.DRAG_DROPPED, event -> {
            event.consume();
            Dragboard db = event.getDragboard();
            if (db.hasFiles()) {
                loadImagesTask(db.getFiles());
            }
        });

        scene.getRoot().addEventHandler(RestEvent.EMBEDDING_MODELS_ALIVE, event -> {
            AliveModels models = (AliveModels) event.object;
            embeddingsModelChoiceBox.getItems().clear();
            for (AiModel model : models.getData()) {
                embeddingsModelChoiceBox.getItems().add(model.getId());
            }
            if (embeddingsModelChoiceBox.getItems().contains(currentEmbeddingsModel)) {
                embeddingsModelChoiceBox.getSelectionModel().select(currentEmbeddingsModel);
            } else if (!embeddingsModelChoiceBox.getItems().isEmpty()) {
                embeddingsModelChoiceBox.getSelectionModel().selectFirst();
            }
        });
        scene.getRoot().addEventHandler(RestEvent.CHAT_MODELS_ALIVE, event -> {
            AliveModels models = (AliveModels) event.object;
            chatModelChoiceBox.getItems().clear();
            for (AiModel model : models.getData()) {
                chatModelChoiceBox.getItems().add(model.getId());
            }
            if (chatModelChoiceBox.getItems().contains(currentChatModel)) {
                chatModelChoiceBox.getSelectionModel().select(currentChatModel);
            } else if (!chatModelChoiceBox.getItems().isEmpty()) {
                chatModelChoiceBox.getSelectionModel().selectFirst();
            }
        });

        scene.getRoot().addEventHandler(RestEvent.NEW_EMBEDDINGS_LANDMARKIMAGE, event -> {
            EmbeddingsImageOutput output = (EmbeddingsImageOutput) event.object;
            List<Integer> inputIDs = (List<Integer>) event.object2;
            String msg = "Received " + output.getData().size() + " embeddings at "
                + format.format(LocalDateTime.now());

            int totalListItems = landmarkImageBuilderBox.getItems().size();
            for (int i = 0; i < output.getData().size(); i++) {
                if (i <= totalListItems) {
                    EmbeddingsImageData currentOutput = output.getData().get(i);
                    int currentInputID = inputIDs.get(i);
                    landmarkImageBuilderBox.getItems().stream()
                        .filter(fi -> fi.landmarkID == currentInputID)
                        .forEach(item -> {
                            item.setEmbeddings(currentOutput.getEmbedding());
                            item.addMetaData("object", currentOutput.getObject());
                            item.addMetaData("type", currentOutput.getType());
                        });
                }
            }
            outstandingRequests.put(output.getRequestNumber(), REQUEST_STATUS.SUCCEEDED);
            //@DEBUG SMP
            //System.out.println(msg);
            if (!outstandingRequests.containsValue(REQUEST_STATUS.REQUESTED)) {
                outstandingRequests.clear();
            }
        });

        scene.getRoot().addEventHandler(RestEvent.NEW_EMBEDDINGS_IMAGE, event -> {
            EmbeddingsImageOutput output = (EmbeddingsImageOutput) event.object;
            List<Integer> inputIDs = (List<Integer>) event.object2;
            for (EmbeddingsImageData data : output.getData()) {
                int index = data.getIndex();
                if (index < 0 || index >= inputIDs.size()) {
                    LOG.warn("Ignoring invalid image embedding index {}", index);
                    continue;
                }
                int id = inputIDs.get(index);
                if (id == EMBEDDINGS_IMAGE_TESTID) {
                    notifyTerminalSuccess("Image Embeddings Test Successful", scene);
                } else {
                    imageEmbeddingsListView.getItems().filtered(item -> item.imageID == id)
                        .forEach(item -> {
                            item.setEmbeddings(data.getEmbedding());
                            item.addMetaData("object", data.getObject());
                            item.addMetaData("type", data.getType());
                        });
                    if (imageOutstandingRequests.containsKey(id)) {
                        imageOutstandingRequests.put(id, REQUEST_STATUS.SUCCEEDED);
                    }
                }
            }
            updateImageEmbeddingsProgress();
        });
        scene.getRoot().addEventHandler(RestEvent.ERROR_EMBEDDINGS_IMAGE, event -> {
            List<Integer> failedInputIDs = (List<Integer>) event.object;
            for (Integer id : failedInputIDs) {
                if (imageOutstandingRequests.containsKey(id)) {
                    imageOutstandingRequests.put(id, REQUEST_STATUS.FAILED);
                }
            }
            updateImageEmbeddingsProgress();
        });

        scene.getRoot().addEventHandler(RestEvent.ERROR_EMBEDDINGS_TEXT, event -> {
            List<Integer> inputIDs = (List<Integer>) event.object;
            int request = (int) event.object2;
            PendingTextLandmarkRequest landmarkFailure = pendingTextLandmarkRequests.remove(request);
            if (landmarkFailure != null) {
                recordTextLandmarkRefreshOutcome(landmarkFailure, LandmarkRefreshOutcome.FAILED);
                return;
            }
            boolean managed = false;
            for (Integer id : inputIDs) {
                if (textOutstandingRequests.containsKey(id)) {
                    textOutstandingRequests.put(id, REQUEST_STATUS.FAILED);
                    managed = true;
                }
            }
            if (managed) updateTextEmbeddingsProgress();
            else outstandingRequests.put(request, REQUEST_STATUS.FAILED);
        });
        scene.getRoot().addEventHandler(RestEvent.NEW_CHAT_COMPLETION, event -> {
            ChatCompletionsOutput output = (ChatCompletionsOutput) event.object;
            if (handleTopicSummaryResponse(output)) return;
            //@DEBUG SMP
            //String msg = "Received " + output.getChoices().size() + " Chat Choices at " + LocalDateTime.now();
            outstandingRequests.put(output.getRequestNumber(), REQUEST_STATUS.SUCCEEDED);
            if (output.getInputID() == CHAT_CHAT_TESTID) {
                notifyTerminalSuccess("Chat Model Response Successful", scene);
                return;
            }
            if (output.getInputID() == CHAT_VISION_TESTID) {
                notifyTerminalSuccess("Vision Model Response Successful", scene);
                return;
            }
            imageEmbeddingsListView.getItems().stream()
                .filter(t -> t.imageID == output.getInputID())
                .forEach(item -> {
                    ChatCaptionResponse response = stringToChatCaptionResponse
                        .apply(output.getChoices().get(0).getRaw());
                    if (null != response) {
                        if (null != response.getCaption())
                            item.setFeatureVectorLabel(response.getCaption());
                        if (null != response.getDescription())
                            item.addDescription(response.getDescription());
                        if (null != response.getExplanation())
                            item.addExplanation(response.getExplanation());
                    }
                });
            outstandingRequests.remove(output.getRequestNumber());
            if (!outstandingRequests.containsValue(REQUEST_STATUS.REQUESTED)) {
                imageEmbeddingRequestIndicator.spin(false);
                imageEmbeddingRequestIndicator.fadeBusy(true);
            }
        });
        scene.getRoot().addEventHandler(RestEvent.ERROR_CHAT_COMPLETIONS, event -> {
            // ChatCompletionCallback puts request number in object, input ID in object2.
            int request = (int) event.object;
            if (pendingTopicSummaries.remove(request) != null) {
                notifyTerminalError("Topic summarization request failed.", scene);
                return;
            }
            outstandingRequests.put(request, REQUEST_STATUS.FAILED);
        });
        scene.getRoot().addEventHandler(RestEvent.NEW_EMBEDDINGS_TEXT, event -> {
            EmbeddingsImageOutput output = (EmbeddingsImageOutput) event.object;
            List<Integer> inputIDs = (List<Integer>) event.object2;
            for (EmbeddingsImageData data : output.getData()) {
                int index = data.getIndex();
                if (index < 0 || index >= inputIDs.size()) {
                    LOG.warn("Ignoring invalid text embedding index {}", index);
                    continue;
                }
                int id = inputIDs.get(index);
                if (id == EMBEDDINGS_TEXT_TESTID) {
                    notifyTerminalSuccess("Text Embeddings Test Successful", scene);
                } else {
                    textEmbeddingsListView.getItems().stream().filter(item -> item.textID == id)
                        .forEach(item -> {
                            item.setEmbeddings(data.getEmbedding());
                            item.addMetaData("object", data.getObject());
                            item.addMetaData("type", data.getType());
                        });
                    if (textOutstandingRequests.containsKey(id)) {
                        textOutstandingRequests.put(id, REQUEST_STATUS.SUCCEEDED);
                    }
                }
            }
            updateTextEmbeddingsProgress();
        });
        scene.getRoot().addEventHandler(RestEvent.NEW_EMBEDDINGS_LANDMARKTEXT, event -> {
            EmbeddingsImageOutput output = (EmbeddingsImageOutput) event.object;
            if (output == null) {
                LOG.warn("Text landmark response contained no output");
                return;
            }
            PendingTextLandmarkRequest pending = pendingTextLandmarkRequests.remove(output.getRequestNumber());
            if (pending == null) {
                LOG.debug("Ignoring untracked text landmark response {}", output.getRequestNumber());
                return;
            }
            List<Integer> inputIDs = (List<Integer>) event.object2;
            if (inputIDs == null || inputIDs.size() != 1 || inputIDs.get(0) != pending.id()
                || output.getData() == null || output.getData().size() != 1
                || output.getData().get(0) == null || output.getData().get(0).getIndex() != 0) {
                LOG.warn("Invalid text landmark response shape for request {}", output.getRequestNumber());
                recordTextLandmarkRefreshOutcome(pending, LandmarkRefreshOutcome.FAILED);
                return;
            }
            EmbeddingsImageData data = output.getData().get(0);
            double[] vector = toFiniteEmbedding(data.getEmbedding());
            if (!TextLandmarkSimilarityEngine.usable(vector)) {
                LOG.warn("Invalid text landmark embedding for request {}", output.getRequestNumber());
                recordTextLandmarkRefreshOutcome(pending, LandmarkRefreshOutcome.FAILED);
                return;
            }
            LandmarkTextListItem item = landmarkTextBuilderBox.getItems().stream()
                .filter(li -> li.landmarkID == pending.id()).findFirst().orElse(null);
            if (item == null || !item.acceptEmbeddingResponse(pending.revision(), pending.requestedText(),
                pending.model(), currentEmbeddingsModel, data.getEmbedding())) {
                LOG.debug("Discarding stale text landmark response {}", output.getRequestNumber());
                recordTextLandmarkRefreshOutcome(pending, LandmarkRefreshOutcome.STALE);
                return;
            }
            item.addMetaData("object", data.getObject());
            item.addMetaData("type", data.getType());
            if (pending.model() != null) item.addMetaData("embedding_model", pending.model());
            recordTextLandmarkRefreshOutcome(pending, LandmarkRefreshOutcome.SUCCESS);
        });
        scene.getRoot().addEventHandler(ImageEvent.NEW_SCAN_IMAGE, event -> {
            Image scanImage = (Image) event.object;
            //write out image to file
            File newFile;
            try {
                newFile = ResourceUtils.saveImageFile(scanImage);
                EmbeddingsImageListItem newItem = new EmbeddingsImageListItem(newFile, renderIconsCheckBox.isSelected());
                imageEmbeddingsListView.getItems().add(0, newItem);
                imageFilesCountLabel.setText(String.valueOf(imageEmbeddingsListView.getItems().size()));
                if (!imageEmbeddingsListView.getItems().isEmpty()) {
                    //trigger baseImageView to change
                    imageEmbeddingsListView.getSelectionModel().selectFirst();
                } else {
                    baseImage = waitingImage;
                    baseImageView.setImage(baseImage);
                }
            } catch (IOException ex) {
                LOG.error(null, ex);
            }
        });
        scene.getRoot().addEventHandler(HyperdriveEvent.NEW_BATCH_IMAGELOAD, event -> {
            if (null != event.object1) {
                List<EmbeddingsImageListItem> newItems = (List<EmbeddingsImageListItem>) event.object1;
                imageEmbeddingsListView.getItems().addAll(newItems);
            }
            if (null != event.object2) {
                ArrayList<File> newImageFiles = (ArrayList<File>) event.object2;
                imageFilesList.addAll(newImageFiles);
            }
            imageFilesCountLabel.setText(String.valueOf(imageEmbeddingsListView.getItems().size()));
            if (!imageEmbeddingsListView.getItems().isEmpty()) {
                //trigger baseImageView to change
                imageEmbeddingsListView.getSelectionModel().selectFirst();
            } else {
                baseImage = waitingImage;
                baseImageView.setImage(baseImage);
            }
        });
        scene.getRoot().addEventHandler(HyperdriveEvent.NEW_BATCH_TEXTLOAD, event -> {
            if (null != event.object1) {
                List<EmbeddingsTextListItem> newItems = (List<EmbeddingsTextListItem>) event.object1;
                textEmbeddingsListView.getItems().addAll(newItems);
            }
            if (null != event.object2) {
                ArrayList<File> newImageFiles = (ArrayList<File>) event.object2;
                textFilesList.addAll(newImageFiles);
            }
            refreshTextFileCount();

            if (!textEmbeddingsListView.getItems().isEmpty()) {
                textEmbeddingsListView.getSelectionModel().selectFirst();
            } else {
                baseTextArea.clear();
            }
        });

        getStyleClass().add("hyperdrive-pane");
        imageBatchLauncher = new ImageEmbeddingsBatchLauncher(scene, currentEmbeddingsModel);
        textBatchLauncher = new TextEmbeddingsBatchLauncher(currentEmbeddingsModel);
        imageEmbeddingManager = new BatchRequestManager<>(
            maxInFlightBatches, requestTimeoutMS, 3,
            batchNumber::getAndIncrement, requestNumber::getAndIncrement,
            (batch, batchNum, reqId) -> () -> {
                int jobGeneration = imageJobGeneration.get();
                Platform.runLater(() -> {
                    imageEmbeddingRequestIndicator.setFadeTimeMS(250);
                    imageEmbeddingRequestIndicator.setLabelLater("Sending image batch " + batchNum);
                });
                imageBatchLauncher.launchBatch(batch, batchNum, reqId,
                    imageEmbeddingManager.getTimeoutMillis(), (output, ex) -> {
                        if (ex != null) {
                            imageEmbeddingManager.completeFailure(reqId, batchNum, batch, 0, ex);
                        } else {
                            imageEmbeddingManager.completeSuccess(reqId, batchNum, batch, 0,
                                () -> Platform.runLater(() -> {
                                    if (jobGeneration == imageJobGeneration.get()) {
                                        scene.getRoot().fireEvent(new RestEvent(RestEvent.NEW_EMBEDDINGS_IMAGE,
                                            output, batch.stream().map(item -> item.imageID).toList()));
                                    }
                                }));
                        }
                    });
            },
            result -> {
                int jobGeneration = imageJobGeneration.get();
                if (result.status() != BatchRequestManager.BatchResult.Status.SUCCESS) {
                    Platform.runLater(() -> {
                        if (jobGeneration == imageJobGeneration.get()) {
                            scene.getRoot().fireEvent(new RestEvent(RestEvent.ERROR_EMBEDDINGS_IMAGE,
                                result.batch().stream().map(item -> item.imageID).toList(), result.requestId()));
                        }
                    });
                }
            }
        );
        textEmbeddingManager = new BatchRequestManager<>(
            maxInFlightBatches, requestTimeoutMS, 3,
            batchNumber::getAndIncrement, requestNumber::getAndIncrement,
            (batch, batchNum, reqId) -> () -> {
                int jobGeneration = textJobGeneration.get();
                Platform.runLater(() -> {
                    textEmbeddingRequestIndicator.setFadeTimeMS(250);
                    textEmbeddingRequestIndicator.setLabelLater("Sending text batch " + batchNum);
                });
                textBatchLauncher.launchBatch(batch, batchNum, reqId,
                    textEmbeddingManager.getTimeoutMillis(), (output, ex) -> {
                        if (ex != null) {
                            textEmbeddingManager.completeFailure(reqId, batchNum, batch, 0, ex);
                        } else {
                            textEmbeddingManager.completeSuccess(reqId, batchNum, batch, 0,
                                () -> Platform.runLater(() -> {
                                    if (jobGeneration == textJobGeneration.get()) {
                                        scene.getRoot().fireEvent(new RestEvent(RestEvent.NEW_EMBEDDINGS_TEXT,
                                            output, batch.stream().map(item -> item.textID).toList()));
                                    }
                                }));
                        }
                    });
            },
            result -> {
                int jobGeneration = textJobGeneration.get();
                if (result.status() != BatchRequestManager.BatchResult.Status.SUCCESS) {
                    Platform.runLater(() -> {
                        if (jobGeneration == textJobGeneration.get()) {
                            scene.getRoot().fireEvent(new RestEvent(RestEvent.ERROR_EMBEDDINGS_TEXT,
                                result.batch().stream().map(item -> item.textID).toList(), result.requestId()));
                        }
                    });
                }
            }
        );
        imageEmbeddingManager.setRequestDelayMillis(requestDelay);
        textEmbeddingManager.setRequestDelayMillis(requestDelay);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            imageEmbeddingManager.shutdown();
            textEmbeddingManager.shutdown();
        }));
    }

    /** Keep the visible file count consistent with the text chunks still in the list. */
    private void refreshTextFileCount() {
        textFilesList.clear();
        textEmbeddingsListView.getItems().stream()
            .map(EmbeddingsTextListItem::getFile)
            .distinct().forEach(textFilesList::add);
        textFilesCountLabel.setText(Integer.toString(textFilesList.size()));
    }

    /** Classify unsupported image-capability errors as user-actionable warnings. */
    private void reportImageEmbeddingsTestFailure(String model, Exception error) {
        String details = error.getMessage() == null ? error.toString() : error.getMessage();
        String lower = details.toLowerCase(Locale.ROOT);
        boolean unsupportedImageModel = lower.contains("not a multimodal model")
            || lower.contains("does not support image")
            || lower.contains("doesn't support image")
            || lower.contains("image input is not supported");
        if (unsupportedImageModel) {
            LOG.warn("Image Embeddings Test rejected model '{}': {}", model,
                details.substring(0, Math.min(details.length(), 4096)));
            notifyTerminalWarning("Image Embeddings Test: '" + model
                + "' does not support images. Select a multimodal embedding model.", scene);
        } else {
            LOG.error("Image Embeddings Test failed for model '{}'", model, error);
            notifyTerminalError("Image Embeddings Test failed for '" + model
                + "'. See trinity.log for details.", scene);
        }
    }

    private void updateImageEmbeddingsProgress() {
        if (imageOutstandingRequests.isEmpty()) return;
        int total = imageOutstandingRequests.size();
        long complete = imageOutstandingRequests.values().stream()
            .filter(status -> status != REQUEST_STATUS.REQUESTED).count();
        imageEmbeddingRequestIndicator.setPercentComplete(complete / (double) total);
        imageEmbeddingRequestIndicator.setTopLabelLater("Received " + complete + " of " + total);
        if (complete == total) {
            imageEmbeddingRequestIndicator.spin(false);
            imageEmbeddingRequestIndicator.fadeBusy(true);
            imageOutstandingRequests.clear();
        }
    }

    private void updateTextEmbeddingsProgress() {
        if (textOutstandingRequests.isEmpty()) return;
        int total = textOutstandingRequests.size();
        long complete = textOutstandingRequests.values().stream()
            .filter(status -> status != REQUEST_STATUS.REQUESTED).count();
        textEmbeddingRequestIndicator.setPercentComplete(complete / (double) total);
        textEmbeddingRequestIndicator.setTopLabelLater("Received " + complete + " of " + total);
        if (complete == total) {
            textEmbeddingRequestIndicator.spin(false);
            textEmbeddingRequestIndicator.fadeBusy(true);
            textOutstandingRequests.clear();
        }
    }

    private void enqueueTextEmbeddings(List<EmbeddingsTextListItem> items) {
        textPreparationInProgress = false;
        if (items.isEmpty()) {
            textEmbeddingRequestIndicator.setTopLabelLater("No nonempty text chunks to embed");
            textEmbeddingRequestIndicator.spin(false);
            textEmbeddingRequestIndicator.fadeBusy(true);
            notifyTerminalWarning("No nonempty text chunks were selected for embedding", scene);
            return;
        }
        List<List<EmbeddingsTextListItem>> batches = new ArrayList<>();
        for (int i = 0; i < items.size(); i += batchSize) {
            batches.add(new ArrayList<>(items.subList(i, Math.min(i + batchSize, items.size()))));
        }
        textJobGeneration.incrementAndGet();
        textOutstandingRequests.clear();
        for (EmbeddingsTextListItem item : items) {
            textOutstandingRequests.put(item.textID, REQUEST_STATUS.REQUESTED);
        }
        textBatchLauncher.setModel(currentEmbeddingsModel);
        if (!textEmbeddingManager.enqueue(batches)) {
            LOG.warn("Text embedding job already in progress");
        }
    }

    public static void exportFeatureCollection(String title, FeatureCollection fc) {
        FileChooser saver = new FileChooser();
        saver.setTitle(title);
        File saveAsFile = saver.showSaveDialog(null);
        if (null != saveAsFile) {
            FeatureCollectionFile file = new FeatureCollectionFile(saveAsFile.getAbsolutePath());
            file.featureCollection = fc;
            try {
                file.writeContent();
            } catch (IOException ex) {
                LOG.error(null, ex);
            }
        }
    }

    private void applyServiceCredentials() {
        if (RestAccessLayer.restAccessLayerconfig == null) return;
        RestAccessLayer.restAccessLayerconfig.setApiKey(
            apiKeyPasswordField.getText().isBlank() ? null : apiKeyPasswordField.getText().strip());
        RestAccessLayer.restAccessLayerconfig.setPortkey(
            portkeyPasswordField.getText().isBlank() ? null : portkeyPasswordField.getText().strip());
    }

    private void refreshServiceCredentials() {
        if (RestAccessLayer.restAccessLayerconfig == null) return;
        String apiKey = RestAccessLayer.restAccessLayerconfig.getApiKey();
        String portkey = RestAccessLayer.restAccessLayerconfig.getPortkey();
        apiKeyPasswordField.setText(apiKey == null ? "" : apiKey);
        portkeyPasswordField.setText(portkey == null ? "" : portkey);
    }

    private void applyServiceDir() {
        try {
            RestAccessLayer.loadDefaultRestConfig();
            refreshServiceCredentials();
            embeddingsLocationTextField.setText(
                RestAccessLayer.restAccessLayerconfig.getBaseRestURL() +
                    RestAccessLayer.restAccessLayerconfig.getImageEmbeddingsEndpoint()
            );
            chatLocationTextField.setText(
                RestAccessLayer.restAccessLayerconfig.getBaseRestURL() +
                    RestAccessLayer.restAccessLayerconfig.getChatCompletionEndpoint()
            );

        } catch (IOException ex) {
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.setHeaderText("Check services directory path");
            alert.setContentText("Error loading from: \n" + RestAccessLayer.SERVICES_DEFAULT_PATH);
            alert.setGraphic(ResourceUtils.loadIcon("error", 75));
            alert.initStyle(StageStyle.TRANSPARENT);
            DialogPane dialogPane = alert.getDialogPane();
            dialogPane.setBackground(Background.EMPTY);
            dialogPane.getScene().setFill(Color.TRANSPARENT);
            String DIALOGCSS = StyleResourceProvider.getResource("dialogstyles.css").toExternalForm();
            dialogPane.getStylesheets().add(DIALOGCSS);
            alert.showAndWait();
        }
    }

    public void chooseCaptionsTask(List<EmbeddingsImageListItem> items, List<String> choices) {
        ChooseCaptionsTask requestTask = new ChooseCaptionsTask(scene,
            imageEmbeddingRequestIndicator, requestNumber, currentChatModel,
            outstandingRequests, items, choices);
        Thread t = new Thread(requestTask, "Trinity Image Auto-choose Captions Request");
        t.setDaemon(true);
        t.start();
    }

    private void recordTextLandmarkRefreshOutcome(PendingTextLandmarkRequest pending, LandmarkRefreshOutcome outcome) {
        TextLandmarkRefreshStats stats = textLandmarkRefreshRuns.get(pending.runId());
        if (stats == null) return;
        stats.complete++;
        switch (outcome) {
            case SUCCESS -> stats.success++;
            case STALE -> stats.stale++;
            default -> stats.failed++;
        }
        finishTextLandmarkRefreshIfComplete(pending.runId());
    }

    private void finishTextLandmarkRefreshIfComplete(int runId) {
        TextLandmarkRefreshStats stats = textLandmarkRefreshRuns.get(runId);
        if (stats == null || stats.complete < stats.total) return;
        textLandmarkRefreshRuns.remove(runId);
        String message = "Text landmark refresh: " + stats.success + " updated, "
            + stats.failed + " failed, " + stats.stale + " stale, " + stats.skipped + " skipped.";
        LOG.info(message);
        if (stats.failed > 0 && stats.success == 0) notifyTerminalError(message, scene);
        else if (stats.failed > 0 || stats.stale > 0 || stats.skipped > 0)
            notifyTerminalWarning(message, scene);
        else notifyTerminalSuccess(message, scene);
    }

    private void showTextSimilarityAlert(Alert.AlertType severity, String heading, String message) {
        Alert alert = new Alert(severity);
        alert.setTitle("Hyperdrive Text Landmark Similarity");
        alert.setHeaderText(heading);
        alert.setContentText(message);
        alert.initOwner(scene.getWindow());
        alert.showAndWait();
    }

    /** Convert a FeatureVector defensively without touching the JavaFX scene graph. */
    private static double[] toFiniteEmbedding(List<Double> values) {
        if (values == null || values.isEmpty()) return null;
        double[] vector = new double[values.size()];
        for (int i = 0; i < values.size(); i++) {
            Double value = values.get(i);
            if (value == null || !Double.isFinite(value)) return null;
            vector[i] = value;
        }
        return vector;
    }

    /** Clustering runs against snapshot copies of N-dimensional embeddings, never 3D projections. */
    private void discoverTextTopics() {
        List<EmbeddingsTextListItem> source = topicDiscoveryPane.selectedOnly()
            ? List.copyOf(textEmbeddingsListView.getSelectionModel().getSelectedItems())
            : List.copyOf(textEmbeddingsListView.getItems());
        if (source.isEmpty()) {
            showTextSimilarityAlert(Alert.AlertType.WARNING, "No Text Available",
                "Load embedded text chunks (or select some chunks) before discovering topics.");
            return;
        }
        // Determine a common model dimension; exclude incomplete, invalid and mismatched inputs.
        Map<Integer, Integer> dimensions = new HashMap<>();
        for (EmbeddingsTextListItem item : source) {
            double[] vector = toFiniteEmbedding(item.getFeatureVector().getData());
            if (item.embeddingsReceived() && TextLandmarkSimilarityEngine.usable(vector)
                && Arrays.stream(vector).anyMatch(value -> value != 0.0))
                dimensions.merge(vector.length, 1, Integer::sum);
        }
        if (dimensions.isEmpty()) {
            showTextSimilarityAlert(Alert.AlertType.WARNING, "No Valid Text Embeddings",
                "Request text embeddings before discovering topics.");
            return;
        }
        int dimension = dimensions.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        List<TopicDiscoveryEngine.Sample> samples = new ArrayList<>();
        for (EmbeddingsTextListItem item : source) {
            double[] vector = toFiniteEmbedding(item.getFeatureVector().getData());
            if (!item.embeddingsReceived() || !TextLandmarkSimilarityEngine.usable(vector)
                || vector.length != dimension || Arrays.stream(vector).allMatch(value -> value == 0.0)) continue;
            samples.add(new TopicDiscoveryEngine.Sample(item.textID, item.contents, vector));
        }
        topicDiscoveryPane.discover(List.copyOf(samples), source.size() - samples.size(), currentEmbeddingsModel);
    }

    private void installDiscoveredTextLandmarks(List<TopicDiscoveryEngine.Topic> approved) {
        int added = 0;
        for (var topic : approved) {
            if (!topicDiscoveryPane.stillContains(topic)) continue;
            String name = topic.name();
            boolean duplicate = landmarkTextBuilderBox.getItems().stream()
                .anyMatch(item -> item.getFeatureVectorLabel().equalsIgnoreCase(name));
            if (duplicate) continue;
            List<Double> centroid = Arrays.stream(topic.centroid()).boxed().toList();
            landmarkTextBuilderBox.addDiscoveredTopic(name, topic.summary(), centroid, topic.size(),
                topicDiscoveryPane.sourceEmbeddingModel());
            added++;
        }
        if (added == 0) notifyTerminalWarning("No new topic landmarks generated (duplicates or no selections).", scene);
        else notifyTerminalSuccess("Generated " + added + " discovered text landmarks; classification remains manual.", scene);
    }

    private void summarizeDiscoveredTextTopic(TopicDiscoveryEngine.Topic topic) {
        if (currentChatModel == null || currentChatModel.isBlank()) {
            showTextSimilarityAlert(Alert.AlertType.WARNING, "No Chat Model",
                "Select a chat completion model in the Services tab to summarize topics.");
            return;
        }
        if (!topicDiscoveryPane.stillContains(topic)) return;
        if (pendingTopicSummaries.values().stream().anyMatch(p -> p.topic() == topic)) {
            notifyTerminalWarning("A summary request for this topic is already in flight.", scene);
            return;
        }
        if (RestAccessLayer.restAccessLayerconfig == null
            || RestAccessLayer.restAccessLayerconfig.getBaseRestURL() == null
            || RestAccessLayer.restAccessLayerconfig.getChatCompletionEndpoint() == null) {
            showTextSimilarityAlert(Alert.AlertType.WARNING, "Chat Service Not Configured",
                "Configure the chat completion endpoint in the Services tab before summarizing topics.");
            return;
        }
        StringBuilder prompt = new StringBuilder("You are labeling a discovered cluster of document passages. "
            + "Return exactly two lines: TITLE: a concise neutral category name; "
            + "SUMMARY: a factual one-sentence description grounded ONLY in the excerpts. "
            + "Do not invent details.\nKeywords: " + String.join(", ", topic.keywords()));
        for (String passage : topic.representative()) prompt.append("\nEXCERPT: ").append(passage);
        ChatCompletionsInput input = new ChatCompletionsInput();
        ChatMessage message = new ChatMessage();
        message.setRole("user");
        Content content = new Content();
        content.setTypeByEnum(Content.TYPE_ENUM.text);
        content.setText(prompt.toString());
        message.addContent(content);
        input.getMessages().add(message);
        input.setModel(currentChatModel);
        applyChatReasoningEffort(input);
//        input.setMax_tokens(1024);
        input.setTemperature(0.1);
        int requestId = requestNumber.getAndIncrement();
        pendingTopicSummaries.put(requestId, new PendingTopicSummary(topic, topic.name()));
        try {
            // Negative input ID keeps topic responses distinct from image-caption responses.
            RestAccessLayer.requestChatCompletion(input, scene, -1000000 - requestId, requestId);
            notifyTerminalWarning("Requested chat-model summary for " + topic.name() + ".", scene);
        } catch (Exception ex) {
            pendingTopicSummaries.remove(requestId);
            LOG.error("Unable to summarize discovered topic", ex);
            notifyTerminalError("Unable to submit topic summarization request.", scene);
        }
    }

    private boolean handleTopicSummaryResponse(ChatCompletionsOutput output) {
        if (output == null) return false;
        PendingTopicSummary pending = pendingTopicSummaries.remove(output.getRequestNumber());
        if (pending == null) return false;
        if (!topicDiscoveryPane.stillContains(pending.topic())
            || !Objects.equals(pending.topic().name(), pending.titleAtRequest())) {
            notifyTerminalWarning("Ignored stale topic summary response.", scene);
            return true;
        }
        String text = null;
        if (output.getChoices() != null && !output.getChoices().isEmpty()) {
            var choice = output.getChoices().get(0);
            text = choice.getMessage() != null ? choice.getMessage().getContent() : null;
            if (text == null || text.isBlank()) text = choice.getText();
            if (text == null || text.isBlank()) text = choice.getRaw();
        }
        
        if (text == null || text.isBlank()) {
            var choice = output.getChoices() == null || output.getChoices().isEmpty()
                ? null : output.getChoices().get(0);

            String finishReason = choice == null ? null : choice.getFinish_reason();
            String reasoning = choice == null || choice.getMessage() == null
                ? null : choice.getMessage().getReasoning_content();
            Integer completionTokens = output.getUsage() == null
                ? null : output.getUsage().getCompletion_tokens();
            LOG.warn(
                "Empty topic summary: model={}, request={}, finish_reason={}, "
                    + "completion_tokens={}, reasoning_chars={}",
                output.getModel(),
                output.getRequestNumber(),
                finishReason,
                completionTokens,
                reasoning == null ? 0 : reasoning.length()
            );

            if ("length".equalsIgnoreCase(finishReason)) {
                notifyTerminalWarning(
                    "Topic summary exceeded the model's output token limit.",
                    scene
                );
            } else {
                notifyTerminalError(
                    "Chat model returned an empty topic summary.",
                    scene
                );
            }
            return true;
        }

        String name = null;
        String summary = null;
        for (String line : text.split("\\R")) {
            String value = line.strip();
            if (value.regionMatches(true, 0, "TITLE:", 0, 6)) name = value.substring(6).strip();
            if (value.regionMatches(true, 0, "SUMMARY:", 0, 8)) summary = value.substring(8).strip();
        }
        if (name != null && !name.isBlank()) pending.topic().setName(name);
        if (summary != null && !summary.isBlank()) pending.topic().setSummary(summary);
        else pending.topic().setSummary(text.strip());
        topicDiscoveryPane.refreshDisplay();
        notifyTerminalSuccess("Topic summary received: " + pending.topic().name(), scene);
        return true;
    }

    /** Only invoked on the FX thread: snapshot data before launching background computation.
     * @param items
     * @param landmarks */
    public void requestTextLandmarkSimilarityTask(
        List<EmbeddingsTextListItem> items, List<? extends LandmarkListItem> landmarks) {
        if (knowledgeExtractionTask != null) {
            notifyTerminalWarning("Finish or cancel knowledge extraction before computing text similarity", scene);
            return;
        }

        if (items == null || items.isEmpty()) {
            showTextSimilarityAlert(Alert.AlertType.WARNING, "No Text Chunks Selected",
                "Select one or more text chunks before computing landmark similarity.");
            return;
        }
        if (landmarks == null || landmarks.isEmpty()) {
            showTextSimilarityAlert(Alert.AlertType.WARNING, "No Landmarks Available",
                "Add and embed at least one landmark before computing similarity.");
            return;
        }

        String metricName = metricChoiceBox.getSelectionModel().getSelectedItem();
        Metric metric;
        try {
            metric = Metric.getMetric(metricName);
        } catch (IllegalArgumentException | NullPointerException ex) {
            showTextSimilarityAlert(Alert.AlertType.ERROR, "Invalid Distance Metric",
                "Select a supported similarity metric before classifying text chunks.");
            return;
        }

        List<RequestTextLandmarkSimilarityTask.Target> targets = new ArrayList<>();
        int invalidTargets = 0;
        for (EmbeddingsTextListItem item : List.copyOf(items)) {
            double[] values = toFiniteEmbedding(item.getFeatureVector().getData());
            if (!item.embeddingsReceived() || !TextLandmarkSimilarityEngine.usable(values)) {
                invalidTargets++;
                continue;
            }
            targets.add(new RequestTextLandmarkSimilarityTask.Target(item,
                item.getFeatureVectorLabel(), List.copyOf(item.getFeatureVector().getData()), values));
        }
        if (targets.isEmpty()) {
            showTextSimilarityAlert(Alert.AlertType.WARNING, "No Valid Text Embeddings",
                "All selected chunks have missing or invalid embeddings. Request embeddings first.");
            return;
        }

        List<TextLandmarkSimilarityEngine.Landmark> candidates = new ArrayList<>();
        int invalidLandmarks = 0;
        for (LandmarkListItem item : List.copyOf(landmarks)) {
            boolean fresh = !(item instanceof LandmarkTextListItem textLandmark)
                || textLandmark.isEmbeddingFresh(currentEmbeddingsModel);
            double[] values = toFiniteEmbedding(item.getFeatureVector().getData());
            if (!item.hasEmbeddings() || !fresh || !TextLandmarkSimilarityEngine.usable(values)
                || item.getFeatureVectorLabel() == null || item.getFeatureVectorLabel().isBlank()) {
                invalidLandmarks++;
                continue;
            }
            candidates.add(new TextLandmarkSimilarityEngine.Landmark(item.getFeatureVectorLabel(), values));
        }
        if (candidates.isEmpty()) {
            showTextSimilarityAlert(Alert.AlertType.WARNING, "No Valid Landmarks",
                "Every landmark is unembedded, stale, blank, or contains invalid values. Refresh embeddings.");
            return;
        }

        boolean hasCompatiblePairs = targets.stream().anyMatch(target -> candidates.stream()
            .anyMatch(candidate -> TextLandmarkSimilarityEngine.compatible(target.values(), candidate.values())));
        if (!hasCompatiblePairs) {
            showTextSimilarityAlert(Alert.AlertType.ERROR, "Embedding Dimensions Incompatible",
                "None of the selected text chunks and valid landmarks have matching embedding dimensions.");
            return;
        }
        Set<Integer> targetDimensions = new HashSet<>();
        targets.forEach(target -> targetDimensions.add(target.values().length));
        int unmatchedLandmarks = (int) candidates.stream()
            .filter(candidate -> !targetDimensions.contains(candidate.values().length)).count();
        invalidLandmarks += unmatchedLandmarks;
        int excludedLandmarks = invalidLandmarks;
        int excludedTargets = invalidTargets;

        if (activeTextSimilarityTask != null) activeTextSimilarityTask.cancel();
        RequestTextLandmarkSimilarityTask task = new RequestTextLandmarkSimilarityTask(
            scene, textEmbeddingRequestIndicator, targets, candidates, metric);
        activeTextSimilarityTask = task;
        textEmbeddingRequestIndicator.setFadeTimeMS(250);
        textEmbeddingRequestIndicator.setLabelLater("Computing text landmark similarity...");
        textEmbeddingRequestIndicator.spin(true);
        textEmbeddingRequestIndicator.fadeBusy(false);
        task.setOnSucceeded(e -> {
            if (activeTextSimilarityTask != task) return;
            int applied = 0;
            int changedDuringOperation = 0;
            for (RequestTextLandmarkSimilarityTask.Classification classification : task.getClassifications()) {
                var target = classification.target();
                if (!textEmbeddingsListView.getItems().contains(target.item())
                    || !Objects.equals(target.item().getFeatureVectorLabel(), target.originalLabel())
                    || !Objects.equals(target.item().getFeatureVector().getData(), target.originalData())) {
                    changedDuringOperation++;
                    continue;
                }
                target.item().setFeatureVectorLabel(classification.landmarkLabel());
                applied++;
            }
            int skipped = excludedTargets + task.getSkipped() + changedDuringOperation;
            String message = "Text landmark similarity: " + applied + " classified, "
                + skipped + " skipped, " + excludedLandmarks + " landmarks excluded.";
            LOG.info(message);
            if (skipped > 0 || excludedLandmarks > 0 || applied == 0) notifyTerminalWarning(message, scene);
            else notifyTerminalSuccess(message, scene);
            finishTextSimilarityTask(task);
        });
        task.setOnFailed(e -> {
            if (activeTextSimilarityTask != task) return;
            LOG.error("Text landmark similarity computation failed", task.getException());
            notifyTerminalError("Text landmark similarity failed; existing labels were preserved.", scene);
            finishTextSimilarityTask(task);
        });
        task.setOnCancelled(e -> {
            if (activeTextSimilarityTask != task) return;
            notifyTerminalWarning("Text landmark similarity cancelled; existing labels were preserved.", scene);
            finishTextSimilarityTask(task);
        });
        Thread thread = new Thread(task, "Trinity Text Landmark Similarity Task");
        thread.setDaemon(true);
        thread.start();
    }

    private void finishTextSimilarityTask(RequestTextLandmarkSimilarityTask task) {
        if (activeTextSimilarityTask != task) return;
        activeTextSimilarityTask = null;
        textEmbeddingRequestIndicator.spin(false);
        textEmbeddingRequestIndicator.fadeBusy(true);
    }

    public void requestLandmarkSimilarityTask(
        List<EmbeddingsImageListItem> items, List<FeatureVector> landmarkFeatures) {
        Metric metric = Metric.getMetric(metricChoiceBox.getSelectionModel().getSelectedItem());
        RequestLandmarkSimilarityTask requestTask =
            new RequestLandmarkSimilarityTask(scene, imageEmbeddingRequestIndicator,
                items, landmarkFeatures, metric);
        Thread t = new Thread(requestTask, "Trinity Image Landmark Similarity Task");
        t.setDaemon(true);
        t.start();
    }

    public void requestCaptionsTask(List<EmbeddingsImageListItem> items) {
        RequestCaptionsTask requestTask = new RequestCaptionsTask(
            scene, imageEmbeddingRequestIndicator, requestNumber,
            currentChatModel, outstandingRequests, items);
        Thread t = new Thread(requestTask, "Trinity Image Captioning Request");
        t.setDaemon(true);
        t.start();
    }

    private void applyChatReasoningEffort(ChatCompletionsInput input) {
        // DTO omits null values; do not silently override unsupported model behavior.
        input.setReasoning_effort(chatReasoningEffort);
    }

    /**
     * Extract a semantic graph from the exact immutable text import snapshot.
     * This explicitly calls the currently configured Hyperdrive chat service;
     * simply importing text never initiates a language-model request.
     */
    private void extractSelectedKnowledgeGraph() {
        List<EmbeddingsTextListItem> selected =
            new ArrayList<>(textEmbeddingsListView.getSelectionModel().getSelectedItems());
        List<EmbeddingsTextListItem> candidates = selected.isEmpty()
            ? textEmbeddingsListView.getItems() : selected;
        Map<String, SourceDocumentSnapshot> available = new LinkedHashMap<>();
        for (EmbeddingsTextListItem item : candidates) {
            SourceDocumentSnapshot source = item.getSourceDocumentSnapshot();
            if (source != null) {
                String key = source.documentId() + ":" + source.documentRevision()
                    + ":" + new TreeMap<>(source.parameters());
                available.putIfAbsent(key, source);
            }
        }
        Pane overlay = App.getAppPathPaneStack();
        if (overlay == null) {
            notifyTerminalWarning("The Trinity floating pane desktop is unavailable", scene);
            return;
        }
        if (knowledgeExtractionPane == null) {
            knowledgeExtractionPane = new KnowledgeGraphExtractionPane(scene, overlay,
                new ArrayList<>(available.values()), currentChatModel, chatReasoningEffort,
                knowledgeExtractionConfig, this::startKnowledgeExtraction,
                () -> { if (knowledgeExtractionTask != null) knowledgeExtractionTask.cancel(true); },
                () -> {
                    if (lastExtractedKnowledgeGraph != null) {
                        scene.getRoot().fireEvent(new GraphEvent(
                            GraphEvent.NEW_GRAPHDIRECTED_COLLECTION, lastExtractedKnowledgeGraph));
                        scene.getRoot().fireEvent(new ApplicationEvent(ApplicationEvent.OPEN_CONTEXT_GRAPH));
                    }
                });
        } else if (knowledgeExtractionTask == null) {
            knowledgeExtractionPane.setAvailableSources(new ArrayList<>(available.values()),
                currentChatModel, chatReasoningEffort);
        }
        if (!overlay.getChildren().contains(knowledgeExtractionPane)) {
            overlay.getChildren().add(knowledgeExtractionPane);
            // PathPane dragging operates in translation coordinates. Keeping the
            // initial position in layoutX/layoutY can prevent dragging above or
            // to the left of the initial placement when drag bounds are applied.
            knowledgeExtractionPane.setTranslateX(Math.max(20, (overlay.getWidth() - 760) / 2));
            knowledgeExtractionPane.setTranslateY(Math.max(20, (overlay.getHeight() - 650) / 2));
        }
        knowledgeExtractionPane.toFront();
        knowledgeExtractionPane.show();
    }

    /** Invoked by the dedicated workspace after validating and snapshotting its controls. */
    private void startKnowledgeExtraction(KnowledgeGraphExtractionPane.RunRequest run) {
        if (knowledgeExtractionTask != null) {
            notifyTerminalWarning("A knowledge extraction is already running", scene);
            return;
        }
        // The Text tab shares the same circular progress indicator with other text tasks.
        if (textPreparationInProgress || activeTextSimilarityTask != null
                || (textEmbeddingManager != null && textEmbeddingManager.isBusy())
                || textEmbeddingRequestIndicator.inView()) {
            notifyTerminalWarning("Finish the current Hyperdrive text operation before extraction", scene);
            return;
        }
        final KnowledgeGraphExtractionConfig config = run.config();
        final SourceDocumentSnapshot selectedSource = run.source();
        final boolean diagnostic = run.diagnostic();
        final int requests = SourceSemanticExtractionEngine.remainingRequestCount(selectedSource, config, run.input());
        final String model = run.input() != null && requests == 0 && run.input().originalModel() != null
            ? run.input().originalModel() : currentChatModel;
        if (model == null || model.isBlank()) {
            notifyTerminalWarning("Select a Chat Model in Hyperdrive Services first", scene);
            return;
        }
        if (selectedSource.passages().isEmpty()) {
            notifyTerminalWarning("The source has no extractable passages", scene);
            return;
        }
        knowledgeExtractionConfig = config;
        final int activeTotalRequests = diagnostic ? 1 : requests;
        final long extractionTimeoutMillis = requestTimeoutMS;
        final int extractionMaxInFlight = maxInFlightBatches;
        final long extractionRequestDelay = requestDelay;
        final AtomicReference<SemanticExtractionProgress.Snapshot> latestRequestProgress = new AtomicReference<>();
        final var pendingCheckpoints = new java.util.concurrent.ConcurrentLinkedQueue<SemanticExtractionCheckpoint>();
        final Runnable deliverCheckpoints = () -> {
            SemanticExtractionCheckpoint checkpoint;
            while ((checkpoint = pendingCheckpoints.poll()) != null) {
                if (knowledgeExtractionPane != null) knowledgeExtractionPane.checkpointAvailable(checkpoint);
            }
        };
        // Freeze the choice for this extraction run; future GUI changes apply to new runs.
        final String extractionReasoningEffort = chatReasoningEffort;
        final AtomicReference<SourceSemanticExtractionEngine.Diagnostic> diagnosticOutcome =
            new AtomicReference<>();
        Task<SourceSemanticExtractionEngine.Result> task = new Task<>() {
            @Override protected SourceSemanticExtractionEngine.Result call() throws Exception {
                // Every local worker owns its own managed REST future. Cancellation of
                // the phase interrupts the workers and cancels all still-active futures.
                var outstanding = java.util.concurrent.ConcurrentHashMap.<CompletableFuture<ChatCompletionsOutput>>newKeySet();
                try {
                    final java.util.concurrent.atomic.AtomicInteger started =
                        new java.util.concurrent.atomic.AtomicInteger();
                    SourceSemanticExtractionEngine.Responder responder = prompt -> {
                        if (isCancelled() || Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                        int activeRequest = started.incrementAndGet();
                        var requestPlan = latestRequestProgress.get();
                        String requestDenominator = diagnostic ? "1" : requestPlan == null
                            ? "estimate:" + activeTotalRequests
                            : (requestPlan.totalPlanFinal() ? "" : "estimate:") + (requestPlan.totalPlanned() + requestPlan.retryAttempts());
                        long requestStartNanos = System.nanoTime();
                        String mode = diagnostic ? "diagnostic" : "full";
                        if (diagnostic) updateMessage("Diagnostic - 0/1 complete | 1 active | 0 queued (w1)");
                        // Temporary diagnostic logging: the console receives this even when
                        // application logging is configured to suppress INFO entries.
                        // Never log prompts, source text, credentials or service endpoints.
                        LOG.warn("Knowledge extraction REQUEST START mode={} request={}/{}, "
                                + "model={}, promptChars={}, timeoutMs={}, stream=false, "
                                + "maxTokensOverride=false, reasoningEffort={}",
                            mode, activeRequest, requestDenominator, model, prompt.length(),
                            extractionTimeoutMillis,
                            extractionReasoningEffort == null ? "omitted" : extractionReasoningEffort);
                        // The existing progress indicator reports active requests; avoid one
                        // terminal notification per concurrent request.
                        ChatCompletionsInput input = new ChatCompletionsInput();
                        input.setModel(model);
                        input.setReasoning_effort(extractionReasoningEffort);
                        // Do not override the selected model's completion-token budget or
                        // temperature. The backend applies its own configured defaults.
                        input.setStream(false);
                        ChatMessage userMessage = new ChatMessage();
                        userMessage.setRole("user");
                        Content content = new Content();
                        content.setTypeByEnum(Content.TYPE_ENUM.text);
                        content.setText(prompt);
                        userMessage.addContent(content);
                        input.getMessages().add(userMessage);
                        if (isCancelled() || Thread.currentThread().isInterrupted())
                            throw new java.util.concurrent.CancellationException();
                        CompletableFuture<ChatCompletionsOutput> future =
                            RestAccessLayer.requestManagedChatCompletion(input, extractionTimeoutMillis);
                        outstanding.add(future);
                        ChatCompletionsOutput output;
                        try {
                            // Poll on the worker thread, not the FX thread. The final
                            // timeout is unchanged; polling provides visible heartbeat.
                            long deadline = requestStartNanos
                                + TimeUnit.MILLISECONDS.toNanos(extractionTimeoutMillis + 5000L);
                            long nextHeartbeatMillis = 30000L;
                            while (true) {
                                if (isCancelled() || Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                                long remainingNanos = deadline - System.nanoTime();
                                if (remainingNanos <= 0) {
                                    throw new TimeoutException("Knowledge extraction response exceeded configured timeout");
                                }
                                try {
                                    output = future.get(Math.min(remainingNanos,
                                        TimeUnit.SECONDS.toNanos(15)), TimeUnit.NANOSECONDS);
                                    break;
                                } catch (TimeoutException waiting) {
                                    long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
                                        System.nanoTime() - requestStartNanos);
                                    if (diagnostic) updateMessage("Diagnostic - 0/1 complete | 1 active | 0 queued (w1) | "
                                        + (elapsedMillis / 1000) + "s");
                                    if (elapsedMillis >= nextHeartbeatMillis) {
                                        LOG.warn("Knowledge extraction REQUEST WAITING mode={} request={}/{}, "
                                                + "elapsedMs={}, timeoutMs={}",
                                            mode, activeRequest, requestDenominator,
                                            elapsedMillis, extractionTimeoutMillis);

                                        nextHeartbeatMillis += 30000L;
                                    }
                                }
                            }
                        } catch (Exception failure) {
                            future.cancel(true);
                            Throwable rootCause = failure;
                            while (rootCause.getCause() != null && rootCause.getCause() != rootCause) {
                                rootCause = rootCause.getCause();
                            }
                            LOG.warn("Knowledge extraction REQUEST FAILED mode={} request={}/{}, "
                                    + "elapsedMs={}, failureType={}, rootCauseType={}",
                                mode, activeRequest, requestDenominator,
                                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestStartNanos),
                                failure.getClass().getSimpleName(), rootCause.getClass().getSimpleName());
                            if (isCancelled() || failure instanceof InterruptedException
                                    || failure instanceof java.util.concurrent.CancellationException)
                                throw failure;
                            String detail = rootCause.getMessage();
                            if (detail == null || !detail.matches("Chat completion HTTP [0-9]{3}"))
                                detail = rootCause.getClass().getSimpleName();
                            throw new IllegalStateException("Chat extraction request failed: " + detail);
                        } finally {
                            outstanding.remove(future);
                            if (isCancelled() || Thread.currentThread().isInterrupted()) future.cancel(true);
                        }
                        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
                            System.nanoTime() - requestStartNanos);
                        LOG.warn("Knowledge extraction RESPONSE ENVELOPE mode={} request={}/{}, "
                                + "elapsedMs={}, choices={}",
                            mode, activeRequest, requestDenominator, elapsedMillis,
                            output == null || output.getChoices() == null ? 0 : output.getChoices().size());
                        if (output == null || output.getChoices() == null || output.getChoices().isEmpty()) {
                            throw new IllegalStateException("Chat model returned no extraction choices");
                        }
                        ChatCompletionChoice choice = output.getChoices().get(0);
                        String finishReason = choice.getFinish_reason();
                        Integer completionTokens = output.getUsage() == null ? null
                            : output.getUsage().getCompletion_tokens();
                        Integer promptTokens = output.getUsage() == null ? null
                            : output.getUsage().getPrompt_tokens();
                        Integer reasoningTokens = output.getUsage() == null
                            || output.getUsage().getCompletion_tokens_details() == null ? null
                            : output.getUsage().getCompletion_tokens_details().getReasoning_tokens();
                        String reasoning = choice.getMessage() == null ? null
                            : choice.getMessage().getReasoning_content();
                        String response = choice.getMessage() == null ? null
                            : choice.getMessage().getContent();
                        if (response == null || response.isBlank()) response = choice.getText();
                        int visibleChars = response == null ? 0 : response.length();
                        int reasoningChars = reasoning == null ? 0 : reasoning.length();
                        // Never log source text, the response body, credentials, or endpoints.
                        LOG.warn("Knowledge extraction MODEL RESULT mode={} request={}/{}, "
                                + "finishReason={}, promptTokens={}, completionTokens={}, "
                                + "reasoningTokens={}, visibleChars={}, reasoningChars={}, elapsedMs={}",
                            mode, activeRequest, requestDenominator, finishReason, promptTokens,
                            completionTokens, reasoningTokens, visibleChars, reasoningChars, elapsedMillis);
                        if ("length".equalsIgnoreCase(finishReason)) {
                            throw new SourceSemanticExtractionEngine.OutputTruncatedException(
                                "the model reported finish_reason=length"
                                + " (completionTokens=" + completionTokens
                                + ", reasoningTokens=" + reasoningTokens
                                + ", visibleChars=" + visibleChars
                                + ", reasoningChars=" + reasoningChars + ")");
                        }
                        if (finishReason != null && !finishReason.isBlank()
                                && !"stop".equalsIgnoreCase(finishReason)) {
                            throw new IllegalStateException("Chat extraction returned finish_reason="
                                + finishReason + " instead of a completed JSON response");
                        }
                        if (response == null || response.isBlank()) {
                            throw new IllegalStateException("Chat extraction response contains no visible text"
                                + " (finishReason=" + finishReason + ", completionTokens="
                                + completionTokens + ", reasoningTokens=" + reasoningTokens
                                + ", reasoningChars=" + reasoningChars + ")");
                        }
                        return response;
                    };
                    if (diagnostic) {
                        SourceSemanticExtractionEngine.Diagnostic outcome =
                            SourceSemanticExtractionEngine.diagnoseFirstWindow(
                                selectedSource, model, config, responder, this::isCancelled);
                        diagnosticOutcome.set(outcome);
                        updateProgress(1, 1);
                        updateMessage("Diagnostic JSON/evidence validation complete");
                        LOG.warn("Knowledge extraction DIAGNOSTIC VALIDATED window={}, sourceChars={}, "
                                + "acceptedEntities={}, acceptedRelations={}, rejectedRecords={}, whitespaceRecovered={}",
                            outcome.windowId(), outcome.sourceCharacters(), outcome.acceptedEntities(),
                            outcome.acceptedRelations(), outcome.rejectedRecords(), outcome.whitespaceRecovered());
                        return null; // Diagnostic mode must never publish a partial graph.
                    }
                    return SourceSemanticExtractionEngine.execute(selectedSource, model,
                        config, responder, this::isCancelled, counts -> {
                            LOG.warn("Knowledge extraction VALIDATED request={}/{}, entities={}, claims={}, rejected={}, whitespaceRecovered={}",
                                counts.completedRequests(),
                                latestRequestProgress.get() != null && latestRequestProgress.get().totalPlanFinal()
                                    ? Integer.toString(counts.totalRequests()) : "estimate:" + counts.totalRequests(),
                                counts.acceptedEntities(), counts.acceptedRelations(),
                                counts.rejectedRecords(), counts.whitespaceRecovered());

                            Platform.runLater(() -> {
                                if (knowledgeExtractionTask == this && knowledgeExtractionPane != null) {
                                    knowledgeExtractionPane.updateCounts(counts);
                                }
                            });
                        }, new SemanticLocalBatchExecutor(extractionMaxInFlight, extractionRequestDelay,
                            extractionTimeoutMillis), snapshot -> {
                            latestRequestProgress.set(snapshot);
                            // Task update methods coalesce background notifications on the FX thread.
                            updateProgress(snapshot.overallProgress(), 1.0);
                            updateMessage(snapshot.message());
                        }, run.input(), checkpoint -> {
                            pendingCheckpoints.add(checkpoint);
                            Platform.runLater(() -> {
                                if (knowledgeExtractionTask == this) deliverCheckpoints.run();
                            });
                        }, extractionReasoningEffort);
                } finally {
                    for (var active : outstanding) active.cancel(true);
                    outstanding.clear();
                }
            }
        };
        knowledgeExtractionTask = task;
        // The floating workspace and existing circular indicator observe the same Task.
        if (knowledgeExtractionPane != null) {
            knowledgeExtractionPane.beginRun(task, diagnostic, activeTotalRequests);
        }
        textEmbeddingRequestIndicator.setFadeTimeMS(250);
        textEmbeddingRequestIndicator.setPercentComplete(0.0);
        textEmbeddingRequestIndicator.setLabelLater(diagnostic
            ? "Diagnosing extraction" : "Extracting knowledge");
        textEmbeddingRequestIndicator.setTopLabelLater(diagnostic ? "Diagnostic - queued" : "Preparing extraction");
        textEmbeddingRequestIndicator.spin(true);
        if (!textEmbeddingRequestIndicator.inView()) textEmbeddingRequestIndicator.fadeBusy(false);
        task.progressProperty().addListener((obs, previous, progress) -> {
            if (knowledgeExtractionTask == task && progress != null && progress.doubleValue() >= 0) {
                textEmbeddingRequestIndicator.setPercentComplete(progress.doubleValue());
            }
        });
        task.messageProperty().addListener((obs, previous, message) -> {
            if (knowledgeExtractionTask == task && message != null) {
                textEmbeddingRequestIndicator.setTopLabelLater(message);
            }
        });
        task.setOnSucceeded(e -> {
            if (knowledgeExtractionTask != task) return;
            deliverCheckpoints.run();
            finishKnowledgeExtractionTask(task);
            if (diagnostic) {
                SourceSemanticExtractionEngine.Diagnostic outcome = diagnosticOutcome.get();
                if (outcome == null) {
                    if (knowledgeExtractionPane != null) {
                        knowledgeExtractionPane.executionFailed("Diagnostic returned no result");
                    }
                    notifyTerminalError("Knowledge extraction diagnostic returned no result", scene);
                    return;
                }
                if (knowledgeExtractionPane != null) knowledgeExtractionPane.diagnosticComplete(outcome);
                String summary = "Knowledge extraction diagnostic validated " + outcome.windowId()
                    + ": " + outcome.acceptedEntities() + " entities, "
                    + outcome.acceptedRelations() + " relationships, "
                    + outcome.rejectedRecords() + " rejected model records. "
                    + "Quotations are not text-matched. No graph published.";
                if (outcome.acceptedRelations() == 0) notifyTerminalWarning(summary, scene);
                else notifyTerminalSuccess(summary, scene);
                return;
            }
            SourceSemanticExtractionEngine.Result result = task.getValue();
            GraphDirectedCollection graph = result.graph();
            lastExtractedKnowledgeGraph = graph;
            if (knowledgeExtractionPane != null) knowledgeExtractionPane.extractionComplete(result);
            scene.getRoot().fireEvent(new GraphEvent(GraphEvent.NEW_GRAPHDIRECTED_COLLECTION, graph));
            scene.getRoot().fireEvent(new ApplicationEvent(ApplicationEvent.OPEN_CONTEXT_GRAPH));
            notifyTerminalSuccess("Extracted knowledge graph: " + graph.getNodes().size()
                + " entities, " + graph.getEdges().size() + " LLM-extracted claims, "
                + graph.getEvidenceRecords().size() + " reported evidence records; "
                + result.rejectedRecords() + " rejected model records. "
                + "Claims are UNREVIEWED. Select an edge and Inspect Claim Evidence.", scene);
        });
        task.setOnFailed(e -> {
            if (knowledgeExtractionTask != task) return;
            deliverCheckpoints.run();
            finishKnowledgeExtractionTask(task);
            Throwable failure = task.getException();
            // Jackson/REST exceptions can contain raw document/model text. Never log their stack/body here.
            LOG.error("Semantic extraction failed; type={}", failure == null ? "unknown" : failure.getClass().getSimpleName());
            String detail = safeKnowledgeFailure(failure);
            if (knowledgeExtractionPane != null) knowledgeExtractionPane.executionFailed(detail,
                latestRequestProgress.get());
            notifyTerminalError((diagnostic ? "Knowledge extraction diagnostic failed: "
                : "Knowledge extraction failed: ") + detail, scene);
        });
        task.setOnCancelled(e -> {
            if (knowledgeExtractionTask != task) return;
            deliverCheckpoints.run();
            finishKnowledgeExtractionTask(task);
            if (knowledgeExtractionPane != null) knowledgeExtractionPane.executionCancelled(latestRequestProgress.get());
            notifyTerminalWarning(diagnostic ? "Knowledge extraction diagnostic cancelled"
                : "Knowledge extraction cancelled", scene);
        });
        Thread worker = new Thread(task, "trinity-knowledge-extraction");
        worker.setDaemon(true);
        worker.start();
    }

    private static String safeKnowledgeFailure(Throwable failure) {
        if (failure == null) return "Unknown error";
        String message = failure.getMessage();
        if (message != null && (message.startsWith("Local window w")
                || message.startsWith("Knowledge extraction stopped at window ")
                || message.startsWith("Diagnostic window ")
                || message.startsWith("Document-wide relationship discovery failed in ")
                || message.startsWith("Semantic review failed in ")
                || message.startsWith("Semantic hierarchy enrichment failed in ")
                || message.startsWith("No canonical relationships were extracted.")
                || message.startsWith("Chat extraction request failed: ")))
            return message;
        return failure.getClass().getSimpleName();
    }

    /** Called on the FX thread by the Task lifecycle handlers. */
    private void finishKnowledgeExtractionTask(Task<SourceSemanticExtractionEngine.Result> task) {
        if (knowledgeExtractionTask != task) return;
        knowledgeExtractionTask = null;
        textEmbeddingRequestIndicator.spin(false);
        textEmbeddingRequestIndicator.fadeBusy(true);
    }

    public void loadTextTask(List<File> files) {
        if (knowledgeExtractionTask != null) {
            notifyTerminalWarning("Finish or cancel knowledge extraction before importing more text", scene);
            return;
        }
        if (files == null || files.isEmpty()) return;
        String jsonMode = jsonProcessingModeChoice == null ? "Disabled" : jsonProcessingModeChoice.getValue();
        if ("Schema-Mapped".equals(jsonMode)
                && (activeJsonProfile == null || !activeJsonProfile.hasEmbeddingFields())) {
            Alert alert = new Alert(Alert.AlertType.WARNING,
                "Configure a JSON extraction profile and select at least one embedding field before importing.", ButtonType.OK);
            alert.setTitle("Hyperdrive JSON Processing");
            alert.setHeaderText("JSON mapping is not configured");
            alert.getDialogPane().getStylesheets().add(
                StyleResourceProvider.getResource("dialogstyles.css").toExternalForm());
            alert.showAndWait();
            return;
        }
        TextChunkParser.Options previous = EmbeddingsTextListItem.parsingOptions();
        TextChunkParser.Options jobOptions = new TextChunkParser.Options(
            !"Disabled".equals(jsonMode), previous.csvExpansion(), previous.labelFromCsvColumn(),
            previous.csvLabelColumn(), previous.breakOnNewlines(), previous.chunkSize(),
            "Schema-Mapped".equals(jsonMode) ? activeJsonProfile.copy() : null);
        LoadTextTask loadTask = new LoadTextTask(scene, textEmbeddingRequestIndicator, files, jobOptions);
        loadTask.setOnFailed(event -> {
            LOG.error("Unable to import text files", loadTask.getException());
            textEmbeddingRequestIndicator.spin(false);
            textEmbeddingRequestIndicator.fadeBusy(true);
            notifyTerminalWarning("Text import failed: " + loadTask.getException().getMessage(), scene);
        });
        Thread t = new Thread(loadTask, "Trinity Batch Text File Load Task");
        t.setDaemon(true);
        t.start();
    }

    public void requestTextEmbeddingsTask() {
        if (knowledgeExtractionTask != null) {
            notifyTerminalWarning("Finish or cancel knowledge extraction before requesting text embeddings", scene);
            return;
        }
        if (textPreparationInProgress || textEmbeddingManager.isBusy()) {
            LOG.warn("Text embedding job already in progress");
            return;
        }
        List<EmbeddingsTextListItem> items = new ArrayList<>(
            textEmbeddingsListView.getSelectionModel().getSelectedItems());
        if (items.isEmpty()) return;
        textPreparationInProgress = true;
        int generation = textPreparationGeneration.incrementAndGet();
        textEmbeddingRequestIndicator.setPercentComplete(0);
        textEmbeddingRequestIndicator.setTopLabelLater("Preparing " + items.size() + " text chunks");
        textEmbeddingRequestIndicator.spin(true);
        if (!textEmbeddingRequestIndicator.inView()) textEmbeddingRequestIndicator.fadeBusy(false);
        RequestTextEmbeddingsTask requestTask = new RequestTextEmbeddingsTask(scene, items, ready -> {
            if (generation == textPreparationGeneration.get()) enqueueTextEmbeddings(ready);
        });
        requestTask.setOnFailed(event -> {
            if (generation == textPreparationGeneration.get()) {
                textPreparationInProgress = false;
                textEmbeddingRequestIndicator.spin(false);
                textEmbeddingRequestIndicator.fadeBusy(true);
                LOG.error("Failed preparing text embedding inputs", requestTask.getException());
            }
        });
        requestTask.setOnCancelled(event -> {
            if (generation == textPreparationGeneration.get()) {
                textPreparationInProgress = false;
                textEmbeddingRequestIndicator.spin(false);
                textEmbeddingRequestIndicator.fadeBusy(true);
            }
        });
        Thread t = new Thread(requestTask, "Trinity Embeddings Text Preparation");
        t.setDaemon(true);
        t.start();
    }

    public void loadImagesTask(List<File> files) {
        currentFeatureList.clear();
        imageFilesList.clear();
        LoadImagesTask loadTask = new LoadImagesTask(scene,
            imageEmbeddingRequestIndicator, renderIconsCheckBox.isSelected(), files);
        Thread t = new Thread(loadTask, "Trinity Batch Image Load Task");
        t.setDaemon(true);
        t.start();
    }

    public void requestEmbeddingsTask() {
        RequestEmbeddingsTask task = new RequestEmbeddingsTask(scene,
            imageEmbeddingRequestIndicator, requestNumber, currentEmbeddingsModel,
            outstandingRequests, imageEmbeddingsListView.getSelectionModel().getSelectedItems());
        Thread t = new Thread(task, "Trinity Embeddings Image Request");
        t.setDaemon(true);
        t.start();
    }
}

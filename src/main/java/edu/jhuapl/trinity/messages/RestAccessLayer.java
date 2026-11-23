package edu.jhuapl.trinity.messages;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import edu.jhuapl.trinity.data.messages.llm.ChatCaptionResponse;
import edu.jhuapl.trinity.data.messages.llm.ChatCompletionsInput;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageBatchInput;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageInput;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsImageOutput;
import edu.jhuapl.trinity.data.messages.llm.EmbeddingsTextBatchInput;
import edu.jhuapl.trinity.data.messages.llm.RestAccessLayerConfig;
import edu.jhuapl.trinity.javafx.events.CommandTerminalEvent;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * @author Sean Phillips
 */
public enum RestAccessLayer {
    INSTANCE;
    private static final Logger LOG = LoggerFactory.getLogger(RestAccessLayer.class);
    private static HttpClient httpClient;
    private static ObjectMapper objectMapper;
    //default local relative path obtained as a system property if running from JLink/Jpackage
    public static final String TRINITY_APP_DIR_PROPERTY = "trinity.app.dir";
    //default to local relative path if loading from a Jar/IDE
    public static String SERVICES_DEFAULT_PATH = "services" + File.separator;
    public static String SERVICES_DEFAULT_CONFIG = "defaultRestAccessLayer.json";
    public static RestAccessLayerConfig restAccessLayerconfig = null;
    public static final int DEFAULT_TIMEOUT_SECONDS = 60;
    public static final int SUCCESS_STATUS_CODE = 200;
    public static final String CONTENT_TYPE = "Content-Type";
    public static final String AUTHORIZATION = "Authorization";
    public static final String PORTKEY_API_KEY_HEADER = "x-portkey-api-key";
    public static final String JSON = "application/json";
    public static String currentEmbeddingsModel = null;
    public static String currentChatModel = null;

    static {
        //Load any defaults like services path from system properties
        //These are injected when running from JLink/JPackage type builds
        checkSystemProperties(); //should be called once to ensure we factor these in
        objectMapper = new ObjectMapper();
        objectMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        objectMapper.configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false);

        httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.ALWAYS)
            .connectTimeout(Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS))
            .build();
        try {
            restAccessLayerconfig = loadDefaultRestConfig();
        } catch (IOException ex) {
            LOG.error(null, ex);
            LOG.error("Error attempting to find and load REST Services Config: {}{}", SERVICES_DEFAULT_PATH, SERVICES_DEFAULT_CONFIG);
            restAccessLayerconfig = RestAccessLayerConfig.getDefault();
        }
        currentEmbeddingsModel = restAccessLayerconfig.getDefaultImageModel();
        currentChatModel = restAccessLayerconfig.getDefaultCaptionModel();
    }

    private static void checkSystemProperties() {
        //Check if we are running from JLink/JPackage scenario. If so use System property
        try {
            String servicesDir = System.getProperty(TRINITY_APP_DIR_PROPERTY);
            //if it is null then the property isn't there and we assume Jar/IDE
            if (null != servicesDir) {
                //We assume its JLink/JPackage and hope they put in a good directory
                SERVICES_DEFAULT_PATH = servicesDir;
                if (!SERVICES_DEFAULT_PATH.endsWith(File.separator))
                    SERVICES_DEFAULT_PATH = SERVICES_DEFAULT_PATH + File.separator;
            }
        } catch (Exception ex) {
            //We are running from Jar/IDE or something else went wrong, use local relative
            LOG.info(TRINITY_APP_DIR_PROPERTY + " not found as System Property." + System.lineSeparator()
                + "Using current path of " + SERVICES_DEFAULT_PATH);
        }
    }

    public static RestAccessLayerConfig loadDefaultRestConfig() throws IOException {
        if (!SERVICES_DEFAULT_PATH.endsWith(File.separator))
            SERVICES_DEFAULT_PATH = SERVICES_DEFAULT_PATH + File.separator;
        File defaultConfigFile = new File(SERVICES_DEFAULT_PATH + SERVICES_DEFAULT_CONFIG);
        if (!defaultConfigFile.exists() || !defaultConfigFile.canRead()) {
            return restAccessLayerconfig = RestAccessLayerConfig.getDefault();
        }
        String message = Files.readString(defaultConfigFile.toPath());
        RestAccessLayerConfig config = objectMapper.readValue(message, RestAccessLayerConfig.class);
        return restAccessLayerconfig = config;
    }

    /**
     * Persist the currently applied REST configuration into the selected services directory.
     * API credentials are stored in plaintext; saving is only performed on explicit user action.
     */
    public static void saveDefaultRestConfig() throws IOException {
        if (restAccessLayerconfig == null) {
            throw new IOException("REST service configuration is not initialized");
        }
        File configFile = new File(SERVICES_DEFAULT_PATH, SERVICES_DEFAULT_CONFIG);
        Files.writeString(configFile.toPath(),
            objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(restAccessLayerconfig));
    }

    /**
     * Managed batch request: returns one validated-deserializable response or an
     * exception to the caller, with no UI events emitted by the REST layer.
     * Callers decide whether the request is still active before applying results.
     */
    private static void sendManagedEmbeddings(Object input, long timeoutMillis,
                                              BiConsumer<EmbeddingsImageOutput, Exception> completion) {
        if (!checkRestServiceInitialized()) {
            completion.accept(null, new IllegalStateException("REST service is not initialized"));
            return;
        }
        try {
            String payload = objectMapper.writeValueAsString(input);
            HttpRequest request = makeHttpPostRequest(payload,
                restAccessLayerconfig.getImageEmbeddingsEndpoint(), timeoutMillis);
            httpClient.sendAsync(request, BodyHandlers.ofString())
                .whenComplete((response, failure) -> {
                    if (failure != null) {
                        completion.accept(null, toException(failure));
                    } else if (response.statusCode() != SUCCESS_STATUS_CODE) {
                        completion.accept(null, new IOException("Embedding HTTP " + response.statusCode()
                            + ": " + response.body()));
                    } else {
                        EmbeddingsImageOutput output;
                        try {
                            output = objectMapper.readValue(response.body(), EmbeddingsImageOutput.class);
                        } catch (Exception ex) {
                            completion.accept(null, ex);
                            return;
                        }
                        completion.accept(output, null);
                    }
                });
        } catch (Exception ex) {
            completion.accept(null, ex);
        }
    }

    private static Exception toException(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null
            ? error.getCause() : error;
        return cause instanceof Exception ex ? ex : new IOException(cause);
    }

    public static void requestManagedTextEmbeddings(EmbeddingsTextBatchInput input, long timeoutMillis,
                                                     BiConsumer<EmbeddingsImageOutput, Exception> completion) {
        sendManagedEmbeddings(input, timeoutMillis, completion);
    }

    public static void requestManagedImageEmbeddings(EmbeddingsImageBatchInput input, long timeoutMillis,
                                                      BiConsumer<EmbeddingsImageOutput, Exception> completion) {
        sendManagedEmbeddings(input, timeoutMillis, completion);
    }

    /**
     * Managed chat request for long-running document extraction. Unlike the
     * legacy UI callback request, this emits no FX events; the caller owns
     * progress, cancellation, errors and output parsing. No second HTTP client
     * or model-service configuration is introduced.
     */
    public static CompletableFuture<edu.jhuapl.trinity.data.messages.llm.ChatCompletionsOutput>
            requestManagedChatCompletion(ChatCompletionsInput input, long timeoutMillis) {
        if (restAccessLayerconfig == null || restAccessLayerconfig.getBaseRestURL() == null
                || restAccessLayerconfig.getChatCompletionEndpoint() == null
                || restAccessLayerconfig.getChatCompletionEndpoint().isBlank()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "Chat completion REST endpoint is not configured"));
        }
        try {
            String payload = objectMapper.writeValueAsString(input);
            HttpRequest request = makeHttpPostRequest(payload,
                restAccessLayerconfig.getChatCompletionEndpoint(), timeoutMillis);
            CompletableFuture<HttpResponse<String>> http = httpClient.sendAsync(request, BodyHandlers.ofString());
            CompletableFuture<edu.jhuapl.trinity.data.messages.llm.ChatCompletionsOutput> result =
                http.thenApply(resp -> {
                    if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                        // Avoid logging/repeating a model response that might contain source text.
                        throw new CompletionException(new IOException(
                            "Chat completion HTTP " + resp.statusCode()));
                    }
                    try {
                        return objectMapper.readValue(resp.body(),
                            edu.jhuapl.trinity.data.messages.llm.ChatCompletionsOutput.class);
                    } catch (IOException ex) {
                        throw new CompletionException(ex);
                    }
                });
            result.whenComplete((value, error) -> {
                if (result.isCancelled()) http.cancel(true);
            });
            return result;
        } catch (Exception ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }

    //Text and Image REST calls
    public static void requestQueryTextEmbeddings(EmbeddingsImageInput input,
                                                  Scene scene, List<Integer> inputIDs, int requestNumber) throws JsonProcessingException {
        if (restServiceFailed(scene)) return;
        String inputJSON = objectMapper.writeValueAsString(input);
        //@DEBUG SMP
        //System.out.println(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(input));
        HttpRequest request = makeHttpPostRequest(inputJSON, restAccessLayerconfig.getImageEmbeddingsEndpoint());
        httpClient.sendAsync(request, BodyHandlers.ofString())
            .thenAcceptAsync(resp -> {
                if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                    Platform.runLater(() -> new EmbeddingsTextQueryCallback(scene, inputIDs, requestNumber).onFailure());
                } else {
                    new EmbeddingsTextQueryCallback(scene, inputIDs, requestNumber).processResponse(resp.body());
                }
            }).exceptionally(ex -> {
                LOG.error("Asynchronous REST request failed", ex);
                Platform.runLater(() -> new EmbeddingsTextQueryCallback(scene, inputIDs, requestNumber).onFailure());
                return null;
            });
    }

    public static void requestTextEmbeddings(EmbeddingsImageInput input,
                                             Scene scene, List<Integer> inputIDs, int requestNumber) throws JsonProcessingException {
        if (restServiceFailed(scene)) return;
        String inputJSON = objectMapper.writeValueAsString(input);
        HttpRequest request = makeHttpPostRequest(inputJSON, restAccessLayerconfig.getImageEmbeddingsEndpoint());
        httpClient.sendAsync(request, BodyHandlers.ofString())
            .thenAcceptAsync(resp -> {
                if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                    Platform.runLater(() -> new EmbeddingsTextCallback(scene, inputIDs, requestNumber).onFailure());
                } else {
                    new EmbeddingsTextCallback(scene, inputIDs, requestNumber).processResponse(resp.body());
                }
            }).exceptionally(ex -> {
                LOG.error("Asynchronous REST request failed", ex);
                Platform.runLater(() -> new EmbeddingsTextCallback(scene, inputIDs, requestNumber).onFailure());
                return null;
            });
    }

    public static void requestLandmarkTextEmbeddings(EmbeddingsImageInput input,
                                                     Scene scene, List<Integer> inputIDs, int requestNumber) throws JsonProcessingException {
        if (restServiceFailed(scene)) {
            new EmbeddingsTextLandmarkCallback(scene, inputIDs, requestNumber).onFailure();
            return;
        }
        String inputJSON = objectMapper.writeValueAsString(input);
        HttpRequest request = makeHttpPostRequest(inputJSON, restAccessLayerconfig.getImageEmbeddingsEndpoint());
        httpClient.sendAsync(request, BodyHandlers.ofString())
            .thenAcceptAsync(resp -> {
                if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                    Platform.runLater(() -> new EmbeddingsTextLandmarkCallback(scene, inputIDs, requestNumber).onFailure());
                } else {
                    new EmbeddingsTextLandmarkCallback(scene, inputIDs, requestNumber).processResponse(resp.body());
                }
            }).exceptionally(ex -> {
                LOG.error("Asynchronous REST request failed", ex);
                Platform.runLater(() -> new EmbeddingsTextLandmarkCallback(scene, inputIDs, requestNumber).onFailure());
                return null;
            });
    }

    public static void requestImageEmbeddings(EmbeddingsImageBatchInput input,
                                              Scene scene, List<Integer> inputIDs, int requestNumber) throws JsonProcessingException {
        if (restServiceFailed(scene)) return;
        String inputJSON = objectMapper.writeValueAsString(input);
        HttpRequest request = makeHttpPostRequest(inputJSON, restAccessLayerconfig.getImageEmbeddingsEndpoint());
        httpClient.sendAsync(request, BodyHandlers.ofString())
            .thenAcceptAsync(resp -> {
                if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                    String errorBody = resp.body();
                    LOG.error(
                        "Image Embeddings Test failed. Model: {}, HTTP Status: {}, Response: {}",
                        input.getModel(),
                        resp.statusCode(),
                        errorBody == null ? "<empty>" :
                            errorBody.substring(0, Math.min(errorBody.length(), 4096))
                    );
                    Platform.runLater(() -> new EmbeddingsImageCallback(scene, inputIDs, requestNumber).onFailure());
                } else {
                    new EmbeddingsImageCallback(scene, inputIDs, requestNumber).processResponse(resp.body());
                }
            }).exceptionally(ex -> {
                LOG.error("Asynchronous REST request failed", ex);
                Platform.runLater(() -> new EmbeddingsImageCallback(scene, inputIDs, requestNumber).onFailure());
                return null;
            });
    }

    public static void requestLandmarkImageEmbeddings(EmbeddingsImageBatchInput input,
                                                      Scene scene, List<Integer> inputIDs, int requestNumber) throws JsonProcessingException {
        if (restServiceFailed(scene)) return;
        String inputJSON = objectMapper.writeValueAsString(input);
        HttpRequest request = makeHttpPostRequest(inputJSON, restAccessLayerconfig.getImageEmbeddingsEndpoint());
        httpClient.sendAsync(request, BodyHandlers.ofString())
            .thenAcceptAsync(resp -> {
                if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                    Platform.runLater(() -> new EmbeddingsImageLandmarkCallback(scene, inputIDs, requestNumber).onFailure());
                } else {
                    new EmbeddingsImageLandmarkCallback(scene, inputIDs, requestNumber).processResponse(resp.body());
                }
            }).exceptionally(ex -> {
                LOG.error("Asynchronous REST request failed", ex);
                Platform.runLater(() -> new EmbeddingsImageLandmarkCallback(scene, inputIDs, requestNumber).onFailure());
                return null;
            });
    }

    public static void requestChatCompletion(ChatCompletionsInput input, Scene scene, int inputIDs, int requestNumber) throws JsonProcessingException {
        if (restServiceFailed(scene)) return;
        String inputJSON = objectMapper.writeValueAsString(input);
        HttpRequest request = makeHttpPostRequest(inputJSON, restAccessLayerconfig.getChatCompletionEndpoint());
        httpClient.sendAsync(request, BodyHandlers.ofString())
            .thenAcceptAsync(resp -> {
                if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                    Platform.runLater(() -> new ChatCompletionCallback(scene, inputIDs, requestNumber).onFailure());
                } else {
                    new ChatCompletionCallback(scene, inputIDs, requestNumber).processResponse(resp.body());
                }
            }).exceptionally(ex -> {
                LOG.error("Asynchronous REST request failed", ex);
                Platform.runLater(() -> new ChatCompletionCallback(scene, inputIDs, requestNumber).onFailure());
                return null;
            });
    }

    //Utilities
    public static void requestChatModels(Scene scene) {
        HttpRequest request = authenticatedRequestBuilder(
            restAccessLayerconfig.getChatModelsEndpoint(), TimeUnit.SECONDS.toMillis(DEFAULT_TIMEOUT_SECONDS))
            .GET()
            .build();
        httpClient.sendAsync(request, BodyHandlers.ofString())
            .thenAcceptAsync(resp -> {
                if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                    LOG.warn("Chat model discovery HTTP {}", resp.statusCode());
                    Platform.runLater(() -> new ChatModelsAliveCallback(scene).onFailure());
                } else {
                    new ChatModelsAliveCallback(scene).processResponse(resp.body());
                }
            }).exceptionally(ex -> {
                LOG.warn("Chat model discovery request failed", ex);
                Platform.runLater(() -> new ChatModelsAliveCallback(scene).onFailure());
                return null;
            });
    }

    public static void requestRestIsAlive(Scene scene) {
        HttpRequest request = authenticatedRequestBuilder(
            restAccessLayerconfig.getIsAliveEndpoint(), TimeUnit.SECONDS.toMillis(DEFAULT_TIMEOUT_SECONDS))
            .GET()
            .build();
        httpClient.sendAsync(request, BodyHandlers.ofString())
            .thenAcceptAsync(resp -> {
                if (resp.statusCode() != SUCCESS_STATUS_CODE) {
                    LOG.warn("Embeddings model discovery HTTP {}", resp.statusCode());
                    new IsAliveCallback(scene).onFailure();
                } else {
                    new IsAliveCallback(scene).processResponse(resp.body());
                }
            }).exceptionally(ex -> {
                LOG.warn("Embeddings model discovery request failed", ex);
                new IsAliveCallback(scene).onFailure();
                return null;
            });
    }

    private static HttpRequest makeHttpPostRequest(String payload, String endPoint) {
        return makeHttpPostRequest(payload, endPoint, TimeUnit.SECONDS.toMillis(DEFAULT_TIMEOUT_SECONDS));
    }

    private static HttpRequest makeHttpPostRequest(String payload, String endPoint, long timeoutMillis) {
        return authenticatedRequestBuilder(endPoint, timeoutMillis)
            .POST(BodyPublishers.ofString(payload))
            .build();
    }

    /** Shared by GET model discovery and POST inference/embedding requests. */
    static HttpRequest.Builder authenticatedRequestBuilder(String endPoint, long timeoutMillis) {
        RestAccessLayerConfig config = restAccessLayerconfig;
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(config.getBaseRestURL() + endPoint))
            .timeout(Duration.ofMillis(Math.max(1, timeoutMillis)))
            .header(CONTENT_TYPE, JSON);
        if (config.getApiKey() != null && !config.getApiKey().isBlank()) {
            builder.header(AUTHORIZATION, "Bearer " + config.getApiKey().strip());
        }
        if (config.getPortkey() != null && !config.getPortkey().isBlank()) {
            builder.header(PORTKEY_API_KEY_HEADER, config.getPortkey().strip());
        }
        return builder;
    }

    private static boolean restServiceFailed(Scene scene) {
        if (!checkRestServiceInitialized()) {
            notifyTerminalError(
                "REST Request Error: Current REST URL or End Point not initialized properly.",
                scene
            );
            return true;
        }
        return false;
    }

    private static void notifyTerminalError(String message, Scene scene) {
        Platform.runLater(() -> {
            CommandTerminalEvent cte = new CommandTerminalEvent(
                message, new Font("Consolas", 20), Color.RED);
            scene.getRoot().fireEvent(cte);
        });
    }

    private static boolean checkRestServiceInitialized() {
        return null != restAccessLayerconfig && null != restAccessLayerconfig.getBaseRestURL()
            && null != restAccessLayerconfig.getImageEmbeddingsEndpoint();
    }

    public static Function<String, ChatCaptionResponse> stringToChatCaptionResponse = rawText -> {
        ChatCaptionResponse response = null;
        //attempts to naively extract out a json object based on enclosing brackets
        int startIndex = rawText.indexOf("{");
        int endIndex = rawText.lastIndexOf("}");
        if (startIndex >= 0 && endIndex > startIndex) {
            try {
                response = objectMapper.readValue(
                    rawText.substring(startIndex, endIndex + 1), ChatCaptionResponse.class);
            } catch (JsonProcessingException ex) {
                LOG.error(null, ex);
            }
        }
        return response;
    };

}

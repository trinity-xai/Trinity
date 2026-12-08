package edu.jhuapl.trinity.data.messages.llm;

import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.InputStream;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

/**
 * @author Sean Phillips
 */

public enum Prompts {
    INSTANCE;
    private static final Logger LOG = LoggerFactory.getLogger(Prompts.class);
    //default local relative path obtained as a system property if running from JLink/Jpackage
    public static final String TRINITY_APP_DIR_PROPERTY = "trinity.app.dir";
    //default to local relative path if loading from a Jar/IDE
    public static String PROMPTS_DEFAULT_PATH = "services" + File.separator;
    public static final String CAPTION_PROMPT_FILENAME = "captionPrompt.txt";
    public static final String AUTOCHOOSE_CAPTION_FILENAME = "autochooseCaptionPrompt.txt";
    public static final String AUTOCHOOSE_VARIABLE = "\\$CAPTION_CHOICES";
    public static final String KNOWLEDGE_GRAPH_PROMPT_FILENAME = "knowledgeGraphExtractionPrompt.txt";
    public static final String KNOWLEDGE_GRAPH_RECOVERY_PROMPT_FILENAME = "knowledgeGraphExtractionRecoveryPrompt.txt";
    public static final String KNOWLEDGE_GRAPH_IDENTITY_PROMPT_FILENAME = "knowledgeGraphIdentityPrompt.txt";
    public static final String KNOWLEDGE_GRAPH_LINKING_PROMPT_FILENAME = "knowledgeGraphLinkingPrompt.txt";
    public static final String KNOWLEDGE_GRAPH_REVIEW_PROMPT_FILENAME = "knowledgeGraphReviewPrompt.txt";
    public static final String KNOWLEDGE_GRAPH_REVIEW_CONTRACT_FILENAME = "knowledgeGraphReviewContract.txt";
    public static final String KNOWLEDGE_GRAPH_ENRICHMENT_PROMPT_FILENAME = "knowledgeGraphEnrichmentPrompt.txt";
    private static final String KNOWLEDGE_GRAPH_RESOURCE_ROOT = "/edu/jhuapl/trinity/prompts/";
    public static final String DEFAULT_CAPTION_PROMPT_TEXT =
        """
            Generate a text caption for this image. The caption you generate should be in the English language. The caption should be a noun limited to a single word.
            Write your response as formatted json data. The formatted json response should have a field for "caption" which is where you put the word you are generating to describe the image.
            The formatted json response should have an "explanation" field and "description" field.
            The field called "explanation" is a single String type value where you provide any explanation of why you think the one word caption is appropriate. Please limit the "explanation" String value to four sentences or less.
            The field called "description" is a single String type value where you provide text to describe details of what you see in the image. Please limit the "description" String value to four sentences or less.
            """;

    public static final String DEFAULT_AUTOCHOOSECAPTION_PROMPT_TEXT =
        """
            Generate a text caption for this image. The caption you generate should be in the English language. The caption should be a noun limited to a single word. You must choose your caption from the following list of comma separated words: $CAPTION_CHOICES
            Write your response as formatted json data. The formatted json response should have a field for "caption" which is where you put the word you are generating to describe the image.
            The formatted json response should have an "explanation" field and "description" field.
            The field called "explanation" is a single String type value where you provide an explanation of why you chose the one word caption from the list of words provided above. Please limit the "explanation" String value to four sentences or less.
            The field called "description" is a single String type value where you provide text to describe details of what you see in the image. Please limit the "description" String value to four sentences or less.
            """;

    static {
        //Load any defaults like services path from system properties
        //These are injected when running from JLink/JPackage type builds
        checkSystemProperties(); //should be called once to ensure we factor these in
    }

    private static void checkSystemProperties() {
        //Check if we are running from JLink/JPackage scenario. If so use System property
        try {
            String servicesDir = System.getProperty(TRINITY_APP_DIR_PROPERTY);
            //if it is null then the property isn't there and we assume Jar/IDE
            if (null != servicesDir) {
                //We assume its JLink/JPackage and hope they put in a good directory
                PROMPTS_DEFAULT_PATH = servicesDir;
                if (!PROMPTS_DEFAULT_PATH.endsWith(File.separator))
                    PROMPTS_DEFAULT_PATH = PROMPTS_DEFAULT_PATH + File.separator;
            }
        } catch (Exception ex) {
            //We are running from Jar/IDE or something else went wrong, use local relative
            LOG.info("While initializing PROMPTS directory location, " + TRINITY_APP_DIR_PROPERTY
                + " not found as System Property." + System.lineSeparator()
                + "Using current path of " + PROMPTS_DEFAULT_PATH);
        }
    }

    public static String loadDefaultCaptionPrompt() throws IOException {
        if (!PROMPTS_DEFAULT_PATH.endsWith(File.separator))
            PROMPTS_DEFAULT_PATH = PROMPTS_DEFAULT_PATH + File.separator;
        File file = new File(PROMPTS_DEFAULT_PATH + CAPTION_PROMPT_FILENAME);
        if (!file.exists() || !file.canRead()) {
            return DEFAULT_CAPTION_PROMPT_TEXT;
        }
        String message = Files.readString(file.toPath());
        return message;
    }

    public static String loadAutochooseCaptionPrompt() throws IOException {
        if (!PROMPTS_DEFAULT_PATH.endsWith(File.separator))
            PROMPTS_DEFAULT_PATH = PROMPTS_DEFAULT_PATH + File.separator;
        File file = new File(PROMPTS_DEFAULT_PATH + AUTOCHOOSE_CAPTION_FILENAME);
        if (!file.exists() || !file.canRead()) {
            return DEFAULT_AUTOCHOOSECAPTION_PROMPT_TEXT;
        }
        String message = Files.readString(file.toPath());
        return message;
    }

    /**
     * Reload from the editable services directory for EACH extraction request.
     * When no external file is installed, use the bundled text resource (never
     * a hardcoded Java prompt). Editing an external file affects the next call.
     */
    public static String loadKnowledgeGraphExtractionPrompt(boolean recovery) throws IOException {
        String filename = recovery ? KNOWLEDGE_GRAPH_RECOVERY_PROMPT_FILENAME
            : KNOWLEDGE_GRAPH_PROMPT_FILENAME;
        Path externalFile = Path.of(PROMPTS_DEFAULT_PATH).resolve(filename);
        if (Files.exists(externalFile)) {
            return Files.readString(externalFile, StandardCharsets.UTF_8);
        }
        try (InputStream bundled = Prompts.class.getResourceAsStream(
                KNOWLEDGE_GRAPH_RESOURCE_ROOT + filename)) {
            if (bundled == null) {
                throw new FileNotFoundException("Missing knowledge graph extraction prompt: "
                    + externalFile + " (no bundled fallback resource)");
            }
            return new String(bundled.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Editable document-wide prompts, loaded for every new request as with local extraction. */
    public static String loadKnowledgeGraphIdentityPrompt() throws IOException {
        return loadKnowledgeGraphStagePrompt(KNOWLEDGE_GRAPH_IDENTITY_PROMPT_FILENAME);
    }

    public static String loadKnowledgeGraphLateIdentityPrompt() throws IOException {
        return loadKnowledgeGraphStagePrompt("knowledgeGraphLateIdentityPrompt.txt");
    }

    public static String insertKnowledgeGraphLateIdentityVariables(String template, String pairsJson) {
        if (template == null || !template.contains("$CANDIDATE_PAIRS_JSON")) {
            throw new IllegalArgumentException("Late identity prompt must contain $CANDIDATE_PAIRS_JSON");
        }
        return template.replace("$CANDIDATE_PAIRS_JSON", java.util.Objects.requireNonNull(pairsJson));
    }

    public static String loadKnowledgeGraphLinkingPrompt() throws IOException {
        return loadKnowledgeGraphStagePrompt(KNOWLEDGE_GRAPH_LINKING_PROMPT_FILENAME);
    }

    public static String loadKnowledgeGraphReviewPrompt() throws IOException {
        // Keep the supplemental wire-contract instructions separate from the editable
        // review task template so existing services overrides still receive the contract.
        return loadKnowledgeGraphStagePrompt(KNOWLEDGE_GRAPH_REVIEW_CONTRACT_FILENAME)
            + System.lineSeparator() + loadKnowledgeGraphStagePrompt(KNOWLEDGE_GRAPH_REVIEW_PROMPT_FILENAME);
    }

    public static String loadKnowledgeGraphEnrichmentPrompt() throws IOException {
        return loadKnowledgeGraphStagePrompt(KNOWLEDGE_GRAPH_ENRICHMENT_PROMPT_FILENAME);
    }

    public static String loadKnowledgeGraphContextContract() throws IOException {
        return loadKnowledgeGraphStagePrompt("knowledgeGraphContextContract.txt");
    }

    public static String loadKnowledgeGraphLocatorContract() throws IOException {
        return loadKnowledgeGraphStagePrompt("knowledgeGraphLocatorContract.txt");
    }

    private static String loadKnowledgeGraphStagePrompt(String filename) throws IOException {
        Path externalFile = Path.of(PROMPTS_DEFAULT_PATH).resolve(filename);
        if (Files.exists(externalFile)) {
            return Files.readString(externalFile, StandardCharsets.UTF_8);
        }
        try (InputStream bundled = Prompts.class.getResourceAsStream(
                KNOWLEDGE_GRAPH_RESOURCE_ROOT + filename)) {
            if (bundled == null) {
                throw new FileNotFoundException("Missing knowledge graph prompt: " + filename);
            }
            return new String(bundled.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Payloads are substituted last; embedded source text is never treated as a prompt variable. */
    public static String insertKnowledgeGraphIdentityVariables(String template, String mentionsJson) {
        if (template == null || !template.contains("$MENTIONS_JSON")) {
            throw new IllegalArgumentException("Identity prompt must contain $MENTIONS_JSON");
        }
        return template.replace("$MENTIONS_JSON", java.util.Objects.requireNonNull(mentionsJson));
    }

    public static String insertKnowledgeGraphLinkingVariables(String template,
            String entityCatalogJson, String existingClaimsJson, String sourceWindowsJson,
            int maxRelations) {
        if (template == null || !template.contains("$ENTITY_CATALOG_JSON")
                || !template.contains("$EXISTING_CLAIMS_JSON")
                || !template.contains("$SOURCE_WINDOWS_JSON")) {
            throw new IllegalArgumentException("Linking prompt is missing required placeholders");
        }
        return withCanonicalPredicates(template)
            .replace("$MAX_RELATIONS", Integer.toString(maxRelations))
            .replace("$ENTITY_CATALOG_JSON", java.util.Objects.requireNonNull(entityCatalogJson))
            .replace("$EXISTING_CLAIMS_JSON", java.util.Objects.requireNonNull(existingClaimsJson))
            .replace("$SOURCE_WINDOWS_JSON", java.util.Objects.requireNonNull(sourceWindowsJson));
    }

    /** Review and enrichment use fixed, validated templates and already-known source context. */
    public static String insertKnowledgeGraphReviewVariables(String template,
            String claimsJson, String sourceWindowsJson, int maxActions) {
        if (template == null || !template.contains("$CLAIMS_JSON")
                || !template.contains("$SOURCE_WINDOWS_JSON")) {
            throw new IllegalArgumentException("Review prompt missing required placeholders");
        }
        return withCanonicalPredicates(template)
            .replace("$MAX_ACTIONS", Integer.toString(maxActions))
            .replace("$CLAIMS_JSON", java.util.Objects.requireNonNull(claimsJson))
            .replace("$SOURCE_WINDOWS_JSON", java.util.Objects.requireNonNull(sourceWindowsJson));
    }

    public static String insertKnowledgeGraphEnrichmentVariables(String template,
            String catalogJson, String claimsJson, String sourceWindowsJson,
            int maxEntities, int maxRelations) {
        if (template == null || !template.contains("$ENTITY_CATALOG_JSON")
                || !template.contains("$EXISTING_CLAIMS_JSON")
                || !template.contains("$SOURCE_WINDOWS_JSON")) {
            throw new IllegalArgumentException("Enrichment prompt missing required placeholders");
        }
        return withCanonicalPredicates(template)
            .replace("$MAX_ENTITIES", Integer.toString(maxEntities))
            .replace("$MAX_RELATIONS", Integer.toString(maxRelations))
            .replace("$ENTITY_CATALOG_JSON", java.util.Objects.requireNonNull(catalogJson))
            .replace("$EXISTING_CLAIMS_JSON", java.util.Objects.requireNonNull(claimsJson))
            .replace("$SOURCE_WINDOWS_JSON", java.util.Objects.requireNonNull(sourceWindowsJson));
    }

    /** Insert literal values; never use replaceAll with untrusted source text. */
    public static String insertKnowledgeGraphVariables(String template, String sourceWindowsJson,
            int maxEntities, int maxRelations) {
        if (template == null || !template.contains("$SOURCE_WINDOWS_JSON")) {
            throw new IllegalArgumentException(
                "Knowledge graph prompt must include the $SOURCE_WINDOWS_JSON placeholder");
        }
        if (sourceWindowsJson == null) {
            throw new IllegalArgumentException("Source window JSON is required");
        }
        // Apply metadata placeholders first; insert source JSON LAST so text
        // inside the imported document is never interpreted as a variable.
        return withCanonicalPredicates(template)
            .replace("$MAX_ENTITIES", Integer.toString(maxEntities))
            .replace("$MAX_RELATIONS", Integer.toString(maxRelations))
            .replace("$ENTITY_KINDS", "PERSON, ORGANIZATION, SYSTEM, PLACE, "
                + "CONCEPT, EVENT, CLASS, TECHNIQUE, OTHER")
            .replace("$SOURCE_WINDOWS_JSON", sourceWindowsJson);
    }


    /**
     * Provide the fixed catalog even if an older editable services prompt lacks
     * the new placeholder. Source JSON is always inserted after this expansion.
     * The extraction parser independently rejects disallowed predicate strings.
     */
    private static String withCanonicalPredicates(String template) {
        String catalog = GraphSemanticCatalog.extractionCatalogInstructions();
        return template.contains("$PREDICATE_CATALOG")
            ? template.replace("$PREDICATE_CATALOG", catalog)
            : catalog + System.lineSeparator() + template;
    }

    public static String insertAutochooseChoices(String captionPrompt, List<String> choices) {
        StringBuilder choicesCSV = new StringBuilder();
        for (int i = 0; i < choices.size(); i++) {
            choicesCSV.append(choices.get(i));
            if (i < choices.size() - 1)
                choicesCSV.append(", ");
            else
                choicesCSV.append(" ");
        }
        return captionPrompt.replaceAll(AUTOCHOOSE_VARIABLE, choicesCSV.toString());
    }
}

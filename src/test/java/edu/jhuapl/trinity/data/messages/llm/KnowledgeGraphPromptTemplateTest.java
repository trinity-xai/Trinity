package edu.jhuapl.trinity.data.messages.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Offline local-file template checks. No network or service access. */
class KnowledgeGraphPromptTemplateTest {
    @TempDir Path directory;

    @Test void editsToExternalPromptAreLoadedOnNextRequest() throws Exception {
        String previous = Prompts.PROMPTS_DEFAULT_PATH;
        try {
            Prompts.PROMPTS_DEFAULT_PATH = directory.toString();
            Path file = directory.resolve(Prompts.KNOWLEDGE_GRAPH_PROMPT_FILENAME);
            Files.writeString(file, "First $MAX_RELATIONS claims. $SOURCE_WINDOWS_JSON");
            String first = Prompts.insertKnowledgeGraphVariables(
                Prompts.loadKnowledgeGraphExtractionPrompt(false),
                "[{\"windowId\":\"w1\",\"text\":\"$literal\"}]", 8, 6);
            assertTrue(first.contains("First 6 claims."));
            assertTrue(first.contains("$literal"));
            Files.writeString(file, "Revised $MAX_RELATIONS claims. $SOURCE_WINDOWS_JSON");
            String second = Prompts.insertKnowledgeGraphVariables(
                Prompts.loadKnowledgeGraphExtractionPrompt(false), "[]", 8, 3);
            assertTrue(second.contains("Revised 3 claims. []"));
            assertFalse(second.contains("First"));
        } finally {
            Prompts.PROMPTS_DEFAULT_PATH = previous;
        }
    }

    @Test void recoveryUsesDifferentExternalTemplateAndRejectsMissingSourceVariable() throws Exception {
        String previous = Prompts.PROMPTS_DEFAULT_PATH;
        try {
            Prompts.PROMPTS_DEFAULT_PATH = directory.toString();
            Files.writeString(directory.resolve(Prompts.KNOWLEDGE_GRAPH_RECOVERY_PROMPT_FILENAME),
                "Recovery $MAX_RELATIONS $ENTITY_KINDS $SOURCE_WINDOWS_JSON");
            String rendered = Prompts.insertKnowledgeGraphVariables(
                Prompts.loadKnowledgeGraphExtractionPrompt(true), "[]", 0, 3);
            assertTrue(rendered.contains("Recovery 3 PERSON, ORGANIZATION"));
            assertTrue(rendered.endsWith("[]"));
            assertThrows(IllegalArgumentException.class, () ->
                Prompts.insertKnowledgeGraphVariables("No source variable", "[]", 1, 1));
        } finally {
            Prompts.PROMPTS_DEFAULT_PATH = previous;
        }
    }
}

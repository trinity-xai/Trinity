package edu.jhuapl.trinity.data.messages.llm;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.BeanDeserializerModifier;
import com.fasterxml.jackson.databind.deser.std.DelegatingDeserializer;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;

import java.io.IOException;
import java.util.Set;

/**
 * Jackson binding for semantic LLM responses only. Missing or incompatible
 * optional values are not transport failures. Semantic decisions belong to
 * the extraction engine, not to this mapper. The mapper is fully configured
 * before use and can be shared across concurrent extraction windows.
 */
public final class SemanticResponseJackson {
    private SemanticResponseJackson() { }

    private static final Set<Class<?>> RECORD_TYPES = Set.of(
        SourceSemanticExtractionResponse.Entity.class,
        SourceSemanticExtractionResponse.Relation.class,
        SourceSemanticIdentityResponse.Alias.class,
        SourceSemanticLateIdentityResponse.Action.class,
        SourceSemanticReviewResponse.Action.class);

    public static ObjectMapper createMapper() {
        SimpleModule module = new SimpleModule("TrinitySemanticResponse");
        module.addDeserializer(String.class, new NullableTextDeserializer());
        module.setDeserializerModifier(new BeanDeserializerModifier() {
            @Override
            public JsonDeserializer<?> modifyDeserializer(DeserializationConfig config,
                    BeanDescription description, JsonDeserializer<?> deserializer) {
                return RECORD_TYPES.contains(description.getBeanClass())
                    ? new NullableRecordDeserializer(deserializer) : deserializer;
            }
        });
        return JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .enable(DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
            .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
            .enable(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .addModule(module)
            .build();
    }

    /** Do not manufacture names, IDs or predicates by coercing other JSON types. */
    private static final class NullableTextDeserializer extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_STRING)) return parser.getText();
            parser.skipChildren();
            return null;
        }
    }

    /**
     * Keep a null slot for a non-object list item so the typed validator can
     * count its rejection. Delegate real objects to Jackson's ordinary record
     * binding (including creator resolution and contextualization).
     * Never catch syntax/EOF exceptions or attempt to repair JSON.
     */
    private static final class NullableRecordDeserializer extends DelegatingDeserializer {
        private NullableRecordDeserializer(JsonDeserializer<?> delegate) {
            super(delegate);
        }

        @Override
        protected JsonDeserializer<?> newDelegatingInstance(JsonDeserializer<?> delegate) {
            return new NullableRecordDeserializer(delegate);
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.START_OBJECT)) return super.deserialize(parser, context);
            parser.skipChildren();
            return null;
        }
    }
}

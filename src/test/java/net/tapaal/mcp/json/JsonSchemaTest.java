package net.tapaal.mcp.json;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonSchemaTest {
    @SuppressWarnings("unchecked")
    private static Map<String, Object> schema(String json) throws Exception {
        Map<String, Object> s = (Map<String, Object>) Json.parse(json);
        assertEquals(List.of(), JsonSchema.checkSchema(s), "test schema must itself be valid");
        return s;
    }

    private static List<String> validate(Map<String, Object> schema, String args) throws Exception {
        return JsonSchema.validateArguments(schema, Json.parse(args));
    }

    private static final String TOOL = "{\"type\":\"object\",\"properties\":{"
        + "\"component\":{\"type\":\"string\",\"description\":\"ignored\"},"
        + "\"format\":{\"type\":\"string\",\"enum\":[\"summary\",\"xml\"]},"
        + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":100},"
        + "\"ratio\":{\"type\":\"number\"},"
        + "\"flag\":{\"type\":\"boolean\"},"
        + "\"maybe\":{\"type\":[\"string\",\"null\"]},"
        + "\"ids\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},\"minItems\":1},"
        + "\"pos\":{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"number\"},\"y\":{\"type\":\"number\"}},\"required\":[\"x\",\"y\"]},"
        + "\"target\":{\"oneOf\":[{\"type\":\"string\"},{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}},\"required\":[\"id\"]}]}"
        + "},\"required\":[\"format\"],\"additionalProperties\":false}";

    @Test
    void acceptsValidArguments() throws Exception {
        Map<String, Object> s = schema(TOOL);
        assertEquals(List.of(), validate(s, "{\"format\":\"xml\"}"));
        assertEquals(List.of(), validate(s, "{\"format\":\"summary\",\"component\":\"c\",\"limit\":5,\"ratio\":1,\"flag\":true,"
            + "\"maybe\":null,\"ids\":[\"a\"],\"pos\":{\"x\":1.5,\"y\":2},\"target\":{\"id\":\"p1\"}}"));
        assertEquals(List.of(), validate(s, "{\"format\":\"xml\",\"maybe\":\"s\",\"target\":\"p1\"}"));
    }

    @Test
    void enumErrorListsTheChoices() throws Exception {
        assertEquals(List.of("Argument `format` must be one of \"summary\", \"xml\"; got \"text\"."),
            validate(schema(TOOL), "{\"format\":\"text\"}"));
    }

    @Test
    void unknownArgumentListsTheArguments() throws Exception {
        Map<String, Object> s = schema("{\"type\":\"object\",\"properties\":{\"component\":{\"type\":\"string\"},\"format\":{\"type\":\"string\"}}}");
        assertEquals(List.of("Unknown argument `forma`. The arguments are `component`, `format`."), validate(s, "{\"forma\":\"x\"}"));
    }

    @Test
    void unknownArgumentIsAnErrorEvenWithoutAdditionalPropertiesFalse() throws Exception {
        Map<String, Object> s = schema("{\"type\":\"object\"}");
        assertEquals(List.of("Unknown argument `x`. This tool takes no arguments."), validate(s, "{\"x\":1}"));
        Map<String, Object> open = schema("{\"type\":\"object\",\"additionalProperties\":true}");
        assertEquals(List.of(), validate(open, "{\"x\":1}"));
    }

    @Test
    void typeErrors() throws Exception {
        Map<String, Object> s = schema(TOOL);
        assertEquals(List.of("Argument `limit` must be an integer; got \"5\"."), validate(s, "{\"format\":\"xml\",\"limit\":\"5\"}"));
        assertEquals(List.of("Argument `limit` must be an integer; got 5.5."), validate(s, "{\"format\":\"xml\",\"limit\":5.5}"));
        assertEquals(List.of("Argument `flag` must be a boolean; got an array."), validate(s, "{\"format\":\"xml\",\"flag\":[]}"));
        assertEquals(List.of("Argument `maybe` must be a string or null; got 3."), validate(s, "{\"format\":\"xml\",\"maybe\":3}"));
        assertEquals(List.of("Argument `ids[1]` must be a string; got true."), validate(s, "{\"format\":\"xml\",\"ids\":[\"a\",true]}"));
        assertEquals(List.of("The arguments must be a JSON object; got an array."), validate(s, "[]"));
    }

    @Test
    void requiredAndRanges() throws Exception {
        Map<String, Object> s = schema(TOOL);
        assertEquals(List.of("Missing required argument `format`."), validate(s, "{}"));
        assertEquals(List.of("Argument `limit` must be at least 1; got 0."), validate(s, "{\"format\":\"xml\",\"limit\":0}"));
        assertEquals(List.of("Argument `limit` must be at most 100; got 101."), validate(s, "{\"format\":\"xml\",\"limit\":101}"));
        assertEquals(List.of("Argument `ids` must have at least 1 item; got 0."), validate(s, "{\"format\":\"xml\",\"ids\":[]}"));
    }

    @Test
    void nestedObjects() throws Exception {
        Map<String, Object> s = schema(TOOL);
        assertEquals(List.of("Argument `pos` is missing the required field `y`."), validate(s, "{\"format\":\"xml\",\"pos\":{\"x\":1}}"));
        assertEquals(List.of("Argument `pos` has an unknown field `z`. Its fields are `x`, `y`."),
            validate(s, "{\"format\":\"xml\",\"pos\":{\"x\":1,\"y\":2,\"z\":3}}"));
    }

    @Test
    void oneOfReportsEachAlternative() throws Exception {
        List<String> errors = validate(schema(TOOL), "{\"format\":\"xml\",\"target\":5}");
        assertEquals(List.of("Argument `target` does not match any of the allowed forms: Argument `target` must be a string; got 5. "
            + "Or: Argument `target` must be an object; got 5."), errors);
    }

    @Test
    void reportsAllErrors() throws Exception {
        List<String> errors = validate(schema(TOOL), "{\"forma\":\"xml\"}");
        assertEquals(2, errors.size());
        assertTrue(errors.contains("Missing required argument `format`."));
    }

    @Test
    void checkSchemaFindsMistakes() throws Exception {
        assertEquals(List.of("The input schema must be a JSON object."), JsonSchema.checkSchema(List.of()));
        assertEquals(List.of("The input schema must have \"type\": \"object\"."), JsonSchema.checkSchema(Json.parse("{\"type\":\"string\"}")));
        assertEquals(List.of("schema.required names \"b\", which is not in properties."),
            JsonSchema.checkSchema(Json.parse("{\"type\":\"object\",\"properties\":{\"a\":{}},\"required\":[\"b\"]}")));
        assertEquals(List.of("schema.properties.a.type has unknown type \"text\"."),
            JsonSchema.checkSchema(Json.parse("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"text\"}}}")));
        assertEquals(List.of("schema.properties.a.enum must be a non-empty array."),
            JsonSchema.checkSchema(Json.parse("{\"type\":\"object\",\"properties\":{\"a\":{\"enum\":[]}}}")));
    }
}

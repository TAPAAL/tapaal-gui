package net.tapaal.mcp.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Validates tool arguments against the subset of JSON Schema that tools use:
 * type (object, array, string, integer, number, boolean, null, and arrays of these), properties, required,
 * additionalProperties, enum, items, minimum, maximum, minItems, maxItems and oneOf (a schema with oneOf is
 * validated by its alternatives alone; put every other keyword inside the alternatives). Other keywords
 * (description, title, default, ...) are ignored.
 * <p>
 * Unknown properties are an error unless the schema sets additionalProperties to true or to a schema.
 * Error messages are written for an agent to read and act on.
 */
public final class JsonSchema {
    private static final Set<String> TYPES = Set.of("object", "array", "string", "integer", "number", "boolean", "null");
    private static final int MAX_SHOWN_LENGTH = 60;

    private JsonSchema() {
    }

    /**
     * Checks that {@code schema} is a usable object schema for tool arguments.
     *
     * @return the problems found; empty when the schema is fine
     */
    public static List<String> checkSchema(Object schema) {
        List<String> problems = new ArrayList<>();
        if (!(schema instanceof Map)) {
            problems.add("The input schema must be a JSON object.");
            return problems;
        }
        if (!"object".equals(((Map<?, ?>) schema).get("type"))) {
            problems.add("The input schema must have \"type\": \"object\".");
        }
        checkSubschema(schema, "schema", problems);
        return problems;
    }

    private static void checkSubschema(Object schema, String where, List<String> problems) {
        if (!(schema instanceof Map)) {
            problems.add(where + " must be a JSON object.");
            return;
        }
        Map<?, ?> s = (Map<?, ?>) schema;
        Object type = s.get("type");
        if (type != null) {
            List<?> types = type instanceof List ? (List<?>) type : List.of(type);
            if (types.isEmpty()) {
                problems.add(where + ".type must not be empty.");
            }
            for (Object t : types) {
                if (!TYPES.contains(t)) {
                    problems.add(where + ".type has unknown type " + Json.write(t) + ".");
                }
            }
        }
        Object properties = s.get("properties");
        if (properties != null) {
            if (properties instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) properties).entrySet()) {
                    checkSubschema(e.getValue(), where + ".properties." + e.getKey(), problems);
                }
            } else {
                problems.add(where + ".properties must be a JSON object.");
            }
        }
        Object required = s.get("required");
        if (required != null) {
            if (required instanceof List) {
                for (Object r : (List<?>) required) {
                    if (!(r instanceof String)) {
                        problems.add(where + ".required must list property names as strings.");
                    } else if (!(properties instanceof Map) || !((Map<?, ?>) properties).containsKey(r)) {
                        problems.add(where + ".required names \"" + r + "\", which is not in properties.");
                    }
                }
            } else {
                problems.add(where + ".required must be an array.");
            }
        }
        Object additional = s.get("additionalProperties");
        if (additional != null && !(additional instanceof Boolean)) {
            checkSubschema(additional, where + ".additionalProperties", problems);
        }
        Object enumValues = s.get("enum");
        if (enumValues != null && (!(enumValues instanceof List) || ((List<?>) enumValues).isEmpty())) {
            problems.add(where + ".enum must be a non-empty array.");
        }
        Object items = s.get("items");
        if (items != null) {
            checkSubschema(items, where + ".items", problems);
        }
        for (String key : List.of("minimum", "maximum")) {
            Object v = s.get(key);
            if (v != null && !(v instanceof Number)) {
                problems.add(where + "." + key + " must be a number.");
            }
        }
        for (String key : List.of("minItems", "maxItems")) {
            Object v = s.get(key);
            if (v != null && (!(v instanceof Long) || (Long) v < 0)) {
                problems.add(where + "." + key + " must be a non-negative integer.");
            }
        }
        Object oneOf = s.get("oneOf");
        if (oneOf != null) {
            if (oneOf instanceof List && !((List<?>) oneOf).isEmpty()) {
                int i = 0;
                for (Object alternative : (List<?>) oneOf) {
                    checkSubschema(alternative, where + ".oneOf[" + i++ + "]", problems);
                }
            } else {
                problems.add(where + ".oneOf must be a non-empty array.");
            }
        }
    }

    /**
     * Validates tool arguments against an object schema.
     *
     * @return the errors, one plain sentence each; empty when the arguments are valid
     */
    public static List<String> validateArguments(Map<String, Object> schema, Object arguments) {
        List<String> errors = new ArrayList<>();
        if (!(arguments instanceof Map)) {
            errors.add("The arguments must be a JSON object; got " + describe(arguments) + ".");
            return errors;
        }
        validate(schema, arguments, "", errors);
        return errors;
    }

    private static void validate(Map<?, ?> schema, Object value, String path, List<String> errors) {
        Object oneOf = schema.get("oneOf");
        if (oneOf instanceof List) {
            List<String> firstErrors = new ArrayList<>();
            int matches = 0;
            for (Object alternative : (List<?>) oneOf) {
                List<String> altErrors = new ArrayList<>();
                validate((Map<?, ?>) alternative, value, path, altErrors);
                if (altErrors.isEmpty()) {
                    matches++;
                } else {
                    firstErrors.add(altErrors.get(0));
                }
            }
            if (matches == 0) {
                errors.add(subject(path) + " does not match any of the allowed forms: " + String.join(" Or: ", firstErrors));
                return;
            }
            if (matches > 1) {
                errors.add(subject(path) + " matches more than one of the allowed forms; make it match exactly one.");
            }
            // The matching alternative has validated the value; keywords beside oneOf are not combined with it.
            return;
        }

        Object type = schema.get("type");
        if (type != null) {
            List<?> types = type instanceof List ? (List<?>) type : List.of(type);
            boolean ok = false;
            for (Object t : types) {
                if (hasType(value, (String) t)) {
                    ok = true;
                    break;
                }
            }
            if (!ok) {
                String expected = types.stream().map(t -> typePhrase((String) t)).collect(Collectors.joining(" or "));
                errors.add(subject(path) + " must be " + expected + "; got " + describe(value) + ".");
                return;
            }
        }

        Object enumValues = schema.get("enum");
        if (enumValues instanceof List && !((List<?>) enumValues).contains(value)) {
            String allowed = ((List<?>) enumValues).stream().map(Json::write).collect(Collectors.joining(", "));
            errors.add(subject(path) + " must be one of " + allowed + "; got " + describe(value) + ".");
            return;
        }

        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            Object min = schema.get("minimum");
            if (min instanceof Number && d < ((Number) min).doubleValue()) {
                errors.add(subject(path) + " must be at least " + Json.write(min) + "; got " + describe(value) + ".");
            }
            Object max = schema.get("maximum");
            if (max instanceof Number && d > ((Number) max).doubleValue()) {
                errors.add(subject(path) + " must be at most " + Json.write(max) + "; got " + describe(value) + ".");
            }
        }

        if (value instanceof List) {
            List<?> list = (List<?>) value;
            Object minItems = schema.get("minItems");
            if (minItems instanceof Long && list.size() < (Long) minItems) {
                errors.add(subject(path) + " must have at least " + items((Long) minItems) + "; got " + list.size() + ".");
            }
            Object maxItems = schema.get("maxItems");
            if (maxItems instanceof Long && list.size() > (Long) maxItems) {
                errors.add(subject(path) + " must have at most " + items((Long) maxItems) + "; got " + list.size() + ".");
            }
            Object itemSchema = schema.get("items");
            if (itemSchema instanceof Map) {
                for (int i = 0; i < list.size(); i++) {
                    validate((Map<?, ?>) itemSchema, list.get(i), path + "[" + i + "]", errors);
                }
            }
        }

        if (value instanceof Map) {
            validateObject(schema, (Map<?, ?>) value, path, errors);
        }
    }

    private static void validateObject(Map<?, ?> schema, Map<?, ?> value, String path, List<String> errors) {
        Map<?, ?> properties = schema.get("properties") instanceof Map ? (Map<?, ?>) schema.get("properties") : Map.of();
        Object required = schema.get("required");
        if (required instanceof List) {
            for (Object name : (List<?>) required) {
                if (!value.containsKey(name)) {
                    if (path.isEmpty()) {
                        errors.add("Missing required argument `" + name + "`.");
                    } else {
                        errors.add(subject(path) + " is missing the required field `" + name + "`.");
                    }
                }
            }
        }
        Object additional = schema.get("additionalProperties");
        for (Map.Entry<?, ?> e : value.entrySet()) {
            String name = String.valueOf(e.getKey());
            String childPath = path.isEmpty() ? name : path + "." + name;
            Object propertySchema = properties.get(name);
            if (propertySchema instanceof Map) {
                validate((Map<?, ?>) propertySchema, e.getValue(), childPath, errors);
            } else if (additional instanceof Map) {
                validate((Map<?, ?>) additional, e.getValue(), childPath, errors);
            } else if (!Boolean.TRUE.equals(additional)) {
                errors.add(unknown(name, path, properties.keySet()));
            }
        }
    }

    private static String unknown(String name, String path, Set<?> known) {
        String list = known.stream().map(k -> "`" + k + "`").collect(Collectors.joining(", "));
        if (path.isEmpty()) {
            if (known.isEmpty()) {
                return "Unknown argument `" + name + "`. This tool takes no arguments.";
            }
            return "Unknown argument `" + name + "`. The arguments are " + list + ".";
        }
        if (known.isEmpty()) {
            return subject(path) + " has an unknown field `" + name + "`; it takes no fields.";
        }
        return subject(path) + " has an unknown field `" + name + "`. Its fields are " + list + ".";
    }

    private static String subject(String path) {
        return path.isEmpty() ? "The arguments" : "Argument `" + path + "`";
    }

    private static String items(long n) {
        return n == 1 ? "1 item" : n + " items";
    }

    private static boolean hasType(Object value, String type) {
        switch (type) {
            case "object": return value instanceof Map;
            case "array": return value instanceof List;
            case "string": return value instanceof String;
            case "integer": return value instanceof Long || value instanceof Integer;
            case "number": return value instanceof Number;
            case "boolean": return value instanceof Boolean;
            case "null": return value == null;
            default: return false;
        }
    }

    private static String typePhrase(String type) {
        switch (type) {
            case "object": return "an object";
            case "array": return "an array";
            case "string": return "a string";
            case "integer": return "an integer";
            case "number": return "a number";
            case "boolean": return "a boolean";
            default: return type;
        }
    }

    /** A short description of a value for error messages: scalars as JSON, arrays and objects by kind. */
    static String describe(Object value) {
        if (value instanceof Map) return "an object";
        if (value instanceof List) return "an array";
        String json = Json.write(value);
        if (json.length() > MAX_SHOWN_LENGTH) {
            json = json.substring(0, MAX_SHOWN_LENGTH) + "...\"";
        }
        return json;
    }
}

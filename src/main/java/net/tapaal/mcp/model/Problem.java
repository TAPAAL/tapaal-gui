package net.tapaal.mcp.model;

/**
 * One problem found by {@link ProblemCollector}.
 *
 * @param severity  error (TAPAAL would refuse or misbehave) or warning
 * @param message   plain explanation
 * @param uid       uid of the element concerned, or null
 * @param name      name of that element (for a query its name), or null
 * @param component name of the component the element is in, or null for document-level elements
 */
public record Problem(Severity severity, String message, String uid, String name, String component) {
    public enum Severity {
        ERROR, WARNING;

        @Override
        public String toString() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    public static Problem error(String message, String uid, String name, String component) {
        return new Problem(Severity.ERROR, message, uid, name, component);
    }

    public static Problem warning(String message, String uid, String name, String component) {
        return new Problem(Severity.WARNING, message, uid, name, component);
    }
}

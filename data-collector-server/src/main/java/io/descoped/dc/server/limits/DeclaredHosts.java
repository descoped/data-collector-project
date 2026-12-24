package io.descoped.dc.server.limits;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.Origin;
import io.descoped.dc.server.specification.CheckedSpecification;
import io.descoped.dc.server.specification.SpecificationBody;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * The hosts the operator lets clients outside dc be admitted to, as the configuration declares them: for each name,
 * {@code data.collector.limits.admission.<name>.origin} and, when dc is told more than to adapt to the host's answers,
 * {@code data.collector.limits.admission.<name>.limits}, the lines of a {@code limits} block. The lines are read and
 * checked by the language, as a specification's are; a line that breaks a rule stops the server's start, told by its
 * code and its place in the value, never by the value.
 */
final class DeclaredHosts {

    static final String PREFIX = "data.collector.limits.admission.";
    private static final String ORIGIN = "origin";
    private static final String LIMITS = "limits";

    // the lines of the operator stand where a specification has them; what is around them is never run
    private static final String BEFORE = """
            specification Admission "A host of clients outside dc" {
              uses api 1, jq 1
              topic "admission"
              source "https://admission.invalid" {
                limits {
            """;
    private static final String AFTER = """

                }
              }
              get request "/" {
                items jq '.[]' key jq '.id' {
                  store item
                }
              }
            }
            """;
    private static final int LINES_BEFORE = (int) BEFORE.lines().count();

    private DeclaredHosts() {
    }

    /**
     * Reads the declared hosts.
     *
     * @param configuration the server's configuration
     * @return a checked specification with the limits of each host, by its origin
     * @throws IllegalArgumentException when a key is unknown, an origin is missing or is none, or the limits break a
     *                                  rule; the message names the key, never its value
     */
    static Map<URI, Specification> of(Map<String, String> configuration) {
        Map<String, String> origins = new TreeMap<>();
        Map<String, String> limits = new TreeMap<>();
        configuration.forEach((key, value) -> {
            if (key.startsWith(PREFIX) && value != null) {
                read(key, value, origins, limits);
            }
        });
        for (String name : limits.keySet()) {
            if (!origins.containsKey(name)) {
                throw new IllegalArgumentException(PREFIX + name + "." + ORIGIN + " is missing");
            }
        }
        Map<URI, Specification> hosts = new LinkedHashMap<>();
        origins.forEach((name, origin) -> {
            if (!Origin.isOrigin(origin)) {
                throw new IllegalArgumentException(PREFIX + name + "." + ORIGIN + " is not an origin: http:// or"
                        + " https://, a host and an optional port, with no path, query or fragment");
            }
            if (hosts.putIfAbsent(URI.create(origin), checked(PREFIX + name + "." + LIMITS,
                    limits.getOrDefault(name, ""))) != null) {
                throw new IllegalArgumentException(PREFIX + name + "." + ORIGIN + " is declared twice");
            }
        });
        return hosts;
    }

    private static void read(String key, String value, Map<String, String> origins, Map<String, String> limits) {
        String rest = key.substring(PREFIX.length());
        int dot = rest.lastIndexOf('.');
        String name = dot < 1 ? "" : rest.substring(0, dot);
        switch (name.isEmpty() ? "" : rest.substring(dot + 1)) {
            case ORIGIN -> origins.put(name, value.strip());
            case LIMITS -> limits.put(name, value);
            default -> throw new IllegalArgumentException("The key " + key + " is unknown: a host is declared with "
                    + PREFIX + "<name>." + ORIGIN + " and " + PREFIX + "<name>." + LIMITS);
        }
    }

    private static Specification checked(String key, String lines) {
        CheckedSpecification checked = SpecificationBody.check(key, BEFORE + lines + AFTER);
        if (checked.hasErrors()) {
            Diagnostic first = checked.diagnostics().stream().filter(Diagnostic::isError).findFirst().orElseThrow();
            // the place in the operator's lines: a mistake found after them is one of their last line
            int line = first.place() == null ? 0
                    : Math.clamp((long) first.place().line() - LINES_BEFORE, 1, Math.max(1, (int) lines.lines().count()));
            throw new IllegalArgumentException(key + " is not the lines of a limits block: " + first.code()
                    + (line == 0 ? "" : " in line " + line));
        }
        Specification read = checked.model();
        if (read.functions().size() != 1 || !read.source().limitsFor().isEmpty() || !read.source().headers().isEmpty()
                || !read.logins().isEmpty() || !read.parameters().isEmpty()) {
            throw new IllegalArgumentException(key + " declares more than the lines of a limits block");
        }
        return read;
    }
}

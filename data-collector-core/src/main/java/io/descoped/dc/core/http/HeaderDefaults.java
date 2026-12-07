package io.descoped.dc.core.http;

import java.lang.module.ModuleDescriptor;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The headers dc sends by default that the configuration decides, each checked: dc names itself, says how to reach
 * whoever runs it, and asks for the languages the operator names. dc never poses as a browser, and sends neither
 * {@code Cache-Control} nor {@code Pragma}. A header line of a source, a login or a request takes the place of a
 * default.
 *
 * @param userAgent      the {@code User-Agent}: {@code data.collector.http.user-agent} when it is set; else
 *                       {@code data-collector/<version>}, followed by {@code (+<contact>)} when
 *                       {@code data.collector.http.contact} is set
 * @param acceptLanguage the {@code Accept-Language} ({@code data.collector.http.accept-language}), or {@code null} to
 *                       send none
 */
public record HeaderDefaults(String userAgent, String acceptLanguage) {

    /**
     * The key of a {@code User-Agent} that takes the place of dc's whole value.
     */
    public static final String USER_AGENT_KEY = "data.collector.http.user-agent";
    /**
     * The key of how to reach whoever runs dc: an {@code http} or {@code https} URL, or a {@code mailto:} address,
     * which dc's {@code User-Agent} names.
     */
    public static final String CONTACT_KEY = "data.collector.http.contact";
    /**
     * The key of the {@code Accept-Language} dc sends: a list of language ranges, as RFC 9110 12.5.4 writes one.
     */
    public static final String ACCEPT_LANGUAGE_KEY = "data.collector.http.accept-language";

    // a language range, with an optional weight, between the commas of the list (RFC 9110 12.5.4, RFC 4647 2.1)
    private static final Pattern LANGUAGE_RANGE = Pattern.compile(
            "[ \\t]*+(?:\\*|[A-Za-z]{1,8}+(?:-[A-Za-z0-9]{1,8}+)*+)"
                    + "(?:[ \\t]*+;[ \\t]*+[qQ]=(?:0(?:\\.[0-9]{0,3}+)?+|1(?:\\.0{0,3}+)?+))?+[ \\t]*+");
    // what a mailto: names: an address with one @, something on each side of it
    private static final Pattern ADDRESS = Pattern.compile("[^@]++@[^@]++");

    /**
     * The headers of a configuration. A key that is not set, or is blank, gives the default.
     *
     * @param configuration the configuration
     * @return the headers
     * @throws IllegalArgumentException when the contact is not an {@code http} or {@code https} URL or a
     *                                  {@code mailto:} address, or the languages are not a list of language ranges;
     *                                  the message names the key, never the value
     */
    public static HeaderDefaults of(Map<String, String> configuration) {
        String contact = contact(value(configuration, CONTACT_KEY));
        String acceptLanguage = acceptLanguage(value(configuration, ACCEPT_LANGUAGE_KEY));
        String userAgent = value(configuration, USER_AGENT_KEY);
        if (userAgent == null) {
            userAgent = contact == null ? product() : product() + " (+" + contact + ")";
        }
        return new HeaderDefaults(userAgent, acceptLanguage);
    }

    // data-collector/ and the version of dc's engine module, or data-collector alone when the engine runs on the class
    // path, without one
    private static String product() {
        ModuleDescriptor descriptor = HeaderDefaults.class.getModule().getDescriptor();
        return descriptor == null ? "data-collector"
                : descriptor.rawVersion().map(version -> "data-collector/" + version).orElse("data-collector");
    }

    private static String value(Map<String, String> configuration, String key) {
        String value = configuration.get(key);
        return value == null || value.isBlank() ? null : value;
    }

    // it goes into a comment of the User-Agent, so it holds visible ASCII and neither a parenthesis nor a backslash;
    // a URL with a user is refused, as it would send that to every host
    private static String contact(String value) {
        if (value == null) {
            return null;
        }
        String contact = value.strip();
        if (contact.chars().allMatch(c -> c > ' ' && c < 0x7f && c != '(' && c != ')' && c != '\\')) {
            try {
                URI uri = new URI(contact);
                String scheme = uri.getScheme();
                if (("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                        && uri.getHost() != null && uri.getRawUserInfo() == null) {
                    return contact;
                }
                if ("mailto".equalsIgnoreCase(scheme) && ADDRESS.matcher(uri.getRawSchemeSpecificPart()).matches()) {
                    return contact;
                }
            } catch (URISyntaxException _) {
                // the failure below names the key only: the parser's message shows the value
            }
        }
        throw new IllegalArgumentException(CONTACT_KEY + " is not an http or https URL or a mailto: address, without"
                + " spaces, parentheses or a backslash");
    }

    private static String acceptLanguage(String value) {
        if (value == null) {
            return null;
        }
        String languages = value.strip();
        for (String range : languages.split(",", -1)) {
            if (!LANGUAGE_RANGE.matcher(range).matches()) {
                throw new IllegalArgumentException(ACCEPT_LANGUAGE_KEY + " is not a list of language ranges, such as"
                        + " nb-NO, nb;q=0.9, en;q=0.8");
            }
        }
        return languages;
    }
}

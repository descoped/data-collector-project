package io.descoped.dc.limits.postgres;

import io.descoped.dc.api.limits.HostStateStore;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * The settings of the store {@code postgres}, from dc's configuration (read through {@code Configurations}, so a key
 * may come from a file, an environment variable or a system property):
 * <pre>
 * data.collector.limits.postgres.host            the server's host name or address (required)
 * data.collector.limits.postgres.port            its port (5432)
 * data.collector.limits.postgres.database        the database (required)
 * data.collector.limits.postgres.user            the user (required)
 * data.collector.limits.postgres.schema          the schema of the tables (the user's search path when not set)
 * data.collector.limits.postgres.ssl-mode        verify-full (default), verify-ca or disable
 * data.collector.limits.postgres.ssl-root-cert   the file of the certificates that sign the server's (the JVM's
 *                                                trust store when not set)
 * data.collector.limits.postgres.timeout         how long a connection, and a statement on it, may take (PT5S)
 * data.collector.limits.postgres.password        the name of the secret that holds the password (none: no password)
 * data.collector.limits.postgres.secrets.*       the secrets client's provider and its own keys, as secrets.*
 *                                                (secrets.provider, secrets.mounted.directory, ...)
 * data.collector.limits.hosts-kept               the most hosts kept (10000)
 * data.collector.limits.lease                    the lease period: how long the store refuses calls after it could not
 *                                                be reached (PT10S)
 * </pre>
 * The password is never in dc's configuration: the configuration names the secret, which the secrets client reads.
 * TLS is verified ({@code verify-full}: the chain and the host name) unless the operator turns it off for a database
 * on a private network ({@code disable}); a certificate is never trusted without its chain. No value of these settings
 * is logged, and a message names a key, never its value.
 *
 * @param host      the host
 * @param port      the port
 * @param database  the database
 * @param user      the user
 * @param schema    the schema, or {@code null}
 * @param sslMode   the TLS mode
 * @param rootCert  the file of the root certificates, or {@code null}
 * @param timeout   the timeout of a connection and a statement
 * @param password  the name of the secret of the password, or {@code null}
 * @param secrets   the configuration of the secrets client, as {@code secrets.*}
 * @param hostsKept the most hosts kept
 * @param pause     how long the store refuses calls at once after it could not be reached: one lease period
 */
record PostgresSettings(String host, int port, String database, String user, String schema, String sslMode,
                        String rootCert, Duration timeout, String password, Map<String, String> secrets,
                        int hostsKept, Duration pause) {

    static final String PREFIX = "data.collector.limits.postgres.";
    static final String HOST = PREFIX + "host";
    static final String PORT = PREFIX + "port";
    static final String DATABASE = PREFIX + "database";
    static final String USER = PREFIX + "user";
    static final String SCHEMA = PREFIX + "schema";
    static final String SSL_MODE = PREFIX + "ssl-mode";
    static final String ROOT_CERT = PREFIX + "ssl-root-cert";
    static final String TIMEOUT = PREFIX + "timeout";
    static final String PASSWORD = PREFIX + "password";
    static final String SECRETS = PREFIX + "secrets.";
    // the guarded memory the secrets client keeps the password in (safe-buffers)
    static final String MEMORY = PREFIX + "safe.";
    static final String HOSTS_KEPT = "data.collector.limits.hosts-kept";
    static final String LEASE = "data.collector.limits.lease";

    private static final Pattern HOST_NAME = Pattern.compile("[A-Za-z0-9.-]{1,253}|\\[[0-9A-Fa-f:.]{2,45}]");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_$-]{0,62}");
    private static final Pattern SCHEMA_NAME = Pattern.compile("[a-z_][a-z0-9_]{0,62}");

    /**
     * The settings of a configuration.
     *
     * @param configuration the configuration
     * @return the settings
     * @throws IllegalArgumentException when a setting is missing or not of its form; the message names the key
     */
    static PostgresSettings of(Map<String, String> configuration) {
        String host = required(configuration, HOST);
        if (!HOST_NAME.matcher(host).matches()) {
            throw new IllegalArgumentException(HOST + " is not a host name or an address");
        }
        int port = number(configuration, PORT, 5432, 1, 65_535);
        String database = named(configuration, DATABASE, true);
        String user = named(configuration, USER, true);
        String schema = value(configuration, SCHEMA);
        if (schema != null && !SCHEMA_NAME.matcher(schema).matches()) {
            throw new IllegalArgumentException(SCHEMA + " is not a schema name in lower case");
        }
        String sslMode = value(configuration, SSL_MODE);
        sslMode = sslMode == null ? "verify-full" : sslMode;
        if (!sslMode.equals("verify-full") && !sslMode.equals("verify-ca") && !sslMode.equals("disable")) {
            throw new IllegalArgumentException(SSL_MODE + " is not verify-full, verify-ca or disable");
        }
        Duration timeout = duration(configuration, TIMEOUT, Duration.ofSeconds(5));
        String password = value(configuration, PASSWORD);
        Map<String, String> secrets = new LinkedHashMap<>();
        configuration.forEach((key, value) -> {
            if (key.startsWith(SECRETS) || key.startsWith(MEMORY)) {
                secrets.put(key.substring(PREFIX.length()), value);
            }
        });
        if (password != null && !secrets.containsKey("secrets.provider")) {
            throw new IllegalArgumentException(PASSWORD + " names a secret, but " + SECRETS + "provider is not set");
        }
        int hostsKept = number(configuration, HOSTS_KEPT, HostStateStore.HOSTS_KEPT, 1, Integer.MAX_VALUE);
        return new PostgresSettings(host, port, database, user, schema, sslMode, value(configuration, ROOT_CERT),
                timeout, password, Map.copyOf(secrets), hostsKept,
                duration(configuration, LEASE, Duration.ofSeconds(10)));
    }

    /**
     * The URL of the database: no user, no password, no option.
     *
     * @return the URL
     */
    String url() {
        return "jdbc:postgresql://" + host + ":" + port + "/" + database;
    }

    /**
     * The properties of a connection, without the password.
     *
     * @return the properties
     */
    Properties properties() {
        Properties properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("ApplicationName", "data-collector");
        long seconds = Math.max(1, timeout.toSeconds());
        properties.setProperty("connectTimeout", Long.toString(seconds));
        properties.setProperty("loginTimeout", Long.toString(seconds));
        properties.setProperty("socketTimeout", Long.toString(seconds * 2));
        properties.setProperty("sslmode", sslMode);
        if (!sslMode.equals("disable")) {
            if (rootCert == null) {
                // the JVM's trust store; the host name is verified by the driver in verify-full
                properties.setProperty("sslfactory", "org.postgresql.ssl.DefaultJavaSSLFactory");
            } else {
                properties.setProperty("sslrootcert", rootCert);
            }
        }
        if (schema != null) {
            properties.setProperty("currentSchema", schema);
        }
        return properties;
    }

    /**
     * The settings by name alone: no value of them is shown.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "the settings of the store of host state postgres";
    }

    private static String value(Map<String, String> configuration, String key) {
        String value = configuration.get(key);
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String required(Map<String, String> configuration, String key) {
        String value = value(configuration, key);
        if (value == null) {
            throw new IllegalArgumentException(key + " is not set");
        }
        return value;
    }

    private static String named(Map<String, String> configuration, String key, boolean required) {
        String value = required ? required(configuration, key) : value(configuration, key);
        if (value != null && !NAME.matcher(value).matches()) {
            throw new IllegalArgumentException(key + " is not a name of letters, digits, _, $ and -");
        }
        return value;
    }

    private static int number(Map<String, String> configuration, String key, int otherwise, int least, int most) {
        String value = value(configuration, key);
        if (value == null) {
            return otherwise;
        }
        try {
            int number = Integer.parseInt(value);
            if (number >= least && number <= most) {
                return number;
            }
        } catch (NumberFormatException _) {
            // said below
        }
        throw new IllegalArgumentException(key + " is not a whole number from " + least + " to " + most);
    }

    private static Duration duration(Map<String, String> configuration, String key, Duration otherwise) {
        String value = value(configuration, key);
        if (value == null) {
            return otherwise;
        }
        try {
            Duration duration = Duration.parse(value);
            if (!duration.isNegative() && !duration.isZero()) {
                return duration;
            }
        } catch (DateTimeParseException _) {
            // said below
        }
        throw new IllegalArgumentException(key + " is not an ISO-8601 duration above zero, such as PT5S");
    }
}

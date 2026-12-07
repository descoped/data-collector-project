package io.descoped.dc.limits.postgres;

import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.HostStateStoreInitializer;
import io.descoped.secrets.api.Secret;
import io.descoped.secrets.api.SecretManagerClient;
import io.descoped.service.provider.api.ProviderException;
import io.descoped.service.provider.api.ProviderName;

import java.util.Map;
import java.util.Set;

/**
 * Opens the store of host state {@code postgres} from dc's configuration ({@link PostgresSettings}): its password,
 * when the configuration names one, is read with the secrets client from the provider the configuration names, and is
 * never in dc's configuration. A store that cannot be opened (a setting missing, a secret not found, the database not
 * reached, tables of another version) throws, and the server does not start.
 */
@ProviderName("postgres")
public class PostgresHostStateStoreInitializer implements HostStateStoreInitializer {

    /**
     * Creates the initializer; the service loader calls it.
     */
    public PostgresHostStateStoreInitializer() {
        // no state
    }

    @Override
    public Set<String> configurationKeys() {
        return Set.of(PostgresSettings.HOST, PostgresSettings.DATABASE, PostgresSettings.USER);
    }

    @Override
    @SuppressWarnings("java:S2095") // the client is closed on each failure here; past them, the store owns it
    public HostStateStore initialize(Map<String, String> configuration) {
        PostgresSettings settings = PostgresSettings.of(configuration);
        if (settings.password() == null) {
            return new PostgresHostStateStore(settings, null, null);
        }
        SecretManagerClient secrets;
        try {
            secrets = SecretManagerClient.create(settings.secrets());
        } catch (ProviderException _) {
            throw new IllegalStateException("No secrets provider has the name in " + PostgresSettings.SECRETS
                    + "provider");
        }
        Secret password;
        try {
            password = secrets.read(settings.password());
        } catch (RuntimeException e) {
            secrets.close();
            throw new IllegalStateException("The password of the store of host state postgres is missing ("
                    + e.getClass().getSimpleName() + ")");
        }
        if (password == null || password.length() == 0) {
            if (password != null) {
                password.close();
            }
            secrets.close();
            throw new IllegalStateException("The password of the store of host state postgres is empty");
        }
        // the store owns the client and the password from here: it closes both, also when it cannot be opened
        return new PostgresHostStateStore(settings, password, secrets);
    }
}

package io.descoped.dc.core.connector;

import io.descoped.dc.core.util.ConfigurationMap;

/**
 * What the configuration sets for a connector's walk, with its defaults.
 *
 * @param checkpointRecords the {@code walk} records after which a checkpoint is written ({@value #CHECKPOINT_RECORDS},
 *                          256); one is also written when the state the commits wrote since the last is as large as
 *                          the whole state, and at the end of each pass
 * @param checkpointBytes   the most bytes of parts one record of a checkpoint holds ({@value #CHECKPOINT_BYTES}, 1
 *                          MiB); a larger state takes more records
 */
record WalkSettings(int checkpointRecords, int checkpointBytes) {

    /**
     * The key of the records between two checkpoints.
     */
    static final String CHECKPOINT_RECORDS = "data.collector.walk.checkpoint-records";

    /**
     * The key of the most bytes of one record of a checkpoint.
     */
    static final String CHECKPOINT_BYTES = "data.collector.walk.checkpoint-bytes";

    /**
     * The settings of a configuration.
     *
     * @param configuration the configuration
     * @return the settings
     * @throws IllegalArgumentException when a value is not a whole number of 1 or more; the message names the key,
     *                                  never the value
     */
    static WalkSettings of(ConfigurationMap configuration) {
        return new WalkSettings(number(configuration, CHECKPOINT_RECORDS, 256),
                number(configuration, CHECKPOINT_BYTES, 1024 * 1024));
    }

    private static int number(ConfigurationMap configuration, String key, int otherwise) {
        if (!configuration.contains(key) || configuration.get(key).isBlank()) {
            return otherwise;
        }
        int number;
        try {
            number = Integer.parseInt(configuration.get(key).strip());
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(key + " is not a whole number");
        }
        if (number < 1) {
            throw new IllegalArgumentException(key + " is under 1");
        }
        return number;
    }
}

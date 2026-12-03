package io.descoped.dc.server.content;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * The topics of the store that a job of the server works on. An integrity check rebuilds a topic's index and a
 * recovery reads that index and writes another topic, so a job claims its topics before it starts, and a job whose
 * topic is claimed is refused.
 */
public final class TopicClaims {

    private final Set<String> claimed = new HashSet<>();

    /**
     * Creates the claims, with no topic claimed.
     */
    public TopicClaims() {
        // nothing is claimed
    }

    /**
     * Claims topics, all or none.
     *
     * @param topics the topics
     * @return false, and nothing is claimed, when one of them is claimed
     */
    public synchronized boolean claim(Collection<String> topics) {
        for (String topic : topics) {
            if (claimed.contains(topic)) {
                return false;
            }
        }
        claimed.addAll(topics);
        return true;
    }

    /**
     * Gives topics back.
     *
     * @param topics the topics
     */
    public synchronized void release(Collection<String> topics) {
        claimed.removeAll(topics);
    }
}

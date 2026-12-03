package io.descoped.dc.server.task;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.util.CommonUtils;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The running workers and the lock of each specification id.
 */
public class WorkManager {

    private static final Logger LOG = LoggerFactory.getLogger(WorkManager.class);
    private final Map<JobId, CompletableFuture<ExecutionContext>> workerFutures = new ConcurrentHashMap<>();
    private final Map<String, Lock> lockBySpecificationId = new ConcurrentHashMap<>();

    WorkManager() {
    }

    void lock(String specificationId) {
        Lock lock = lockBySpecificationId.computeIfAbsent(specificationId, l -> new ReentrantLock());
        try {
            lock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WorkerException(e);
        }
    }

    void unlock(String specificationId) {
        Lock lock = lockBySpecificationId.get(specificationId);
        lock.unlock();
    }

    boolean isRunning(String specificationId) {
        return workerFutures.keySet().stream().anyMatch(jobId -> jobId.specificationId.equals(specificationId));
    }

    // whether a running worker writes to one of the topics
    boolean isWritten(Set<String> topics) {
        return workerFutures.keySet().stream().anyMatch(jobId -> jobId.topics.stream().anyMatch(topics::contains));
    }

    // the topics a worker on the topic writes to: the topic and its page topic
    static Set<String> topics(String topic) {
        return topic == null ? Set.of() : Set.of(topic, topic + "-pages");
    }

    JobId run(Worker.WorkerBuilder workerBuilder) {
        String specificationId = workerBuilder.getSpecificationBuilder().getId();
        Worker worker = workerBuilder.build();
        JobId jobId = new JobId(worker.getWorkerId(), specificationId, worker.getSpecificationName(), worker, topics(worker.topic()));

        CompletableFuture<ExecutionContext> future = worker
                .runAsync()
                .whenComplete((output, throwable) -> {
                    // logged only on failure: on success throwable is null (#45)
                    if (throwable != null) {
                        LOG.error("Worker failed: {}", CommonUtils.captureStackTrace(throwable));
                    }
                });

        workerFutures.put(jobId, future);

        return jobId;
    }

    CompletableFuture<ExecutionContext> future(JobId jobId) {
        return workerFutures.get(jobId);
    }

    List<Task> list() {
        return workerFutures.keySet().stream()
                .map(jobId -> new Task(jobId.workerId.toString(), jobId.specificationId, jobId.specificationName))
                .toList();
    }

    boolean cancel(UUID workerId) {
        if (list().stream().noneMatch(task -> task.taskId.equals(workerId.toString()))) {
            LOG.warn("Cannot cancel workerId: {}. Not found!", workerId);
            return false;
        }

        JobId jobId = workerFutures.keySet().stream().filter(key -> key.workerId.equals(workerId)).findFirst().orElseThrow();
        LOG.warn("Cancel worker: {}", jobId.workerId);
        jobId.worker.terminate();
        return true;
    }

    JobId get(UUID workerId) {
        return workerFutures.keySet().stream().filter(key -> key.workerId.equals(workerId)).findFirst().orElse(null);
    }

    void remove(UUID workerId) {
        JobId jobId = workerFutures.keySet().stream().filter(key -> key.workerId.equals(workerId)).findFirst().orElseThrow();
        if (workerFutures.remove(jobId) != null) {
            LOG.info("Removed Worker: {}", workerId);
        } else {
            LOG.error("Unable to remove Worker: {}", workerId);
        }
    }

    // asks every running worker to stop and waits for them, at most the timeout, so the content store is not closed
    // under them (#45)
    void cancel(Duration timeout) {
        workerFutures.keySet().forEach(jobId -> {
            LOG.warn("Cancel worker: {}", jobId.workerId);
            jobId.worker.terminate();
        });
        try {
            CompletableFuture.allOf(workerFutures.values().toArray(new CompletableFuture<?>[0]))
                    .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException _) {
            LOG.warn("Workers still running after {} seconds: {}", timeout.toSeconds(), workerFutures.keySet().stream().map(jobId -> jobId.workerId).toList());
        } catch (ExecutionException _) {
            // a worker that failed is logged when it completes
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    static class JobId {
        final UUID workerId;
        final String specificationId;
        final String specificationName;
        final Worker worker;
        final Set<String> topics;

        JobId(UUID workerId, String specificationId, String specificationName, Worker worker, Set<String> topics) {
            this.workerId = workerId;
            this.specificationId = specificationId;
            this.specificationName = specificationName;
            this.worker = worker;
            this.topics = topics;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            JobId jobId = (JobId) o;
            return workerId.equals(jobId.workerId) &&
                    specificationId.equals(jobId.specificationId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(workerId, specificationId);
        }

        @Override
        public String toString() {
            return "JobId{" +
                    "workerId=" + workerId +
                    ", specificationId='" + specificationId + '\'' +
                    ", specificationName='" + specificationName + '\'' +
                    '}';
        }
    }

    /**
     * A running worker, as listed on {@code /tasks}.
     */
    public static class Task {
        /**
         * The worker's id.
         */
        @JsonProperty("task-id")
        public final String taskId;
        /**
         * The specification's id.
         */
        @JsonProperty("specification-id")
        public final String specificationId;
        /**
         * The specification's name.
         */
        @JsonProperty("description")
        public final String description;

        Task(String taskId, String specificationId, String description) {
            this.taskId = taskId;
            this.specificationId = specificationId;
            this.description = description;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            Task task = (Task) o;
            return taskId.equals(task.taskId) &&
                    specificationId.equals(task.specificationId) &&
                    Objects.equals(description, task.description);
        }

        @Override
        public int hashCode() {
            return Objects.hash(taskId, specificationId, description);
        }

        @Override
        public String toString() {
            return "Task{" +
                    "taskd='" + taskId + '\'' +
                    ", specificationId='" + specificationId + '\'' +
                    ", description='" + description + '\'' +
                    '}';
        }
    }

}

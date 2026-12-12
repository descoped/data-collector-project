package io.descoped.dc.testkit;

import io.descoped.dc.api.Processor;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// what a case gives each worker it builds beside the text, as a caller of dc gives it: kept as values, which the case's
// CaseWorkers gives the worker's builder
final class WorkerSettings {

    final Map<String, String> parameters = new LinkedHashMap<>();
    final Map<String, String> headers = new LinkedHashMap<>();
    final List<Class<? extends Processor>> processors = new ArrayList<>();
    String topic;
    Integer limit;
    Integer readAhead;
    String previous;
    Path certificates;
    Clock clock;
}

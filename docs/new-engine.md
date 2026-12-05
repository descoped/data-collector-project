# The engine that runs the model

dc has two engines while the second one is built. Today's engine runs nodes: the lowering turns the model of a
specification (`io.descoped.dc.api.model`) into the nodes of `io.descoped.dc.api.node`, and the handlers of
`io.descoped.dc.core.handler` run them on a fixed thread pool. The new engine, in `io.descoped.dc.core.engine` of
data-collector-core (not exported), runs the model directly. It names no node, no builder, no execution context and
no handler; `EngineBoundaryTest` reads its sources and fails if one does.

The new engine reuses what both engines need: the expression language and its sandbox (`io.descoped.dc.core.el`), the
query engines and the item streams (`io.descoped.dc.core.document`, `io.descoped.dc.core.query`), the HTTP client
(`io.descoped.dc.core.http`), the certificates, `CommittedPositions` and the content store. Everything that runs at
once runs in a structured task scope (`java.util.concurrent.StructuredTaskScope`, a preview API of JDK 27), on virtual
threads: the run is a scope, a paginate is a scope that reads its pages ahead, and the items of a page are a scope. A
stop or a failure cancels everything the run started, every wait ends then, and when the run returns nothing of it
still runs. The cancel reaches the run's threads one after the other, so a stop does not rely on it for what must not
happen after it: every thread of the run asks whether the run is stopped before it starts a step and before it writes
to the stream (`RunControl.check()`). From the moment the stop has returned, no step starts and nothing more is
written; a write that had begun ends. A stopped run ends as stopped whichever of its threads was first to end on the
stop (`StopPinsTest.thatNothingIsWrittenOnceAStopHasReturned`). One writer owns every write of the stream. The most
items worked on at once is `data.collector.worker.threads` (default: the processors plus two); an item holds its place
while everything it calls runs, to any depth, so a run never waits for a place it cannot get.

`Worker` stays the one entry. A worker built from a model runs on the new engine when the development switch
`dc.engine` is `model`; the default, `nodes`, runs today's engine. A worker built from nodes or from a
`SpecificationBuilder` always runs today's engine. The worker keeps everything around a run on both engines: its
observers, its topics, what an earlier run committed, its status and the discard of what a failed run buffered.

The new engine runs every function and step of the model: `get`, `post`, `put` and `delete`, every kind of body,
`process`, and every query, item stream and `each`. A `process` step gets a new processor from the worker (the
worker's `ProcessorRegistry` and services make it, as for today's engine; the engine loads no class) and calls the
method of `Processor` on plain values: the response of the step's function and the variables the step sees go in,
the variables it sets come out, and they are variables of the later steps of its function.

The engine tells what happens through its own small interface, `EngineEvents`, in plain values only. The worker
gives it an adapter (`EngineObserverEvents` in `io.descoped.dc.core.executor`) that tells the engine observers, with
the worker's id, so a run on the new engine gives the same health output, the same run and request events and the
same metrics as one on today's engine, but for what names a node of today's engine (L10, L11 in the table below): a
paginate started with its read-ahead, a page started, its steps done and it complete, the positions expected and
released, an item started, an attempt failed, a request tried again and done (its function by kind and id, as the
model has them: `Get page`, `Paginate loop`), a `get` failed, and a resume mark read. The worker tells the run's start and end itself on both engines, and the HTTP client and the content store
tell what they do by themselves (`ObservedClient`, `ObservedContentStore`): the engine is given the worker's observed
client and store. An event never carries a secret: a URL is masked (`Masking.url`) before it leaves the engine, and
the observers are told its location only.

## The path of a model

A worker for the new engine is built from the model and plain values, with nothing of today's engine in between:
model, checks, compile of the model, engine. With the switch at `model`:

1. `SpecificationCheck.of(model)` is the compile of the model, `CompiledModel.compile(model)`
   (`io.descoped.dc.core.compile`, not exported). It has three steps, and a step runs only when the one before it
   found no error: the checks on the model (`ModelChecks`, `check.*`); the limits of dc (`ModelLimits`, the codes of
   `LimitCodes`, which are the `lower.*` codes of the lowering with the same messages, addresses and fields); and the
   texts and queries a run evaluates (`ModelTexts`), compiled the way the engine asks for them into the tables
   `CompiledTexts` and `CompiledQueries`, with the same codes and messages as core's compile of the plan
   (`expression.*`, `query.*`). The functions compiled are those the start function reaches, each once. No lowering,
   no node and no plan is made. Every diagnostic is one of the model (`modelDiagnostics()`), with an address in the
   model's terms; `compileDiagnostics()` is empty. The server's `PUT /tasks`, `POST /specifications/validate` and the
   image's check of specification files go through it.
2. `WorkerBuilder.build()` runs that check and refuses what it finds an error in, with a `PlanException` that carries
   the diagnostics; it resolves the processors the start function reaches (`process.unknown-processor`) and gives
   the engine a function from a name to a new processor of the registry, made with the worker's services; the
   certificate bundle and the HTTP client, the topic and the content store, as for today's engine and in the same
   order. It makes no node, no plan, no `FixedThreadPool`, no `WorkerTasks`, no `Termination` flag, no counters of the
   parallel handler, no `BufferedReordering` and no `SpecificationRun`.
3. The worker's shell is shared: `Worker` does everything around a run on both engines, in the same order (it tells
   its observers, opens its topics, reads what is committed, runs, tells the engine observers how the run ended,
   closes its client, discards what a failed run buffered, closes its topics and a store it made, tells its observers
   it finished), and asks the engine for the rest through `EngineRun`: `NodeEngineRun` is today's engine, which reads
   everything from the worker's execution context, and `ModelEngineRun` is the new engine, which holds plain values:
   the `ModelEngine.Setup`, the stop flag and what the event of the run's start tells (the start function's kind and
   id, the topic, the timeouts, the headers, the certificate bundle, the number of threads). When the run starts,
   `ModelEngineRun` gives the engine the worker's events (`EngineObserverEvents`, with the worker's id), which tell
   the engine observers what the engine does.

`Worker.services()` gives the worker's services on both paths; on the new path they are the services both engines
have (the configuration, the content store, the client, the certificates, the processors, the compiled tables and the
committed positions). `Worker.context()` still gives an execution context on the new path, with those services and
the builder's variables and state; the new engine never reads it. The callers of `services()` and `context()`, and
those of `run()` and `runAsync()`, which return an execution context:

| Method | Caller | What it reads |
|---|---|---|
| `Worker.run()` | the tests that run a worker, `runAsync()` | nothing of the returned context |
| `Worker.runAsync()` | the server's `WorkManager.run` | only the failure, in `whenComplete`; `WorkManagerTest` asserts the future's value is not `null` |
| `Worker.services()` | `CompiledTextsTest`, `CompiledRun` (core's tests) | the `CompiledTexts` and `CompiledQueries` services |
| `Worker.services()` | `ProcessorRegistryTest` | the `ProcessorRegistry` service |
| `Worker.services()` | `CertificateScannerTest`, `WorkerTest`, `ModelWorkerBuildTest` | the `CertificateFactory` and `Client` services |
| `Worker.services()` | `ModelWorkerShellTest` (it goes with today's engine) | which services a worker of each engine has |
| `Worker.context()` | `WorkerOldEngineTest` (it goes with today's engine) | the global state of a worker built from nodes |
| `Worker.topic()` | the server (`WorkManager`), tests | the topic in the context's global state |
| `WorkerObservable.context()` | none | |

The classes of the new path that today's path does not share (`CompiledModel`, `ModelLimits`, `LimitCodes`,
`ModelTexts`, `TextTable`, `ModelEngineRun`, `EngineObserverEvents` and `MaskedModel`) name no node, builder,
lowering, handler, `Plans`, `CompiledPlan`, `Executor`, `WorkerTasks` or `FixedThreadPool`; `ModelPathBoundaryTest`
reads their sources and fails if one does. `CompiledModelEqualityTest` proves that the compile of the model gives today's diagnostics, but for the
differences of the table below, over every example, the faulty texts the tests hold and 400 models a seeded generator
breaks in one place each. A run on the new engine finds every text and query it evaluates in the tables: a text or a
query the tables do not hold is compiled when it is asked for and counted (`CompiledTexts.misses()`,
`CompiledQueries.misses()`), and the golden runs and every run of `EngineCase` assert, on the new engine, that the
count stays 0.

## How to run the tests on it

```sh
./mvnw verify -Ddc.engine=model                    # every module's tests on the new engine
./mvnw verify -pl data-collector-server -am -Ddc.engine=model \
    -Dtest='PageTestGoldenRunTest,DurableStreamTest,CrashResumeTest' -Dsurefire.failIfNoSpecifiedTests=false
```

Surefire gives the property to each forked test JVM of core, the server and the samples; a value other than `nodes`
or `model` fails every worker's build, which is how to see that it arrives. `EngineCase.onTheModelEngine()` tells a
test which engine it runs on. CI runs every test of every module on the new engine too, in a job of its own beside
the build (`ci.yml`, the job `model-engine`, "Build on the new engine (JDK 27)").

## The comparison of the engines

`EngineComparisonTest` (data-collector-core) runs made-up cases on both engines, one engine after the other in one
JVM, and requires what a caller sees to be the same. A case is the text of a specification and the script of its
source, made from a seed and a number (`CaseGenerator`): one `get` of a list or a paginate of up to 8 pages of up to
12 entries (an empty page, a short last page, a page without its items field), JSON or XML, split by jq, XPath,
`json-items` or `xml-items`, keys read by a query, a regular expression or `eval`, items that store at once or call
their document and its referrals up to three deep (`get`, `post`, `put` and `delete`; text, form and multipart
bodies), `each`, variables, headers, `retry while`, `accept`, entry limits and 1, 2, 4 or the default number of
threads. About half the cases have one fault: a refused status of a page, a document or a nested fetch, a status
`accept` takes, a `retry while` that ends in success or in a refusal, a body that is not a document, a page without
its items field, an entry without its key, every document of a page refused, a refused publish, a stop at the n-th
request, or an entry limit that cuts the run. After the fault, the case runs again on the same topic and store with
no fault, and the stream must then be the stream of the case without the fault. What a case leaves out, and why, is
in the comment of `CaseGenerator`.

Compared are the stream (positions, contents, manifests without their ids, times and durations), the pages, how the
run ended (its status and the chain of its causes, without the `CompletionException` around it: D6, E10) and the
requests (method, path and query, the headers the specification sets, the body). Which of these must be equal after
each kind of fault, and which only keep the guarantees of the stream (`StreamGuarantees`: one message per position,
in order, nothing after a refused publish, a page kept only when complete, and the resume completing the stream), is
in the comment of `EngineComparisonTest`, with the evidence. A case that differs is made as small as it can be, and
the failure shows its seed, number, text, script and both outcomes. `GeneratedCasesTest` runs the same cases on the
engine the switch picks and asserts the guarantees only; it stays when today's engine goes.

```sh
# one case again, alone
./mvnw test -pl data-collector-core -am -Dtest=EngineComparisonTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dcomparison.seed=1 -Dcomparison.case=13
# another seed, and more cases
./mvnw test -pl data-collector-core -am -Dtest=EngineComparisonTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dcomparison.seed=7 -Dcomparison.cases=2000
```

## Differences a caller can see

Every difference between the engines that a caller can see (the stream and its pages, the requests a source gets,
how a run ends and with which failure) is in this table, with the test that shows both: a test of a difference asserts
each engine's own outcome. A difference that is not here is a defect of the new engine. The ids are those of the
engine inventory.

| Id | Today's engine | The new engine | Why | Test that shows both |
|---|---|---|---|---|
| X1 | `read-ahead 0` never reads ahead: a paginate with a next page waits for ever. | Reads one page at a time and completes. | A hang. | `DefectPinsTest.thatAPaginateWithoutReadAheadStopsAfterItsFirstPage` |
| X2 | A stop does not end a paginate's wait for a page. | Every wait ends at a stop. | A hang. | `PaginationPinsTest.thatAnItemThatStoresNothingHangsAPaginateThatReadsAheadOne` (the wait exists only on today's engine) |
| X3 | An item that stores nothing never completes: every position after it is held and dropped at the end, the run says `COMPLETED`, and a paginate that reads ahead 1 waits for ever. | The item is no message and holds nothing back: every position after it is published, every page with items is kept. | Lost records and a hang. | `DefectPinsTest.thatAPositionWithoutContentHoldsBackEveryPositionAfterIt`, `PaginationPinsTest.thatAnItemThatStoresNothingHangsAPaginateThatReadsAheadOne`, `PaginationPinsTest.thatAnItemThatStoresNothingDropsEveryLaterPositionAndKeepsThePagesWhenReadingAheadTen` |
| X11 | A page without items, or a `call` after `items`, fails the run with a `NullPointerException` after the first page. | The paginate pages on; a page waits for its items, also with a call after them. | A crash. | `PaginationPinsTest.thatAPageWithoutItemsFailsAfterTheFirstPage`, `PaginationPinsTest.thatACallAfterTheItemsFailsThePageWhileItsItemsRun` |
| X12 | A step after a `call` reads the called function's response (its next values, its items, what `store` in an `each` stores). | Every step reads its own function's response. | The model contract. | `VariablePinsTest.thatAStepAfterACallReadsTheCalledFunctionsResponse`, `VariablePinsTest.thatItemsAfterACallSplitTheCalledFunctionsResponse`, `VariablePinsTest.thatAPageWithACallBeforeItsItemsPagesOnTheCalledFunctionsResponse`, `StorePinsTest.thatAStoreInAnEachAfterACallStoresTheCalledResponse` |
| X13 | Under an item, the arguments of every call are read from the item, also in a function called from the item. | A call's arguments are read from the document of the step it is in: its function's response, the item, or the element of an `each`. A fetch can follow a fetched document, to any depth. | The model contract; the owner's nested fetches. | `NestedFetchTest.eachCalledFunctionReadsTheResponseItFetched`, `NestedCallPinsTest.thatAReferralInAFetchedDocumentIsNotFollowed`, `NestedCallPinsTest.thatAnArgumentTwoCallsBelowAnItemIsReadFromTheItem` |
| I2 | An `each` in a function called from an item splits the item. | An `each` splits the response of its own function. | The model contract (X13). | `NestedCallPinsTest.thatAnEachBelowAnItemSplitsTheItem` |
| H3a | A called function gives its `next` values, and the variables its `process` steps set, back to the caller. | A call gives nothing back. | The model contract. | `VariablePinsTest.thatACalledFunctionGivesBackItsNextValuesAndNotItsArguments`, `EngineNodeKindPinsTest.thatACalledFunctionGivesBackWhatItsProcessSets` |
| X16 | A stop never ends a `retry while` loop. | A stop ends it; the run is `CANCELED`. | A stop that is not seen. | `StopPinsTest.thatAStopDoesNotEndARetryWhileLoop` |
| E6 | A stop does not stop a request's attempts: they run out and the run fails. | A stop aborts the request in flight; the run is `CANCELED`. | A stop that is not seen. | `StopPinsTest.thatAStopDoesNotStopTheRetriesOfARequest` |
| X21 | A run without a paginate and without items never sees a stop and completes. | It sees the stop, aborts the request in flight and is `CANCELED`. | A stop that is not seen. | `StopPinsTest.thatARunWithoutItemsIgnoresAStop` |
| X23, D8 | After a failure, the items in flight finish and an earlier one is still published; the pool runs what is queued for up to 5 s, and sends requests after the run has failed. | A failure cancels everything at once: the requests in flight are aborted, nothing more is published, and nothing is sent after the run ended. How many attempts the other items sent before the cancel is not fixed. | Requests after the run has failed. | `ErrorPinsTest.thatAnItemBeforeTheFailedOneThatFinishesAfterTheFailureIsPublished`, `ErrorPinsTest.thatThePoolStillRunsWhatIsQueuedForFiveSecondsAfterAFailure`, `ItemsFanOutTest.thatAFailingEntryFailsThePagination`, `ItemsFanOutTest.thatAFailingEntryFailsTheWorker` |
| X22 | With `json-items` each item takes two threads of the pool; with one thread under a paginate, the run deadlocks. | Each item takes one place, a page none: four places, four items at once. | A hang. | `ConcurrencyPinsTest.thatJsonItemsTakesTwoThreadsForEachItem` |
| F20, C16 | Pages and items share the pool: held documents hold back the pages read ahead, and on one thread a page read ahead waits behind the items queued before it. | The limit of places (`data.collector.worker.threads`) counts items only: a page read ahead can be asked for beside the items of the page before it. The documents are still asked for in order on one place, and the points where pages are read ahead are those of today's engine. | The places are for items (one place for each item, and none for a page, so nothing waits for a place it cannot get). The entry limit is another thing (X9 below). | `ConcurrencyPinsTest.thatALargeReadAheadIsHeldBackByThePoolAlone`, `PaginationPinsTest.thatOnOneThreadAReadAheadPageWaitsBehindTheQueuedItems` |
| X26 | An `each` split with XPath fails with a `ClassCastException`. | It walks the XPath nodes. | A crash. | `ErrorPinsTest.thatAnEachSplitWithXPathFails` |
| N3a | A page without items ends the stream, but the paginate's `until` is evaluated first, on the page's `next` values: on the last page of a feed, which has no items and no `next`, an `until` expression that reads the `next` value (`${cast.toLong(nextPage) > 5}`) fails the run on the null when the cursor's start value is an expression (`JexlException`, null operand). The resume of a run whose last page was all that was left fails this way. | The page without items ends the paging, as it does under an `until ... is null`; the `until` is not evaluated. | A crash; "If the page has no entries, `Sequence` raises end of stream and the page is the last one" (docs/specification-dsl.md). Found by the comparison of the engines. | `PaginationPinsTest.thatAnUntilExpressionFailsOnAPageWithoutItems` |
| K2 | A run starts the threads of its pool (`pool-N-thread-N`). | A run starts no platform thread of its own: its pages and items run on virtual threads. | No pool. | `LeftBehindPinsTest.thatARunLeavesNoThreadAndNothingBufferedHoweverItEnds` |
| X15 | A request that timed out is not cancelled; the next attempt runs beside it, and the source can still answer it. | A request that is not waited for any more (a timeout, a stop, a failure) is aborted: its connection is closed, and the source sees that the client gave it up (`ScriptedSource.abandoned()`). The source gets the same requests. | A leak. | `RequestStatusPinsTest.thatARequestThatTimesOutIsNotCancelledAndTheNextAttemptIsSentBesideIt` |
| X4 | The temporary file of an item stream (`json-items`, `xml-items`) is never deleted: it stays after a run that completed, retried the request, failed or was stopped. | The file is deleted when the steps of its function have ended, however they end, and when its request fails. | A leak: a server fills its disk with every feed it downloads. | `LeftBehindPinsTest.thatAStreamedXmlBodyIsLeftInTheTemporaryDirectory`, `LeftBehindPinsTest.thatAStreamedJsonBodyIsLeftInTheTemporaryDirectoryAfterAStop`, `RunEndPinsTest.thatAStreamedBodyIsLeftInTheTemporaryDirectoryAfterARunARetryAndAFailure` |
| L10, L11 | The events and metrics that name a node of today's engine: `nodeStarted` for each node a handler runs, the failures of nodes, `dc_node_duration` and `dc_node_failure`, and the `Parallel` node an entry fans out from (`entryFannedOut`). | None of the node events and metrics; `entryFannedOut` names the kind of the step (`Items`) and the id of its function. | The model has no nodes and no handlers. | `OldEngineEventsPinsTest` (today's engine only); `EngineEventsPinTest` leaves them out |
| | `Worker.run()` returns the output context of the start node. | It returns an empty context. | The new engine has no execution context; no caller reads it. | none |
| B1 | A diagnostic of a text or a query has the address of the node the lowering made of it, along the call path, and the field of that node (`contentKey`, `expression`, `headers[Accept]`); the server places it at the function it is in. | It has the address of the part of the model that holds the text (a store's `key`, a query's `text`, a header's value, a body's `value`, an identity's `issuer` at the body's `sign`), which the source map finds: the server places it at the text itself. Its code, message and range are the same. | A place that is exact. | `SpecificationCheckTest.aTextOfAStepHasTheAddressOfItsPartOfTheModelOnTheEngineThatRunsTheModel`, `CompiledModelEqualityTest`, the server's `SpecificationAnswerTest` |
| B2 | A fault of a query is reported at each node the lowering makes of its part: the split and the key of items twice, the when query of an accept once for each status code and value. | Once. | The same fault reported many times. | `CompiledModelEqualityTest.aFaultTodaysPathReportsAtEachNodeOfAPartIsReportedOnce` |
| B3 | A model whose functions call each other so often that the plan, which expands a function at every place that calls it, has more than 100 000 steps is refused (`plan.too-large`), though the checks on the model accept it. | It is compiled, each function once, and runs. | A refusal of a model the checks accept. | `CompiledModelEqualityTest.aModelWhosePlanWouldBeTooLargeIsCompiled` |
| B4 | `WorkerBuilder.printConfiguration()` logs the dump of the nodes, with secret values masked, when the lowering gives nodes. | It logs the canonical text of the model, with the same values masked, when the check finds no error. | There are no nodes. | `MaskedModelTest` |
| B5 | `Worker.services()`, and the services of `Worker.context()`, hold every service of today's engine. | They hold the services both engines use: no thread pool, tasks, termination flag, counters, reordering or run value of the nodes. | The new engine uses none of them. | `ModelWorkerShellTest.aWorkerOfAModelHasTheServicesOfItsEngine` |

## Copied for now

Odd behaviours the new engine copies, where a later decision may change them.

| Id | What both engines do | Test |
|---|---|---|
| X5 | A position twice, in a page or across pages, is published twice. | `EngineEdgePinsTest`, `StorePinsTest.thatAPositionAgainOnALaterPageIsPublishedAgain` |
| X6 | A form body's filled values are not URL-encoded. | `RequestBodyPinsTest` |
| X8 | Every identity field is sent again as a claim under its own name, as written; `aud` and `scope` are sent as written. | `JwtGrantPinTest`, `SigningPinsTest` |
| X9 | The entry limit counts one for each `items` step after the first, so a limit writes fewer entries than it says. | `StopPinsTest`, `DurableStreamTest`, `IterationLimitPinsTest` |
| X10, C7 | The `until` after a page sees only that page's `next` values, as text, without `ENV`. A failure of its expression fails the run as it is; a value that is not a boolean fails it inside a `CompletionException`. | `PaginationPinsTest` (the `until` pins) |
| X14 | A `store` under a call, or in an `each`, stores its function's response without state. | `StorePinsTest` |
| X17 | Every request under a `get` with `retry while` follows its rule, whatever its method. | `EngineShapePinsTest` |
| X24 | The wait between attempts also follows the last failed attempt. | none (time only) |
| X27, X28 | jq needs an object at the top of a document; an XPath value that finds nothing fails. | `ErrorPinsTest` |
| X29 | A filled URL that is not a URI fails at once, without attempts. | `ErrorPinsTest.thatAnInvalidUrlFailsAtOnceWithoutARequest` |
| X30 | The cursor is the text `${name}` when its variable is not set. | `PaginationPinsTest.thatACursorOfAnUnsetVariableIsItsReferenceAsText` |
| X31 | `json-items` and `xml-items` in a request that is not a `get` fail with `NoSuchElementException`. | none |
| X32 | The manifest's correlation id is an empty list. | the golden runs |
| X7, X33, F7 | A multipart body sends its parts as written: a value and a file name are not filled in, the charset a part names is dropped (a text part is sent in UTF-8), and a file part has no `Content-Type`. | `RequestPinsTest.thatAMultipartBodySendsItsPartsAsWrittenAndDropsTheirCharset`, `EngineNodeKindPinsTest.thatAFormBodyIsFilledInAndAMultipartBodyIsSentAsWritten` |
| X19, L12 | Only a `get` that fails is told as a failed step (`operationFailed`, `dc_client_request_failure`); a `post`, `put` or `delete` is not. | `EngineObserverMetricsTest.thatAFailedPostPutOrDeleteIsNotCountedAsAFailedStep` |
| L12 | Not sure, copied as read: a `get` is told as failed when its request fails or a step on its own thread fails, so a `get` whose call fails is told as well as the `get` it called; the failure of one of its items is not its own. | `EngineEventsPinTest`, `EngineObserverMetricsTest.thatAFailedGetIsCounted` (the request only) |
| C21 | The call of a page after the first reads its arguments from the response of the page before it. | `PaginationPinsTest.thatThePageCallReadsItsArgumentsFromTheResponseBeforeIt` |
| D6, E10 | A failure or a stop inside a paginate is wrapped in one `CompletionException`. | `ItemsFanOutTest`, `StopPinsTest.thatAStopOfAStreamedItemIsCanceled`, `StopPinsTest.thatAStopOfAPaginateCalledFromAFunctionIsCanceled` |
| W8 | An item stream waits for its items at each thousand, and a split by a query at each `data.collector.parallel.queueBuffer.threshold` when it is set. | `ConcurrencyPinsTest.thatJsonItemsWaitsForEachThousandItems`, `ItemsFanOutTest.thatBufferedFanOutWaitsAtEachThreshold` |

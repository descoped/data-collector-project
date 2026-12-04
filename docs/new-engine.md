# The engine that runs the model

dc has two engines while the second one is built. Today's engine runs nodes: the lowering turns the model of a
specification (`io.descoped.dc.api.model`) into the nodes of `io.descoped.dc.api.node`, and the handlers of
`io.descoped.dc.core.handler` run them on a fixed thread pool. The new engine, in `io.descoped.dc.core.engine` of
data-collector-core (not exported), runs the model directly. It names no node, no builder, no execution context and
no handler; `EngineBoundaryTest` reads its sources and fails if one does.

The new engine reuses what both engines need: the expression language and its sandbox (`io.descoped.dc.core.el`),
the query engines and the item streams (`io.descoped.dc.core.document`, `io.descoped.dc.core.query`), the HTTP
client (`io.descoped.dc.core.http`), the certificates, `CommittedPositions` and the content store. Everything that
runs at once runs in a structured task scope (`java.util.concurrent.StructuredTaskScope`, a preview API of JDK 27), on
virtual threads: the run is a scope, a paginate is a scope that reads its pages ahead, and the items of a page are a
scope. A stop or a failure cancels everything the run started, every wait ends then, and when the run returns nothing
of it still runs. One writer owns every write of the stream. The most items worked on at once is
`data.collector.worker.threads` (default: the processors plus two); an item holds its place while everything it calls
runs, to any depth, so a run never waits for a place it cannot get.

`Worker` stays the one entry. A worker built from a model runs on the new engine when the development switch
`dc.engine` is `model`; the default, `nodes`, runs today's engine. A worker built from nodes or from a
`SpecificationBuilder` always runs today's engine. The worker keeps everything around a run on both engines: its
observers, its topics, what an earlier run committed, its status and the discard of what a failed run buffered.

Not built yet in the new engine: `put` and `delete`, a multipart body, `process`, the health resource, the events
and metrics of a run (the engine reports what happens through its own small interface, `EngineEvents`, which is not
connected yet), and the removal of the temporary files of an item stream. A specification that needs one of them
fails on the new engine with an `UnsupportedOperationException`.

## How to run the tests on it

```sh
./mvnw verify -Ddc.engine=model                    # every module's tests on the new engine
./mvnw verify -pl data-collector-server -am -Ddc.engine=model \
    -Dtest='PageTestGoldenRunTest,DurableStreamTest,CrashResumeTest' -Dsurefire.failIfNoSpecifiedTests=false
```

Surefire gives the property to each forked test JVM of core, the server and the samples; a value other than `nodes`
or `model` fails every worker's build, which is how to see that it arrives. `EngineCase.onTheModelEngine()` tells a
test which engine it runs on. CI runs the classes that must pass on the new engine in a step of its own (`ci.yml`,
the build job, `MODEL_ENGINE_TESTS`): the seven golden runs, `DurableStreamTest`, `NestedFetchTest` and the
server's `CrashResumeTest`.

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
| H3a | A called function gives its `next` values back to the caller. | A call gives nothing back. | The model contract. | `VariablePinsTest.thatACalledFunctionGivesBackItsNextValuesAndNotItsArguments` |
| X16 | A stop never ends a `retry while` loop. | A stop ends it; the run is `CANCELED`. | A stop that is not seen. | `StopPinsTest.thatAStopDoesNotEndARetryWhileLoop` |
| E6 | A stop does not stop a request's attempts: they run out and the run fails. | A stop aborts the request in flight; the run is `CANCELED`. | A stop that is not seen. | `StopPinsTest.thatAStopDoesNotStopTheRetriesOfARequest` |
| X21 | A run without a paginate and without items never sees a stop and completes. | It sees the stop, aborts the request in flight and is `CANCELED`. | A stop that is not seen. | `StopPinsTest.thatARunWithoutItemsIgnoresAStop` |
| X23, D8 | After a failure, the items in flight finish and an earlier one is still published; the pool runs what is queued for up to 5 s, and sends requests after the run has failed. | A failure cancels everything at once: the requests in flight are aborted, nothing more is published, and nothing is sent after the run ended. How many attempts the other items sent before the cancel is not fixed. | Requests after the run has failed. | `ErrorPinsTest.thatAnItemBeforeTheFailedOneThatFinishesAfterTheFailureIsPublished`, `ErrorPinsTest.thatThePoolStillRunsWhatIsQueuedForFiveSecondsAfterAFailure`, `ItemsFanOutTest.thatAFailingEntryFailsThePagination`, `ItemsFanOutTest.thatAFailingEntryFailsTheWorker` |
| X22 | With `json-items` each item takes two threads of the pool; with one thread under a paginate, the run deadlocks. | Each item takes one place, a page none: four places, four items at once. | A hang. | `ConcurrencyPinsTest.thatJsonItemsTakesTwoThreadsForEachItem` |
| F20, C16 | Pages and items share the pool: held documents hold back the pages read ahead, and on one thread a page read ahead waits behind the items queued before it. | The limit of places (`data.collector.worker.threads`) counts items only: a page read ahead can be asked for beside the items of the page before it. The documents are still asked for in order on one place, and the points where pages are read ahead are those of today's engine. | The places are for items (one place for each item, and none for a page, so nothing waits for a place it cannot get). The entry limit is another thing (X9 below). | `ConcurrencyPinsTest.thatALargeReadAheadIsHeldBackByThePoolAlone`, `PaginationPinsTest.thatOnOneThreadAReadAheadPageWaitsBehindTheQueuedItems` |
| X26 | An `each` split with XPath fails with a `ClassCastException`. | It walks the XPath nodes. | A crash. | `ErrorPinsTest.thatAnEachSplitWithXPathFails` |
| K2 | A run starts the threads of its pool (`pool-N-thread-N`). | A run starts no platform thread of its own: its pages and items run on virtual threads. | No pool. | `LeftBehindPinsTest.thatARunLeavesNoThreadAndNothingBufferedHoweverItEnds` |
| X15 | A request that timed out is not cancelled; the next attempt runs beside it. | A request that is not waited for any more (a timeout, a stop, a failure) is aborted. The source sees the same requests, so the test passes on both. | A leak. | `RequestStatusPinsTest.thatARequestThatTimesOutIsNotCancelledAndTheNextAttemptIsSentBesideIt` |
| | `Worker.run()` returns the output context of the start node. | It returns an empty context. | The new engine has no execution context; no caller reads it. | none |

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
| C21 | The call of a page after the first reads its arguments from the response of the page before it. | `PaginationPinsTest.thatThePageCallReadsItsArgumentsFromTheResponseBeforeIt` |
| D6, E10 | A failure or a stop inside a paginate is wrapped in one `CompletionException`. | `ItemsFanOutTest`, `StopPinsTest.thatAStopOfAStreamedItemIsCanceled`, `StopPinsTest.thatAStopOfAPaginateCalledFromAFunctionIsCanceled` |
| W8 | An item stream waits for its items at each thousand, and a split by a query at each `data.collector.parallel.queueBuffer.threshold` when it is set. | `ConcurrencyPinsTest.thatJsonItemsWaitsForEachThousandItems`, `ItemsFanOutTest.thatBufferedFanOutWaitsAtEachThreshold` |

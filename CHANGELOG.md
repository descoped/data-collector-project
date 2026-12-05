# Changelog

All notable changes to Data Collector are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [4.0.0] - Unreleased

The modernisation of dc. It starts from 3.0.0 (the tag `base-4.0.0`) and breaks compatibility on purpose: what dc
can do is kept, and how a specification is written, the Java API, and names of configuration, endpoints and metrics
may change. Every such change is listed here.

### Added

- **The text language of specifications can be read.** The new module `data-collector-dsl`
  (`io.descoped.dc.dsl`) has a hand-written lexer and parser: `SpecificationParser.parse(file, text)` gives the
  syntax tree of a text (`io.descoped.dc.dsl.syntax`) and its mistakes, as `SyntaxDiagnostic`s with codes that
  start with `syntax.`, each with the file, the line, the column and the offsets. A string has the escapes `\"`,
  `\\`, `\$`, `\n`, `\r` and `\t`, so it can hold a body of several lines. The name of a header, a claim, a part or
  an entry of a store's state, which another system reads, may be a word or a string of plain text
  (`header "X-Api.Version" = "1"`); every other name is a word. The module stands alone: it depends
  on nothing but the JDK, and a caller that needs dc's `Diagnostic` maps a `SyntaxDiagnostic` to it. The tree keeps
  every comment and the blank lines between statements. The parser never throws for a mistake in the text, reports
  each mistake once and goes on, never shows the text of a string, a query or an expression in a message, nests
  blocks at most 64 deep and reports at most 100 mistakes. See
  [Specification language](docs/specification-language.md).
- **The text language has a formatter.** `SpecificationFormatter.format(file, text)` (`data-collector-dsl`) prints
  a specification in one fixed layout, whatever the layout of the text: two spaces per block level, one statement
  per line, the `=` of `var` lines lined up, and a blank line between functions. Every comment is kept, and a blank
  line where the author wrote one or more. A text with mistakes is not formatted: the result has its diagnostics and
  no text. It has no options. The rules are in
  [Specification language](docs/specification-language.md#formatting).
- **The model of a specification as an author writes it.** The new package `io.descoped.dc.api.model`
  (`data-collector-api`) holds it as plain records: a specification with its topic, headers, variables and
  identities, its functions (`Request`, and `Paginate` with one cursor), and the steps of a page (`Items` with one
  split and one key, `Store`, `Next`, `Call`, `Each`, `ProcessStep`, `Console`). The `toString` of a record never shows
  the text of a template, an expression or a query. `SpecificationDump.dump(specification)` prints a model as text,
  one line per record and per field. Nothing reads or runs this model yet: the engine runs the nodes of
  `io.descoped.dc.api.node`.
- **The text of a specification can be read into the model.** The new module `data-collector-dsl-model`
  (`io.descoped.dc.dsl.model`) has `SpecificationReader.read(file, text)`: it parses the text, turns it into the
  records of `io.descoped.dc.api.model`, and gives the model with a source map, or the mistakes. A mistake is a
  `Diagnostic` with the file, the line, the column and the offsets: the parser's, with its `syntax.` code, or what the
  model cannot hold (a name written twice, a second `topic`, a status code out of range, a paginate without `until`),
  with a `model.` code. The source map gives the place in the text of each function, step and field of the model. The
  start function is the first function in the text. The reader never throws for anything in the text and never shows
  the text of a string, a query or an expression in a message. The server reads the body of `PUT /tasks` with it.
  See [Specification language](docs/specification-language.md#reading-a-text-into-the-model).
- **The engine can run a specification written as text.** `Lowering.lower(model)` (`data-collector-core`, package
  `io.descoped.dc.core.lower`, not exported) turns the model of a specification into the nodes the engine runs, the
  same nodes the Java builders give, or gives what the nodes cannot hold as `Diagnostic`s with `lower.` codes, addressed
  so that the source map can point into the text. The tests read each of the 15 example texts and lower it, and
  every golden run runs from the text. See [Architecture](docs/architecture.md#specifications-and-nodes).
- **A model can be printed as text.** `SpecificationPrinter.print(model)` (`data-collector-dsl-model`) gives the
  text of a specification's model, in the layout of the formatter, and the text reads back to the same model, with
  the start function first. What the text cannot say (an id or the name of a variable that is not a name of the
  language, a name of a header with a control character, a line break in a query or an expression, a duration with
  a part of a millisecond, two identities with one id) is a `Diagnostic` with a `print.` code, and then there is no
  text. A message never shows the text of a template, an expression or a query. `Tokens` (`data-collector-dsl`)
  writes a text as a name, a string, an expression or a raw literal, and the name of a header, a claim, a part or a
  state entry as a word or a string, as the lexer reads it back. Nothing uses the printer yet.
  See [Specification language](docs/specification-language.md#printing-a-model).
- **The model of a specification is checked before it is lowered.** `ModelChecks.check(model)`
  (`data-collector-api`, package `io.descoped.dc.api.plan`) finds where the records of a model do not fit together,
  from the model's structure alone: a start or a call that names no function, a cycle of calls, a body signed by an
  identity the specification does not have, more than one `items` in a function, an `items` inside `items` or `each`,
  a `next` that is not directly in its function, a `store` that a call path reaches outside `items`, and `json-items`
  or `xml-items` anywhere but as the split of `items` directly in a request, and a header whose name is not a token
  of HTTP. Each is an error, a `Diagnostic` with a
  `check.` code at the step's address, with the call path where the finding depends on it. A function nothing reaches
  and two header names that differ only in case are warnings. `Lowering.lower` runs the checks first and lowers
  nothing when they give an error. The 15 example texts give no diagnostic. See
  [Specification language](docs/specification-language.md#checks-on-the-model).
- **A model dump.** `io.descoped.dc.api.ModelDump.dump(specification)` prints a built specification as plain text:
  one line per node and per property, in a fixed order. The nodes of each example specification, read from its text
  and lowered, have their dump as a golden file in `data-collector-core/src/test/resources/lowering`, so a change to
  how specifications are read, lowered or built shows as a diff.
- **A worker takes a built specification:** `WorkerBuilder.specification(Specification)`. The entry that takes a
  `SpecificationBuilder` builds it first.
- **A worker takes the model of a specification:** `WorkerBuilder.specification(io.descoped.dc.api.model.Specification)`,
  as `SpecificationReader` reads it from a text. `build()` checks the model, lowers it to the nodes the engine runs
  and compiles them, and refuses it with a `PlanException` when one of them finds an error. The server runs a task
  from the model of its text.
- **`Specification` shows what it holds:** `startFunctionId()`, `functions()` (the functions by id, in the order they
  were declared), `flowContext()` and `security()`.
- **`NodeWalker` visits the nodes a function reaches** (`io.descoped.dc.api.node.NodeWalker`), through the
  specification's function table: depth first, into the steps of an HTTP function, a `Parallel` and a `ForEach`, the
  targets of a `Paginate`, and the function an `Execute` names. Each function is visited once, known by its id.
- **`WorkerBuilder.processor(Class)`** registers a processor's class for a specification built in Java with
  `process(Class)`.
- **`Worker.services()`** gives the worker's services (the configuration, the content store, the HTTP client, the
  certificates, the processors) without an execution context.
- **`Value`, `Template` and `Expression`** (`io.descoped.dc.api.node`) mark text that the engine evaluates. A
  `Template` is text with `${...}` in it and gives text; an `Expression` gives a value. `Eval.expression()` and the
  expression of `WhenExpressionIsTrue` and the position of `AddContent` and `Publish` are an `Expression`; the URL of
  `Get`, `Post`, `Put` and `Delete`, the content key of `AddContent`, the text of a `StringBodyPublisherProducer` and
  the token of a `JwtTokenBodyPublisherProducer` are a `Template`. How each is evaluated is unchanged, but a `null`
  in a template stops the step (below).
- **A plan sits between the specification and the engine** (`io.descoped.dc.api.plan`). `Plans.compile(specification)`
  expands a specification from its start function along its `execute` calls into a tree of steps (`PlanStep`): each
  node at each place it is reached, with its flow steps, its parts (queries, conditions, validators, body, producers,
  response predicates) and, for an `Execute`, the function it calls as its child steps. A function reached from two
  places has two subtrees. Each step has an address (`StepAddress`): the function ids on the call path joined by
  `/`, then `#` and the step's index path, then the field of a part, as in `loop#0/fetch-page#1:splitQuery`. The
  compile gives its findings as `Diagnostic`s (a severity, a code, the address, the field, an offset range, a message
  and an origin), and no plan when one is an error: a start function the specification does not have
  (`specification.no-start-function`), an `execute` of an id that is no function (`execute.unknown-function`),
  functions that execute each other in a cycle (`execute.cycle`), and a plan of more than 100 000 steps
  (`plan.too-large`).
- **A check of a specification without a worker:** `SpecificationCheck.of(specification)`
  (`io.descoped.dc.core.executor`) compiles it in both passes and gives the diagnostics and whether one is an error.
  It builds no worker and opens no topic. `WorkerBuilder.build()` runs the same check. `SpecificationCheck.of(model)`
  checks the model of a specification first (`ModelChecks`) and lowers it, then compiles the nodes:
  `modelDiagnostics()` are those of the checks and the lowering, addressed in the model's terms, and
  `compileDiagnostics()` those of the compile, addressed in the terms of the nodes.
- **`POST /specifications/validate`** checks a specification without running it. The body is the text of a
  specification, as for `PUT /tasks`. The answer is `200` with `{"valid":...,"diagnostics":[...]}`, also for a body
  that does not read. It creates no task, opens no topic and sends no request, and needs authentication as every endpoint
  does.
- **The image checks specification files without a server:**
  `docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" --entrypoint java <image> @/opt/dc/check.args /spec.dc`
  runs the check of `POST /specifications/validate` on each file named and prints one line for each diagnostic, the
  file's path first and, where it is known, the diagnostic's place as `at <path>:<line>:<column>`, or
  `<path>: valid`. It ends with `0` when no file has an error, `1` when one has, `2` when a
  file cannot be read or none is named, and `3` when the check itself failed. A control character in a message is
  printed as text. It needs no configuration and no token, starts no server and works in all
  three images. The main class is `io.descoped.dc.server.CheckSpecifications`; CI runs it in each image.

### Changed

- **The Descoped libraries are at their latest releases**, and no dependency is a SNAPSHOT: rawdata-client 3.2.1
  (was 3.2.0-SNAPSHOT), service-provider-api 3.1.1 (was 3.0.1) and dynamic-configuration 3.2.0 (was 3.1.0).
  secrets-client stays at 3.0.0 and encryption-util at 3.0.1.
- **The server runs with JDK 27's preview features on.** `java` starts the server and the check of the image with
  `--enable-preview` (`docker/java.args` and `docker/check.args`, so all three images), and `build-and-run.sh` does
  too. Whoever starts the server's jars with a `java` of their own must give it `--enable-preview`. The build turns
  them on as well: javac, Javadoc and every test JVM. dc uses them only for structured concurrency
  (`StructuredTaskScope`).
- **The handlers are found from an explicit table.** `Handlers` maps each node type to its handler's constructor, and
  the document parsers to theirs. Start-up scans nothing and creates no handler by reflection. A node type without a
  handler fails with an `IllegalStateException` that names the type.
- Core no longer depends on ClassGraph.
- **A built specification is immutable.** A run writes nothing into it, so one `Specification` can be run many times,
  also by several workers at once. `FlowContext` is plain data: `headers()`, `variables()` and `globalState()` are
  unmodifiable maps in the specification's order. The worker registers a `SpecificationRun` in the run's services:
  the run's topic, the security, the specification's headers, variables and global state, and the variables given
  to the worker. The handlers read the
  specification there. How the specification's global state reaches a run is unchanged; its variables are
  evaluated when the run starts, and its headers are templates (below).
- **An `Execute` holds the id of its function.** The plan expands the call, so the function is the child step of the
  `Execute`'s step, and nothing looks a function up while the specification runs.
- **The engine runs plan steps.** `WorkerBuilder.build()` compiles the specification, and the worker runs the plan's
  root step. `Executor.execute` takes a `PlanStep`, each handler is made with its step and reads its node from it,
  and a handler runs a child (a step, a target, a query, a condition, a validator, a body, a producer, a response
  predicate, the function an `Execute` calls) by its child step. `Queries.from` and `Conditions.untilCondition` take
  the step of the query or the condition. What a run does, and the events the engine observers get, are unchanged.
- **A specification that does not compile is refused by `WorkerBuilder.build()`** with a `PlanException`, which
  carries the diagnostics and lists them in its message, one per line. A start function the specification does not
  have is one of them; before, it was an `IllegalStateException` (`Start function is incorrect!`).
- **An `execute` of an id that is no function, and functions that execute each other in a cycle, are refused by the
  compile**, with the diagnostics `execute.unknown-function` and `execute.cycle` at the step's address.
  `SpecificationBuilder.end()` builds them as written. Before, `end()` refused an unknown id with an
  `IllegalStateException`, and a cycle ended in a `StackOverflowError`. An unknown id or a cycle in a function the
  start function does not reach is no longer refused: it never runs.
- **`PUT /tasks` answers a specification it refuses with `400 Bad Request` and the diagnostics**, as JSON
  (`{"diagnostics":[...]}`, each with its severity, code, address, field, range, line, column and message), and
  creates no task. Before, it answered `500` with no useful body. An empty body is one diagnostic,
  `specification.empty`. A specification that names a processor (`process.unknown-processor`) or a certificate
  bundle (`security.unknown-bundle`) the server does not have is refused the same way.
  `WorkerService.createOrRejectTask` takes the model of a specification, and throws a
  `RefusedSpecificationException` with the diagnostics.
- **The server takes a specification as text.** The body of `PUT /tasks` and of `POST /specifications/validate` is
  the text of the [specification language](docs/specification-language.md), as UTF-8; JSON and YAML are not read.
  The text is read into the model, and a mistake of the text (`syntax.*`, `model.*`) is answered with the reader's
  diagnostics; otherwise the model is checked, lowered and compiled, and the answer holds every diagnostic, errors
  and warnings. A warning alone does not stop a task. No answer and no log line shows the text of the body.
- **The answer says where a diagnostic is in the text:** `line` and `column`, from 1, beside `range`. A mistake of the
  text is at its own place; a diagnostic of the checks on the model or of the lowering is at the part, step or
  function its address names; a diagnostic of the compile is at the function its address ends in. Both are `null`
  when the place is not known. See [REST API](docs/rest-api.md#the-diagnostic-object).
- **The example specifications are text:** `examples/specs/<name>.dc` and the server's `worker.config/page-test.dc`,
  in the specification language. The make targets of `examples` send them as the body of `PUT /tasks`.
- **A processor or a certificate bundle the worker does not have fails `WorkerBuilder.build()` with an
  `UnresolvedNameException`**, an `IllegalStateException` whose `code()` names which. Before, an unknown bundle was an
  `IllegalArgumentException`.
- `printConfiguration()` logs the specification as its model dump, not as YAML, with the value masked of every
  header, variable, state key, claim and URL query parameter whose name is secret (`ModelDump.dump(specification,
  masking)`). Before, the log held a literal `Authorization` value as the specification gave it.
- `BuildContext.of(Security)` gives the identities a node is built with; it replaces `BuildContext.of(Map, Map)`.
- **The node interfaces are data only.** A node has its properties and nothing that acts. `Base` has one member,
  `kind()`: the simple name of the node's record (`Get`, `JqPath`), which the node metrics use as their `type` label,
  as before.
- **A `Processor` has a second method, on plain values.** `process(Processor.Input)` is given the response of the
  function the `process` step is in and the variables the step sees (`Processor.Input`, a record, so it can grow),
  and returns the variables it sets as a map. The engine that runs the model calls it; today's engine calls
  `process(ExecutionContext)`, as before. Both methods are abstract, so a processor implements both, doing the same
  in each.
- **A `Process` names its processor and holds no class.** `processor()` is the name of the processor's provider, or,
  for `process(Class)` with a class no provider registers, the class's qualified name (before: its simple name). The
  worker resolves every name once, when it is built, among the `ProcessorProvider`s and the classes registered with
  `WorkerBuilder.processor(Class)`, and `build()` fails for a name that is neither. Before, the name was looked up when
  the step ran, and a class given to `process(Class)` ran without being registered. No name is turned into a class by
  loading it.
- **`printConfiguration()` is the one way to log the specification.** The server's key for it is
  `data.collector.print-specification` (before: `data.collector.print-execution-plan`); it logs the masked model
  dump of each task's specification.
- **Every node is a record** in `io.descoped.dc.api.node`, with the name its interface had. The flow nodes: `Get`,
  `Post`, `Put`, `Delete`, `Paginate`, `Sequence`, `NextPage`, `Parallel`, `ForEach`, `Execute`, `Process`,
  `AddContent`, `Publish` and `Console`. The queries, conditions, validators, bodies, identities and configuration:
  `JqPath`, `XPath`, `RegEx`, `Eval`, `Body`, `JsonToken`, `XmlToken`, `WhenVariableIsNull`, `WhenExpressionIsTrue`,
  `HttpStatusValidation`, `BodyContains`, `HttpStatusRetryWhile`, `BodyPublisher`, `BodyPart`,
  `StringBodyPublisherProducer`, `JwtTokenBodyPublisherProducer`, `JwtIdentity`, `Security` and `FlowContext`. The
  builders build them. Two nodes are equal when all their properties are equal; before, some were equal only to
  themselves (`Console`, `Eval`, `Body`, `JsonToken`, `XmlToken`, `StringBodyPublisherProducer`), `Get`, `Post`,
  `Put`, `Delete` and `Paginate` left out their id, `Get` its retry rules, and `Security` compared only its bundle
  name. Their lists and maps are unmodifiable copies, in the order given, and may hold `null`, so a change to a
  builder after `build` does not reach what it built (before, a `Get`, `Post`, `Put` or `Delete` shared its request
  headers with its builder). A state value of an `AddContent` is kept as the object it was given. The interfaces `Node`, `NodeWithId`, `Operation`, `Query`, `Condition`, `Validator`,
  `ResponsePredicate`, `BodyPublisherProducer`, `IdentityTokenBodyPublisherProducer`, `Identity` and `Configuration`
  are the families of these records. `Configuration` is a `Leaf`, as the nodes built from it already were. The
  families, `Base`, `Leaf` and `OperationPublisher` among them, are sealed: each permits exactly its records and
  sub-families, so no class outside `io.descoped.dc.api.node` can be a node.
- **The request headers of an operation are a map** of names to values (`Operation.headers()`), unmodifiable and in
  the order given, not a `Headers`. The handler adds them to each request it sends, evaluated as before.
- **A builder compares by identity.** The builders in `io.descoped.dc.api.node.builder` have no `equals`,
  `hashCode` or `toString` of their own: a builder is a tool, and what it builds is the value to compare. Before, two
  builders with the same settings were equal, and a builder printed its settings, URLs, header values and bodies
  among them.
- **Building an operation does not change its builder.** A `Get`, `Post`, `Put` or `Delete` built without a validator
  gets the default one (status 200) in the node it builds; before, `build` also added it to the builder, so the
  builder held it after the first build.
- **`Specification` is a record** (`id`, `name`, `flowContext`, `security`, `startFunctionId`, `functions`), created
  with its constructor. Its `toString` prints its id, name and function ids, never a node.
- **Accessors renamed:** `BodyContains.getQuery()` and `getEqualToStringLiteral()` are `query()` and
  `equalToStringLiteral()`; `BodyPublisher.getEncoding()`, `getPlainText()`, `getUrlEncodedData()` and `getParts()`
  are `encoding()`, `plainText()`, `urlEncodedData()` and `parts()`; the fields `name`, `filename`, `value` and
  `charset` of `BodyPart` are the accessors `name()`, `filename()`, `value()` and `charset()`; `JwtClaims.getClaims()`
  is `claims()`; `WhenExpressionIsTrue.identifier()` is `expression()`; `Paginate.variableNames()` and
  `variable(name)` are `variables()`, and so are those of `Parallel`; `Execute.inputVariable()` is
  `inputVariables()`.
- **A record that may hold a secret prints no value of it:** `StringBodyPublisherProducer`,
  `JwtTokenBodyPublisherProducer`, `BodyPart`, `JwtIdentity` and `Security` print their names and ids only, as
  `FlowContext` does. `Get`, `Post`, `Put` and `Delete` print their kind and id only, not their URL, headers or
  steps, `AddContent` prints its position, its content key and the keys of its state, not the state's values, and
  `Paginate` prints its id, the names of its variables and the ids of its targets.
  `Specification` and the run value `SpecificationRun` print ids, names and keys only. A collection a record is not
  given is an empty one.
- **`JwtHeaderClaims` and `JwtClaims` are values.** Each setter (`alg`, `x509CertChain`, `issuer`, `audience`,
  `timeToLiveInSeconds`, `claim`) gives a new instance and leaves the one it is called on as it was.
- **The handler of a node is found by its class**, since every node is a record. Metric labels and the health field
  of the start function are unchanged.
- **Expressions are compiled once per run, by one compiler.** The JEXL engine and its sandbox are in
  data-collector-core (`io.descoped.dc.core.el`), which exports the package to JEXL only; data-collector-api keeps the
  service interface `ExpressionFunctions` and no longer depends on JEXL. `WorkerBuilder.build()` compiles every text
  the plan's steps evaluate, and the specification's variables, once, and the threads of the run share what it
  compiled. A text of a step run without a worker is compiled when it is evaluated and is not kept. How each field
  is evaluated, and when, is unchanged by this; when the specification's variables are evaluated changed later
  (below). The message of a JEXL
  exception names the Java class and line that parsed the expression, which are now in core.
- The `ExpressionFunctions` providers are loaded when the worker is built, as the first expression is compiled.
  Before, they were loaded when the first expression was evaluated.
- **An expression ends at the `}` that closes it.** Braces inside an expression nest, and a brace inside a quoted
  string of the expression (`'...'`, `"..."` or in backticks) does not count, so `${ {'a': 1}.a }` and `${x == '}' ? 1 : 2}` are
  each one expression. The text after an expression is kept as it is written: `${id}}` gives the value of `id`
  followed by `}`. Before, an expression ended at its first `}`, and every `}` right after it was dropped, so `${id}}`
  gave the value of `id` alone.
- **A wrong expression refuses the specification when the worker is built.** `WorkerBuilder.build()` throws a
  `PlanException` with one diagnostic for each wrong expression in a text a step evaluates or in a variable of the
  specification: `expression.syntax` for an expression that JEXL does not parse or that is empty (`${}`), and
  `expression.unterminated` for a `${` that nothing closes. A diagnostic names the step's address, the field (such as
  `url` or `headers[Authorization]`), the offsets of the problem in the field's text, and shows the expression. A
  function reached from two places reports a wrong text once. Before, the worker was built, and an expression that
  did not parse failed the run when its step was reached; an empty `${}` and a `${` that nothing closed were kept as
  text in most fields and failed in the others. A text of a step run without a worker still fails when it is
  evaluated, now with an `ExpressionSyntaxException`.
- **The JWT grant evaluates no variable.** The issuer and the time to live of a `JwtIdentity` are templates over the
  run's variables as they are. Before, the producer took the current value of every variable of the run, also one a
  response gave, and evaluated it as a template, so text that came from outside could run as an expression, and a
  variable that was not text failed the grant with a `ClassCastException`. The examples' grants, which declare
  `clientId` and the time to live as `${ENV...}`, send what they sent.
- **The specification's variables are evaluated once, when the run starts.** Before the start function runs, the
  worker evaluates each variable of the `SpecificationContext` in the written order: a text that holds an expression
  becomes the value of its first `${...}`, with its type, and any other value is kept as it is. An expression reads
  the variables written before it with their evaluated values, the variables given to the worker, `ENV`, the
  functions and `contentStream` on the run's topic. The values are the variables of the run's first context, so every
  node sees them. A variable that fails fails the run before any request, with an `EvaluationException` that names
  the variable and shows no value. Before, a `Paginate` evaluated the variables each time it started, each over the
  written texts of the others, and laid them over its context, so they replaced a value the run had given a variable
  of the same name; every other node, a step before the first paginate too, used the written text. A paginate now
  lays no variable over its context. A `contentStream` resume mark in a variable is read once, when the run starts.
  The info log line "Evaluate global configuration variable", which a paginate start wrote for each variable, is
  gone.
- **A variable given to the worker is a value** (`WorkerBuilder.variable`). It is used as it is and never evaluated,
  also a text that holds `${...}`, and it wins over the specification's variable of the same name for the whole run;
  that variable is then not evaluated. Before, a paginate's start laid the specification's variable over it, and a JWT
  grant evaluated it as a template; when the specification had a JWT grant, the worker refused a variable given to it
  that held a wrong expression.
- **A query's text is never a template; a value reaches a query through a binding.** A `JqPath` and an `XPath` have
  `bindings`: each maps a name in the query to a variable of the run, and the query reads the variable's value as
  `$name`, with its type (in jq a text is a string, a number a number, a boolean a boolean, a JSON node itself and
  `null` is `null`; in XPath a text, a number or a boolean, and no `null`). In Java it is `jqpath(text).bind(name)` or
  `.bind(name, variable)`, the same for `xpath`. A bound variable the run has not set, and in XPath one that is `null`, fails the step with a message
  that names the binding and the variable. A `${` in the text of a jq or an XPath query refuses the specification when
  the worker is built (`query.template`), and so does a binding on the split query of a `ForEach`, or on a query under
  it, which is evaluated without the run's variables (`query.binding-out-of-scope`), and a binding whose name a
  query cannot read as `$name` (`query.binding-name`). Before, every `${...}` in a jq or
  an XPath text was filled as a template with the run's variables at each evaluation, and then the query was compiled.
  Moveit's example, whose query found the root folder with `"${rootFolder}"`, binds `rootFolder` instead and collects
  what it collected.
- **A query is compiled once, and a wrong one refuses the specification when the worker is built.** A jq query and a
  regular expression are compiled once per run, when the worker is built, and the threads of the run share them; an
  XPath expression is checked then and still compiled each time it is evaluated. A query that does not compile is a
  diagnostic `query.syntax` at the query's step, with the field `expression`, a message that names the language and
  shows the query and the library's problem, and the offsets where jq or the regular expression found it. Before, jq
  and XPath compiled the query at each evaluation, regular expressions were kept in a cache that never shrank, and a
  query that did not compile failed the run when its step was reached. A query of a step run without a worker is still
  compiled when it is evaluated, and a jq query or a regular expression that does not compile fails there with a
  `QuerySyntaxException`.
- **A null in a template stops the step.** When an expression of a template evaluates to `null`, the step fails with
  an `EvaluationException` that names the field and shows the expression, never a value, as in
  `The expression ${nextPage} in url is null: a null cannot be written into a text`. This holds for every template dc
  uses as text: the URL, a request header, a body text, a content key, a state value of an `AddContent`, and the
  issuer, the time to live and the token of a JWT grant. A URL, a header or a body with a null is never sent, and
  a content key or a state value with a null is never published. Before, the `null` became the text `null`, so a
  request asked `...?q=null` or sent `Bearer null`. A JWT time to live written as the text `null` is no longer a
  missing time to live: it is a text that is not a number. A log line that fills a template, the one a `Paginate`
  writes when its condition holds, still shows a `null` as `null`.
- **The specification's request headers are templates.** Each value of a header of the `SpecificationContext` is
  filled at each request, in the request's scope, as a value of the request's own headers is: a variable
  that changes gives each request its value, a header without `${...}` is sent as written, a `null` stops the step,
  and a secret header is masked as before. A wrong expression in one refuses the specification when the worker is
  built, with a diagnostic without an address and the field `headers[name]`. A header both the specification and the
  request have is still sent with both values, the specification's first. The headers given to the worker
  (`WorkerBuilder.header`) are values, sent as written, and only when the specification has none. Before, the
  specification's headers were sent as written, and a paginate laid them into its context's state.
- **The engine's events carry what a worker's health shows.** A `NodeEvent` has the id of the worker that runs the
  node. New events tell the rest: `runStarted`, with a `RunEvent` (the worker, when the run started, its start node,
  its topic, the HTTP timeouts, the size of its pool, the name of its certificate bundle, and the specification's
  headers with the values of secret headers masked); `runEnded`, with the outcome, when it ended and the failure;
  `attemptFailed` for each failed attempt of a request; `requestCompleted`, with how long the attempts of an HTTP
  node's request took; `paginateStarted`, with the prefetch threshold; `pageStarted` and `pageEntriesCompleted`;
  `positionsExpected` and `positionsCompleted`, with their counts; `positionsReleased`, with the first and the last
  position of the positions released in order (a `PositionEvent`); and `positionRead`, the last position of a topic
  read from the content store. An observer can be added to the engine for a while with
  `EngineObservers.instance().add(observer)` and removed with `remove`. The health output is unchanged.
- **A worker's health is built from the engine's events.** `HealthWorkerMonitor` is an engine observer of one worker,
  known by its id; the server adds it to the engine observers when the worker starts and removes it when the worker
  finishes. Core exports `io.descoped.dc.core.observer`, so that the server, and a test, can add one. The handlers
  and the worker no longer update it, and nothing registers it in the run's services. It is made with the worker's
  id and the content store's monitor: `new HealthWorkerResource(workerId, contentStore.monitor())`, added to the
  server's health with `HealthResourceFactory.addHealthResource(id, resource)`. Two values of the health output
  change. `start-function` is the kind of the start node (`Paginate`), where it was the name of a Java class
  (`io.descoped.dc.api.node.Paginate`). A worker's start position is the first position it published: when the
  first publish fails, it stays empty instead of naming the position that was not published.

### Removed

- `HealthResourceUtils.updateMonitorLastPosition`, which reached the core module's health monitor by reflection.
- `HealthResourceFactory.createAndAdddHealthResource(UUID, Class)`, which made a resource by reflection, and
  `FixedThreadPool.asThreadPoolInfo()`. The setters of `HealthWorkerMonitor` are gone: it is told by events only.
- The annotations `@Handler`, `@SupportHandler` and `@CompositionHandler` (`io.descoped.dc.api.handler`), and
  `Handlers.createCompositionHandlerFor`, which no handler used.
- `Node.configurations()`, the class `Configurations` and `SpecificationBuilder.GLOBAL_CONFIGURATION`: no node holds
  the specification's configuration any more.
- `FlowContext.globalContext()`, `Execute.target()`, `WorkerBuilder.getSpecificationBuilder()`, the public `Worker`
  constructor, and `WorkerBuilder.specification(NodeBuilder)`: a single node runs as a specification with one
  function.
- `Node.iterator()` and `Node.traverse(...)`: a node does not walk the specification.
- `Node.toPrintableExecutionPlan()`, the class `PrintableExecutionPlan` and `WorkerBuilder.printExecutionPlan()`.
- `Base.instanceOf`, `Base.cast` and both `Base.given`, and the class `AbstractBaseNode` that implemented them, and
  `NodeBuilder.FlowNode`, the base class of the flow nodes that implemented the traversal.
- `Console.log()`, which did nothing.
- `Process.processorClass()`.
- `Query.expression()` and `Condition.identifier()`: each record has its own properties, and `Body`, `JsonToken` and
  `XmlToken` have none (before, their expression was the text `void`).
- The node classes nested in the builders (`SecurityBuilder.SecurityNode`,
  `StringBodyPublisherProducerBuilder.StringBodyPublisherProducerNode`, and the package-private ones), and the base
  classes `NodeWithIdBuilder.FlowNodeWithId`, `OperationBuilder.OperationNode`, `LeafNodeBuilder.LeafNode`,
  `QueryBuilder.QueryNode` and `ConditionBuilder.ConditionNode`.
- `Specification.create(...)`.
- `io.descoped.dc.api.el.ExpressionLanguage`, and from data-collector-api `ELCast`, `ELConvert`, `ELContentStream`,
  `EvaluationException` (`io.descoped.dc.api.el`) and `EvaluateLastContentStreamPosition`
  (`io.descoped.dc.api.content`): they are part of the engine, in core.
- `AbstractQueryHandler.evaluateExpression(String)`, which filled a query's text as a template, and the cache of
  regular expressions of `RegExHandler`.
- The JSON and YAML form of a specification: a specification is no longer read or written as JSON or YAML.
  `Specification.deserialize`, the builders' `serialize()` and `serializeAsYaml()`, `NodeBuilderDeserializer`,
  `BuilderType`, `AbstractBuilder`, the Jackson annotations of the builders, `BodyPart` and `Headers`,
  `SpecificationContextBuilder.headerMap()`, `JsonParser.createYamlParser(...)` and the dependency on
  jackson-dataformat-yaml are gone.

### Fixed

- **The server works on a machine with one or two processors.** The run of a task, an integrity check, a recovery
  and the export of a topic to files (`data.collector.rawdata.dump`) each run on a thread of their own
  (`dc-worker-<id>`, `dc-integrity-check-<topic>`, `dc-recovery-<topic>`, `dc-rawdata-export-<topic>`). Before, they
  shared the JVM's common pool, which has one thread on a machine or in a container with one or two processors: the
  first task, or the export, which never ends, held that thread, and every task, check and recovery started after it
  waited for ever. `Worker.runAsync()` no longer uses the common pool.
- **A text that `cast` cannot turn into a number is no longer in the failure's message.** `cast.toLong`,
  `cast.toInteger`, `cast.toFloat` and `cast.toDouble` throw a `NumberFormatException` that says what the text is not
  (`The text is not a number of the type Long`). Before, the message was the JDK's, which holds the text, so a value such as a secret
  read from the configuration could reach a log or the health output through the failure.
- **A topic given to the worker is the topic of the whole run** (`WorkerBuilder.topic`). The worker opens its
  producers, reads the committed positions, evaluates the specification's variables (`contentStream.lastPosition()`
  and the others) and publishes on that topic. Before, everything a run read before its first node ran used the
  specification's topic, so a specification that starts with a paginate read its resume mark from the
  specification's empty topic, started over, and published every position again on the worker's topic.
- **A paginate reached through a `ForEach` has its page topic opened** before the run and closed when it ends, as a
  paginate reached any other way has. Before, the worker's traversal did not go into the steps of a `ForEach`: the
  producer of `<topic>-pages` was opened only when the store wrote the first page, after the run had read what was
  committed, and the worker did not close it when the run ended.
- **`GET /health` no longer fails while a task starts.** The server lists a worker before the worker has set its
  content stream's monitor, and a request in between ended in a `NullPointerException` (a 500). Such a worker does
  not count towards the service's status yet and is rendered without its content stream figures.
- **`PUT /tasks` creates its task on a worker thread.** When the body of the request came after the first read,
  Undertow handed it over on the connection's I/O thread, and the specification was read and the worker built there,
  which can block. The controller now goes to a worker thread first.

## [3.0.0] - Unreleased

Not released; its last commit on master is the tag `base-4.0.0`. The first version built from this repository. Until
2.x, every module was a repository of its own; they are now one Maven reactor with one version, and the old
repositories redirect here. 3.0.0 runs dc on the Descoped 3.x libraries, current dependencies and JDK 27. dc's own
behaviour stays as in 2.x, except for the changes the libraries force, listed under **Breaking**.

### Breaking

- **Secrets stay out of logs, exception messages, `/health` and manifests.** Secret headers (`Authorization`,
  `Proxy-Authorization`, `Cookie`, `Set-Cookie`, names containing `key`, `token`, `secret`, `signature` or
  `password`, and those named in the new `data.collector.secret-headers`) keep their names with masked values in
  `manifest.json`, in HTTP error messages and on `/health`. URLs in logs and messages have their query values masked.
  Bodies and documents are given by length and content type: HTTP errors, failed jq, XPath and regular expression
  queries, retries and `Parallel` errors. Failed expressions log variable names only, and the prefetch log masks secret-named variables. `/health?config` masks every
  value. Request paths in error messages are escaped. In 2.x all of these could carry tokens and credentials.
- **No metrics agent.** The engine reports to engine observers itself (see Added), so the ByteBuddy agents and
  everything that installed them are removed: `MetricsAgent`, `HttpClientAgent`, `ContentStoreAgent`,
  `HttpClientExporter`, `ContentStoreExporter`, `ExecutionWrapper` and the switch that would have wrapped every handler.
  A library user no longer calls `MetricsAgent.premain`; the metrics come with core. Core no longer requires ByteBuddy
  (it was `requires transitive`) or `java.instrument`, the image starts no `-javaagent`, and its regular runtime has no
  `java.instrument` (the debug runtime keeps it for diagnostic agents).
- **`io.descoped.dc` logs at `INFO`** in the image's log configurations (was `DEBUG`) and in the example profiles (was
  `TRACE`); `LOG4J_LEVEL` still sets it.
- **Every endpoint requires authentication**, `/ping`, `/health` and `/metrics` included. The authenticator is a
  provider chosen by `http.authentication.provider`; the built-in `bearer` (the default) accepts
  `Authorization: Bearer <token>` with the token in `http.authentication.bearer.token`. The server does not start
  without the token, or with one shorter than 32 characters. Other schemes are providers of `io.descoped.dc.application.spi.Authenticator`. 2.x had no
  authentication.
- **CORS is off by default.** `http.cors.allow.origin` was `.*` in the defaults files; without it the server now sends
  no CORS headers. Setting it turns CORS on, and preflights are answered before authentication.
- **Topic names in requests are checked:** the integrity check and recovery endpoints answer `400` to a `{topic}` or
  `toTopic` that is not a rawdata topic name (1 to 100 of `A-Z a-z 0-9 _ . -`, starting with a letter or digit). In 2.x
  `PUT /check-integrity/..` deleted the directory above the LMDB indexes.
- **The rawdata dump** writes each position and content key as one file name, percent-encoding anything but letters,
  digits and `. - * _`; in 2.x a position or key could name a path outside the dump directory. It does not start when
  `data.collector.rawdata.dump.topic` is not a topic name.
- **Expressions run in a sandbox** (Apache Commons JEXL 3.7.1, from 3.2.1). They can call only the methods of strings,
  numbers, booleans, `java.util` collections, `cast`, `convert`, `contentStream` and registered expression functions.
  `new(...)`, imports, pragmas, loops and scripts are off. A call of anything else gives `null`, as navigation through
  `null` does; in 2.x an expression could run any code with the rights of the process.
- **`ENV` holds only the configuration keys that start with `spec.`**, without the prefix: configure
  `spec.maskinporten.clientId` for `${ENV.'maskinporten.clientId'}`. In 2.x `ENV` was the whole configuration, secrets
  included.
- **A `Process` names its processor's provider** (`"processor": "<name>"`), registered as an
  `io.descoped.dc.api.ProcessorProvider`; `processorClass` is no longer read, so no class is loaded by a name from a
  specification. The Java DSL keeps `process(Class)` and adds `process(String)`.
- **TLS chains are verified.** A business certificate bundle's trust manager no longer accepts a chain that fails
  verification because its last certificate equals the bundle's own; in 2.x a man in the middle could use that. A
  server whose chain is not in the JDK's `cacerts` is trusted through the bundle's trust anchors: `trust.certificates`
  (a PEM file of CA certificates) in a bundle directory, or `data.collector.sslBundle.trustCertificates` (a secret)
  with Google Secret Manager.
- **Rawdata encryption fails closed.** Once any `rawdata.encryption.*` key is set, an unknown provider, only one of key
  and salt, a secret that is not found or an empty value stops the server; 2.x wrote content in clear. The recovery
  store's bypass flag `recovery.rawdata.encryption.credentials.ignore` is gone: recovery removes every
  `rawdata.encryption.*` key from its own store's configuration.
- **Prometheus client_java 1.x** (from simpleclient 0.16, whose line has ended). dc's metrics keep their names, labels
  and histogram buckets. Changed on `GET /metrics`:
  - the JVM and process metrics are client_java's `JvmMetrics`: `jvm_memory_bytes_*` is now `jvm_memory_*_bytes`,
    `jvm_memory_pool_bytes_*` is now `jvm_memory_pool_*_bytes`, `jvm_info` is now `jvm_runtime_info`, and
    `jvm_compilation_time_seconds_total` is new;
  - counters no longer have a `_created` series;
  - `name[]` also matches a metric's own name, and a match returns the whole metric, not only the named sample.
- **JDK 27:** dc is built for, tested on and runs on JDK 27 (class files of Java 27); 2.x ran on Java 17. The server
  image's runtime is Temurin 27, and its `java` allows native access for the class path (jffi) and lmdbjava's use of
  `sun.misc.Unsafe`, which JDK 27 would otherwise warn about.
- **Server image settings:** JVM options and system properties go in `JAVA_TOOL_OPTIONS`, which the JVM reads itself.
  The 2.x variables `JAVA_OPTS`, `PROXY_HTTP_HOST`, `PROXY_HTTP_PORT`, `PROXY_HTTPS_HOST`, `PROXY_HTTPS_PORT` and
  `ENABLE_JMX_REMOTE_DEBUGGING` and the script `/run.sh` are gone: give `-Dhttp.proxyHost=...` and the JMX options in
  `JAVA_TOOL_OPTIONS`. `Dockerfile-dev` is gone; the dev image is the debug variant, and `run-dev.sh` turns JMX on.
- **Message ids are UUIDv7**, as rawdata-client 3 gives them:
  - `ContentStreamBuffer.ulid()` is now `id()` and returns a `UUID`;
  - `io.descoped.dc.api.ulid` is replaced by `io.descoped.dc.api.ids.TimeOrderedIds`, whose order is unsigned;
  - worker ids, correlation ids and integrity report ids are UUIDv7 too. The integrity report keeps its `ulid` field
    name.
- **Storage:** rawdata-client 3 does not read data written by 2.x. The `postgres` provider uses three shared tables,
  and `filesystem` and `gcs` have a new segment layout.
- **Encrypted content** is written in encryption-util 3's ciphertext format 2, which encryption-util 2.0.1 cannot
  read. The key is still derived as in 2.x (PBKDF2-HMAC-SHA256, 65 536 iterations, a salt of any length).
- **Configuration is read once, at startup.** 2.x read environment variables and system properties again on every
  lookup.
- **Google credentials:** without a service-account key, the Google Secret Manager provider uses Application Default
  Credentials. 2.x used Compute Engine credentials only.

### Added

- **The `s3` rawdata provider** is in the server image, next to `filesystem`, `gcs` and `postgres`: topics in an
  Amazon S3 bucket (or an S3-compatible store), with credentials from the AWS default chain. It uses no AWS SDK. The
  examples have an `s3` setup (`docker-compose-s3.yml`, `profile/s3`, `make start-s3`).
- **Engine observers** (`io.descoped.dc.api.observer.EngineObserver`): the engine reports workers, node executions,
  requests and their retries, failed GET steps, completed pages, fanned-out entries and content store writes to every
  provider `ServiceLoader` finds. A `RuntimeException` an observer throws is logged once and never fails the engine; the events carry
  no headers, bodies or configuration values. An event that takes time returns an `Observation`, for a timer or,
  later, a span. Core's `PrometheusEngineObserver` records the client and content store metrics of 2.x, with the same
  names, labels and buckets, and new ones: `dc_worker_started`, `dc_worker_finished`, `dc_node_duration`,
  `dc_node_failure`, `dc_client_request_retry`, `dc_pagination_page` and `dc_parallel_entry`.
- **`data.collector.http.hostMapping`** sends the requests for an origin to another base URL, so a specification
  with absolute production hosts runs against a recorded or simulated source unedited; the manifest keeps the URL the
  specification asked for.
- **Golden runs in the test harness** (data-collector-testutils): `RecordedSource` serves recorded answers of a source
  on the test server, `StreamSnapshot` prints what a run published and compares it with a golden file, and
  `RefusingContentStore` makes a store fail at a named position, for resume tests. `RecordedSource.hold` holds the
  answers of one request line back until the test releases them. See the developer guide, *Recorded sources and
  golden streams*.
- **Simulated closed sources in the test harness** (data-collector-testutils): `Simulator` serves the sources the
  examples read but tests cannot reach on `/simulated/<source>/`, with made-up data, built from each source's public
  documentation where it has one: Maskinporten's token endpoint (`MaskinportenSimulator`), which verifies a JWT grant
  as Digdir documents it, Toll's declaration clearance feed (`TollSimulator`), and Skatteetaten's Folkeregisteret
  (`FregSimulator`: the event feed, persons and the complete extract, for offentlig med hjemmel and the Svalbard
  register), Skatteetaten's Sirius tax return sharing (`SiriusSimulator`: the event lists and the tax returns of
  both stages), Altinn 3 (`AltinnSimulator`: the Maskinporten token exchange, instances and their data), and MOVEit
  Transfer (`MoveItSimulator`: the password grant, folders, files page by page and their download). The Toll, FREG,
  Sirius, Altinn and MOVEit examples have golden runs against them, and the 2019 captures of Toll's
  feed, of FREG and of Sirius are removed from the samples. See the developer guide, *Simulated sources*.
- **One contract for every content store.** `ContentStoreContract` (data-collector-testutils) is what a content store
  does, as tests; the `rawdata` connector passes it on the memory provider, on the filesystem provider and with
  encryption on, and the `discarding` connector passes it too. `ContentStore.limits()` reports a store's limits as a
  `ContentStoreLimits` (data-collector-api): the longest position and the most one write carries, with
  rawdata-client's keys, defaults and way of counting, and the split and the check a store uses when it publishes.
  `ContentTopics` is the rule for topic names, and `BufferingContentStore` is what every store does the same way, for a
  connector to extend. See architecture, *Content store connectors*.
- **`io.descoped.dc.api.el.ExpressionFunctions`** and **`io.descoped.dc.api.ProcessorProvider`**: service providers that
  add functions to expressions and processors to `Process` nodes, each under a name a specification uses.

### Changed

- **In the Java builders a range of status codes has its own name:** `status().successRange(200, 299)` and
  `failRange(300, 599)`. `success(...)` and `fail(...)` are always lists of codes; with exactly two arguments they
  were a range, so `success(204, 404)` accepted every known code between. JSON and YAML are not affected.
- **A topic has one writer on the server.** `PUT /tasks` answers `409` to a specification whose topic, or page
  topic, a running task writes to. Both ran before, and the first to end discarded what the other had buffered.
- **An integrity check and a recovery exclude each other on a topic.** `PUT /check-integrity/{topic}` and
  `PUT /recovery/{topic}` answer `409` while the other reads or writes one of their topics, and a target topic has one
  recovery. A check could replace the index a recovery was reading.
- **An unknown path answers `404`.** A request is routed to the controller whose context path is its first path
  segment, exactly. Before, it went to the controller that sorted before it (`/zzz` reached the tasks), and a path no
  controller sorted before answered `400 Unsupported namespace`.
- **Without `data.collector.certs.directory` the server scans for no certificate bundles.** It walked its whole
  working directory for every task. A specification that names a bundle is refused then, as one whose bundle is not
  found.
- **A `WorkerService` is created without a `MetricsResourceFactory`,** which is removed (see Removed).
- **The `discarding` content store behaves as `rawdata` does, and drops the content.** It checks topic names, entry
  state and the limits of a publish (`rawdata.limits.max-position-bytes`, `rawdata.limits.max-publish-bytes`), refuses
  what `rawdata` refuses with the same exception, throws `ClosedContentStreamException` after `close()`, locks a topic
  for a publish, and has one stream and one monitor with real counts. Before, it took anything, its monitor counted
  nothing and reported every worker on it as down, its stream's last position was always null, and its builders and
  consumers answered null. What still differs is by design: no content to read back, no message ids, no encryption,
  no required configuration, and last positions that live in memory.
- **A content store refuses a publish it cannot make, before it writes.** A position with nothing buffered, or named
  twice in one publish, is refused with `IllegalArgumentException` and what is buffered stays buffered; `rawdata`
  failed half-way and left a `manifest.json` behind as the position's content. A document without a position, a
  content key, content or a request is refused with `NullPointerException` when it is buffered, and a refused entry
  (such as one with a state the manifest cannot hold) leaves no empty buffer behind.
- **`lastPosition` knows what the store has published as soon as the publish returns**, with every rawdata-client
  provider. A provider that buffers (the filesystem provider, for one) shows a position as the topic's last only once
  it is uploaded, so the last position stood still during a run there and moved with the memory provider.
- **Javadoc for api and core.** Every public element of their exported packages is documented, and Javadoc's doclint
  checks them in full (`missing` is no longer excluded).
- **`close()` of `ContentStore`, `ContentStream`, `ContentStreamConsumer` and `ContentStreamProducer`** throws no
  checked exception; every implementation already closed without one.
- **One reactor, one version.**
  - Every module has one version under `io.descoped.dc`, with a new BOM, `data-collector-bom`.
  - Artifact ids and JPMS module names are unchanged.
- **Descoped libraries on 3.x:**

  | Library | Version |
  |---|---|
  | service-provider-api | 3.0.1 |
  | dynamic-configuration | 3.1.0 |
  | secrets-client | 3.0.0 |
  | encryption-util | 3.0.1 |
  | rawdata-client | 3.2.0-SNAPSHOT (on the owner's request, until 3.2.0 is released) |

  rawdata-client 3.1 makes a message id unique in its topic: the same message again is ignored, a different one under
  a taken id is refused. rawdata-client 3.2 makes two guarantees in every provider: a publish that returned survives a
  crash of the process, and once a producer of a topic exists its last message holds everything published before, a
  crashed process's publishes included. The worker opens its topics' producers before it, or the specification's
  `contentStream` expressions, read what is committed, so a run resumed after a crash writes every position once. This
  assumes that on `filesystem` and `gcs`, `local-temp-folder` is on durable, persistent storage (a persistent block
  device such as AWS EBS or a GCE persistent disk, or a `PersistentVolume`). On ephemeral storage (EC2 instance store,
  the container's writable layer, `emptyDir`, `tmpfs`) the guarantees fall away, and positions that were not uploaded
  are silently lost. A crash of the operating system or the host, rather than the process, can lose up to
  `avro-file.sync.interval` bytes per topic that were not yet forced to disk. A recovery run repeated over the same
  source no longer duplicates the target's messages (on 3.0.1 the `filesystem` provider stored them twice and
  `postgres` failed on its key). rawdata-client 3.2 also limits, the same in every provider, a position
  (`rawdata.limits.max-position-bytes`, 2000 bytes in UTF-8 by default) and what one publish call carries
  (`rawdata.limits.max-publish-bytes`, 256 MiB by default, at most 512 MiB). dc publishes what one publish holds, the
  entries a page releases together or a recovery's batch of 1,000, in as many calls as the publish limit needs, so only
  an entry that is larger than the limit on its own is refused, as in 2.x nothing was. rawdata-client 3.2 also checks
  that one process writes a topic: a second dc server that publishes to it makes the first one's publishes fail, where
  before their entries were silently merged. On `postgres`, each topic has tables of its own, and connections can
  verify the server's certificate and host name (`postgres.driver.ssl-mode=verify-full`).

  Every other dependency is at its latest version. classgraph 6 (for JDK 25 and later) scans only the sources it is
  given and no longer loads classes: dc enables the class path and the module path, as 4.x scanned by default, and
  loads the handlers and health and metrics resources the scans find itself.
- **Configuration** keeps the 2.x rules on dynamic-configuration 3:
  - every class path match is read;
  - every `DC_` environment variable and every system property adds a key;
  - values are literal;
  - only `true`, in any case, reads as true.

  The secrets-client 3 key names are mapped internally, so dc's configuration keys are unchanged.
- **Server image**, `descoped/data-collector` on Docker Hub, in three variants from one `Dockerfile`:
  - regular (`X.Y.Z`, `latest`), with a shell (busybox); distroless (`X.Y.Z-distroless`), no shell and no program but
    `java`; debug (`X.Y.Z-debug`), with the JDK's diagnostic tools;
  - Temurin 27 linked with `jlink` to the modules dc uses, on distroless Debian 13 (glibc), for `linux/amd64` and
    `linux/arm64`, every base pinned by digest;
  - runs as user `dc` (uid 10001); `java` is the container's process, started with `/opt/dc/java.args`;
  - only runtime jars, with no test jars or mock API, split between module path and class path the way the tests run;
  - JMX remote is off in every variant.
- **Releases** are the server images, pushed to Docker Hub with an SBOM, the provenance of the build and a cosign
  signature by `release.yml`, which the owner starts by hand; it also tags the version and makes the GitHub release.
  No jar is released.
- **PostgreSQL 18** in the compose setups. `init-db-and-user.sql` makes `rdc` the owner of its database, which
  PostgreSQL 15 and later require.
- **SNAPSHOTs** are published from CI to `https://maven.descoped.io/` (Descoped's AWS CodeArtifact repository, no
  credentials to read): `X.Y.Z-SNAPSHOT` from `master`, `X.Y.Z-<branch>-SNAPSHOT` from a branch run by hand.
- **No Maven Central publishing.** 3.x is not published to Maven Central, and the POM has no profile for it.
- **brreg updates example** (`enhetsregisteret-updates-spec.json`): a deleted entity's 410 Gone is a success, and its
  body (`organisasjonsnummer`, `slettedato`) is stored as the event. Before, the collection stopped at the first
  deletion in the feed.
- **Documentation** is Markdown in `docs/`, revised for 3.0. The examples (compose setups, profiles, specifications)
  are in `examples/`.
- **SonarCloud findings** (bugs, vulnerabilities and code smells), module by module:
  - a thread interrupted while it waits keeps its interrupt flag when the wait ends in an exception, and an
    interrupted worker (one being stopped) no longer retries a failed HTTP request;
  - errors that were a plain `RuntimeException` are a subclass of it (`IllegalStateException`,
    `IllegalArgumentException`, `UncheckedIOException`), so a caller that catches `RuntimeException` still does;
  - two specification builders are equal only when their URL (`get`, `post`, `put`, `delete`), identity id or string
    body is equal too;
  - a temporary file for a response body is for its owner only: `rw-------` with POSIX permissions, otherwise
    (Windows) an ACL with one entry, for the user running dc;
  - `HttpClientExporterTest`, which calls www.google.com, is a `live` test.

### Removed

- The OkHttp client delegates. They were never registered, so they never ran.
- The Kafka targets and profile in the examples: rawdata-client 3 has no Kafka provider.
- The production variants of the example specifications, and the scripts tied to one organisation's infrastructure.
- The AsciiDoc documentation and its PlantUML build.
- The unused `docker/entrypoint.sh`, which the image never copied.
- `CryptoUtils` (data-collector-api), an MD5 helper that nothing called.
- Dead code in data-collector-core: `Executor.instanceOf`, `HttpRequestTimeoutException`, and `PostHandler`'s lookup
  of an identity named `some-prop`.
- Dead code in data-collector-server and data-collector-server-base: `MetricsResourceFactory` with the interface
  `io.descoped.dc.api.metrics.MetricsResource` (a class registers its metrics with the Prometheus registry itself),
  `Server`'s debug switch `ConfigurationOverride` with `IntegrationTestProfile` and
  `application-integration.properties`, and the controllers' dispatch from an I/O thread, which never ran: the
  authentication handler has moved every request to a worker thread.
- FreeMarker from the server: `FreemarkerTemplateEngine` served only the test harness's mock data, and is now in
  data-collector-testutils. The image no longer ships the FreeMarker jar.
- Three `requires` of `io.descoped.dc.server` that its code does not use: `jul.to.slf4j`, `io.github.classgraph` and
  `java.net.http`.
- Dead code in data-collector-api: `Parallel.publish` (the property `publish` of a `Parallel`, which the engine never
  ran; a publish step goes among the pipes), `HttpStatusRetryWhile.bodyContains`, `ContentStreamCursor` and the
  cursor argument of `ContentStream.consumer`, `InstanceCache`, `ReturnVariablesState`, `@ConfigSetter`, the
  `Authentication` enum, `Specification.create` without configurations, `BuildContext.isEmpty`, and six nested base
  node classes that nothing extended.

### Fixed

- **A page the iteration limit cuts is not committed.** When `stopAtNumberOfIterations`, or `MAX_NUMBER_OF_ITERATIONS`
  in a specification's `globalState`, ended a run in the middle of a page, or before its first entry, the page was still
  written to `<topic>-pages` as complete. A resumed run then skipped the entries of that page that were never
  published. Such a page is now left uncommitted, like a page a stopped task leaves, and the next run writes the rest
  of it.
- **A worker closes what it opened.** A worker built without a content store makes one and now closes it when it
  ends, so a second worker on the same topic in the same JVM is no longer refused as a second writer by
  rawdata-client 3.2 (the live sample tests failed this way). Each `build()` makes its own store; a store given with
  `contentStore(...)`, such as the server's shared one, is never closed by the worker. The producer of
  `<topic>-pages` is now closed with the topic, and the topic is closed once (it was closed twice on success).
  `keepContentStoreOpenOnWorkerCompletion(true)` leaves both topics, and a store the worker made, open as before.
- **A failing `Parallel` entry outside a `Paginate` fails the worker** (#24). Nothing waited for those entries, so the
  worker completed while they ran and their failures were lost (and an entry still running 5 seconds after the start
  node returned was interrupted when the thread pool shut down). The worker now waits for every entry it started and
  fails with the first failure, as inside a `Paginate`.
- **Stopping the server cancels the running tasks** (#45) and waits for them, at most
  `data.collector.worker.stop.timeoutInSeconds` (30), before the content store is closed; it stopped none and closed
  the store under them. A task's future no longer fails with a `NullPointerException` when the task succeeds.
- **Data races** (#46): the contexts of a worker no longer copy its shared global state onto itself from every thread,
  the global state is synchronized, and `/health` reads the workers' health resources under the lock that guards them.
- **Each worker counts its own `Parallel` iterations** (#66). The counters behind `stopAtNumberOfIterations` and the
  queue buffer's page log were static, shared by every worker in the JVM: a worker's limit counted the entries of
  every other worker, and a second worker after a limited one published nothing. `ParallelHandler.countNumberOfIterations`
  is gone; `ParallelHandler.Counters` is registered in each worker's services.
- **One integrity check or recovery per topic** (#67): two `PUT /check-integrity/{topic}` (or `PUT /recovery/{topic}`)
  requests that raced could both start, the integrity check deleting and opening the same LMDB directory twice. The
  topic is now claimed before anything starts, and the request that loses gets 409 Conflict.
- **An integrity check's buffer pool fails at once when it is empty** (#68), instead of waiting about 26 seconds for a
  buffer that no other thread can release.
- **A stopped worker closes its topic on an interrupted thread.** The rawdata content store took the topic's lock
  interruptibly in `closeTopic`, so a worker whose thread was interrupted while it waited for its pool failed in its
  `finally` before its producer was closed, and what the producer held stayed in `local-temp-folder` until the next
  start. The lock is now taken uninterruptibly, and the interrupt flag is kept.
- **A refused publish no longer loses its positions** (#78). The run went on publishing the positions that completed
  after it, so a run resumed after the topic's last position started behind the refused ones and never wrote them. Once
  a publish fails, the run now publishes nothing more and fails, and a resumed run writes the refused positions. A
  publish is refused when a position or a publish call is over rawdata-client's limits, or while an Avro provider's
  store is unreachable and its uploads are held back.
- **A page is no longer fetched twice** (#75). When a page completed, the next page was scheduled and only then
  recorded as the last page; if it ran first and started the next prefetch, that prefetch chained on the completed
  page and fetched the same page again, so its entries were published twice. A page is now recorded and queued before
  it can run.
- **The stream is durable, and a committed position is never written again** (#71, #72).
  - **Lost entries:** a page was committed to `<topic>-pages` when it was fetched, before its entries, and prefetch ran
    several pages ahead. A specification that resumes from the page topic skipped the entries of those pages: 28 of
    3,000 were lost in a test that stopped a worker three times. A page is now committed when it is complete. A page
    in flight, a failed page and an empty page are not committed, so the empty page at the head is no longer written.
  - **Repeated pages:** a resumed run wrote the page in flight at the stop again, and a run resumed on its last page
    wrote that page's entries again. At start a worker now reads the last committed page and entry, and writes neither
    again; a last page that has grown since still gets its new entries written.
  - **Stale content:** a stopped run's buffered content stayed in the content store, and a later run of the topic
    could publish it. A worker now discards it when it ends. `ContentStore` has `discard(topic, positions...)` and
    `discard(topic)`.
  - **Discarding store:** it keeps the last position per topic, pages included. Before, `lastPosition` returned the
    last entry for every topic.
- **Positions are published in order whatever the content store locks** (#69). The reordering of completed positions
  handed a released run on after leaving its lock, so two threads could publish their runs in reverse order. The rawdata
  store's topic lock hid it; with the `discarding` store, the default, the last position could end below the real one.
- **`http.port=0` reports the port the server got** (#62): `UndertowApplication.getPort()`, the startup log and the
  health output give the ephemeral port the listener is bound to, not 0. The test servers of data-collector-testutils
  use this: they bind port 0 instead of probing for a free port between 9000 and 9499 and binding it later, which
  could fail with `BindException` when another process took the port in between.
- **The integrity check runs to the topic's last message** (#60). It stopped at the first message with the last
  message's position, so a topic whose last position also occurs earlier, as a duplicate, was checked only up to
  that occurrence. Recovery then could find no duplicate to recover to and failed with a `NullPointerException`; it
  now fails with a message that says so.
- **The worker history on `/health` keeps the latest 25 workers** (#56). Once full, it dropped the newest entry
  instead of the oldest, so it showed the 25 oldest workers and the latest one, and it held 26.
- **A `Process` fails when its output lacks any required variable** (#57). It failed only when the output had none of
  them, so a `Process` without required outputs always failed and one with several passed when one was present.
- **The `Execute specification` log of a node is YAML**, as for a specification; `NodeBuilder.serializeAsYaml()` gave
  JSON.
- **The client and content store metrics are recorded** (#25). 2.x's agent used ByteBuddy `MethodDelegation`, which
  could not define its helper classes on JDK 27, so no `dc_client_*` or `dc_content_stream_*` metric was recorded.
  They now come from the engine observer, which wraps the client and the content store a worker uses.
- **Recovery closes its own producer and consumer** (#31): the producer of the target topic and the consumer of the
  source topic; it closed them under each other's topic, so neither was closed.
- **The rawdata dump stops on the first `stop()`** and waits for its exporter (#32); it waited only on a second call.
- **`GET /check-integrity` lists each job once** (#33); a completed job still held in memory was listed again for
  each job on disk.
- **Response predicates decide the outcome** (#28): a status listed with predicates is a success when one of them
  holds, and a failure otherwise. In 2.x the status was accepted whatever the body held.
- **`QueryXmlToken` gives entries** (#26): each child element of the root, streamed with StAX, with the root's
  namespace declarations. Its token reader was empty, so a `Sequence` or `Parallel` split with it gave nothing. A
  document with a DOCTYPE fails, as with `QueryXPath`.
- **`data.collector.http.request.napOnRetryInMillis`** is the pause between attempts (#23); it was read from the value
  of `data.collector.http.request.retryCount`.
- **A retried request with a body streamed to a file** receives its body (#47): each attempt gets a new handler of the
  file, and the abandoned attempt is cancelled and writes no more. A request in the steps of a request that streams to a
  file reads its own response; it used to take over the outer request's file handler.
- **`convert.utcDateToEpoc(value)`** converts its argument (#30); it returned the epoch second of
  `2020-10-05T00:00:00Z` whatever it was given.
- **`HttpStatus.okCodes()`, `redirectionCodes()`, `clientErrorList()`, `clientErrorCodes()` and
  `serverErrorCodes()`** return their codes (#29); every call threw `ClassCastException`.
- **`ExecutionContext.globalStateIfAbsent`** stores the supplier's value and returns the value held for the key (#44);
  it stored the supplier itself.
- **An `OPTIONS` request is sent as `OPTIONS`** (#27), not as `GET`.
- `start-collector.sh`: setting an HTTPS proxy no longer drops the HTTP proxy.
- `-XX:+EnableJVMCI` is no longer passed. Temurin has no Graal compiler, and JDK 27 rejects the option.
- jffi's classes and its native libraries are the same version.
- `build-and-run.sh` loads LMDB's native bridge on macOS, including Apple Silicon.
- `worker.config/page-test.json` is in the current specification format.
- The filesystem example setups pass their log4j2 file with `-Dlog4j2.configurationFile` in `JAVA_OPTS`. They used
  to set `LOGBACK_CONFIGURATION_FILE` to a logback file, and that variable has no effect: log4j2 is already configured
  when the server reads it.
- **A response refused on every attempt fails the function, with `retryWhile` too.** With a `retryWhile` rule, a
  response that failed validation on each of the attempts was returned as if it had passed, and its steps ran on it:
  in the two FREG bulk examples a person document refused three times was stored as content. The function now fails
  with `No response received`, as it does without the rule.
- **`No response received` has a cause**: the failure of the last attempt (an error, or the validator's refusal with
  the status). It had none, so the run's failure did not say why.
- **The first step that fails ends its function.** The steps after a failed step used to run on what it left, and
  only the first failure was reported. An end of stream from `Sequence` (a page with no entries) ends the steps too,
  and marks the last page; it is not a failure. The steps after the sequence used to run on the empty page.
- **Every observer that started hears that the run ended.** When a start observer threw, no observer was told, the
  engine counted a start without a finish, and the server kept the specification id as running until it was restarted.
  An observer that throws at the end no longer keeps the others from hearing it.
- **A worker closes its HTTP client when the run ends**, so the client's threads and connections do not outlive the
  run. `Client` has `close()`; it aborts requests still in flight.
- **A certificate bundle that is neither PEM nor PKCS#12 is not added.** It was logged as skipped and added with its
  passphrase only.
- **A failed XPath query no longer puts the document in its message.** The message names the expression only; a
  value of a type the query cannot read is named by its class.
- **`requestHeaders` of a `Post`, a `Put` and a `Delete` are read from JSON and YAML and sent.** They were written
  and never read, so a header set in a specification file went nowhere.
- **A response with a status code dc does not list (429, for one) is reported as any refused response.** The report
  itself failed with `HttpStatusCode is not supported`. `HttpStatus.find(int)` answers without throwing.
- **Reading a specification leaves the shared YAML mapper as it was.** Every read registered one more module on it,
  so the server's mapper grew with every `PUT /tasks`.
- **The body of `PUT /tasks` is read as UTF-8.** It was read as ISO-8859-1, so a specification with characters outside
  ASCII reached the engine damaged.
- **A completed integrity check is read after a restart.** `GET /check-integrity/{topic}` and `.../full` answered
  `500` for a check an earlier server had made; the summary and the duplicates are now read from the check's files.
- **The integrity check index takes positions of more than 127 bytes.** The length was written as one signed byte, so
  a longer position was read back as garbage. A position the index cannot hold is refused with a message.
- **A recovery that fails reports `FAILED`.** Its summary showed `COMPLETED`.
- **The server waits for the integrity checks and recoveries it stops,** up to
  `data.collector.worker.stop.timeoutInSeconds` each, before it closes the stores. They were only asked to stop.
- **`dc_application_uptime` is the time since the server started,** read at each scrape. Nothing set it.
- **`PathPredicate` has an ordering** (index, method, path element). `compareTo` compared the results of two
  comparisons with each other.

## 2.x

2.x was released per module from the separate repositories. Their tags are kept here with the repository name as
prefix, for example `data-collector-api/2.0.4`.

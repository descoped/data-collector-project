# The landing page

The landing page (`site/content/landing/home.md`) is a tour of what dc does, not a sales poster. A visitor should
leave knowing what dc can collect, what it guarantees and how to start, and should have seen enough of the language
to judge it. Every claim is a fact with a link to the page that explains it.

The page's build (fields, `##` sections, pairs, thirds, code beside text) is in the krantho skill's
`references/landing-page.md` and `site-architecture.md`. This file says what dc's page holds.

## What the page is

- **The hero** says in one plain sentence what dc does and shows one whole fictional specification beside it. Today:
  "Collect data from APIs and web sites" and "Describe an API or a web site in a short specification. Data Collector
  reads it, stores each entry once and in order, and picks up what changed on each run." It names neither AI nor any
  product. Its actions are Get started and Read the concepts. The line above the headline (`eyebrow`) names what sets
  dc apart, today "Checked before it runs, resumed after it stops", never the license, which the footer carries
  (owner's decision, 2026-12-13).
- **Then the tour,** one row for each capability or pair of capabilities. Each row has:
  - a heading that names the capability;
  - two or three factual sentences: what it does and what dc guarantees;
  - a real snippet of the language, a command with its answer, or an SVG figure;
  - a link to the page that owns it.
- **It ends with** "When it fits" and "When it does not" (facts, including what is not finished), then the links to
  start.
- **What it never has:** testimonials, logo walls, slogans, benefit claims without a fact, an image of code, a real
  organisation's data, a version of dc. It does not promote SharePoint until the connector has run against a real
  tenant.

## The capabilities the tour covers

Together the rows show the whole of dc. The list comes from the product inventory in the dossier. A row may cover two
items when they read naturally together, and the owner decides the final rows and their order.

| Area | What the row shows | Owner page |
|---|---|---|
| A whole specification | the Acme orders feed, beside the hero | Getting started |
| The collection modes | api, crawl, journey and connector in one view, each with a short snippet or the modes figure | Concepts |
| Paging and later runs | feeds paged by page, cursor or link; `carry`; `restart when status 410`; a recrawl | Collecting from an API |
| Every entry once, in order | the stream's guarantees and resume after any stop, with the figure | Concepts |
| What is stored | the raw answer and its manifest: URL, status, headers (masked), size, SHA-256 | Concepts |
| Queries | jq, XPath, regex and CSS, each a one-line example | the language reference |
| Logins | by requests, OAuth with its grants and client proofs, DPoP and certificate-bound tokens, FAPI 2.0, a person's login in a browser | Logins |
| Gentle with every host | caps, budgets with costs, busy and blocked signals, one budget shared by several servers | Being gentle with hosts |
| Secrets go only where you send them | credentials bound to origins, secrets in guarded memory, the address guard, encrypted topics | Security |
| Checked before a request is sent | the check with its line, column and code; a dry run of one page | Collecting from an API |
| Start from the API's own document | the OpenAPI reader and the OData reader write a draft with comments | Drafting from an API document |
| Run it as a server | the image, the REST API, health and metrics, storage on disk or in a cloud bucket | Running dc |
| Build on it | plug-ins of ten kinds, the SDK, the test kit, embedding in Java, the VS Code extension | Developing with dc |
| Run it on your machine | the commands that start it and run the Acme example (signed off 2026-12-09) | Getting started |
| When it fits, when it does not | facts, including what is not finished | Roadmap |

## How a row is written

- **The heading** names the capability in plain words, in sentence case: "Gentle with every host", "Every entry once,
  in order". It is not a slogan and not a question.
- **The first sentence** says what dc does. The second says what it guarantees or how it is controlled. A third, if
  needed, says where it is unfinished.
- **The snippet** is the smallest whole thing that shows it: a few lines of a specification, a request and its
  answer, a figure. It is fictional and checked like every example ([examples-and-figures.md](examples-and-figures.md)).
  On a desktop it fits without wrapping (measure it).
- **The link** goes to the owner page, with words that say where it leads ("How limits work", not "Learn more").

## Claims that need exact words

A short claim is easy to make too strong. These were too strong on the page of 2026-12-13. Say them this way, and
check each against the code again when it changes:

- **Resume:** a run that stopped asks again for the page it stopped in, and skips the entries it already stored. It
  does not start "after the last complete page".
- **Each entry once:** a position dc stored is never stored again, also after a resume. What a source that lists one
  item twice gives is read in the code before it is claimed.
- **Up to date on each run:** only when the specification says how: a delta link, a carried value, a change feed or a
  recrawl. Without one, a later run sees what the source lists now.
- **`Retry-After`:** honoured up to a bound the operator sets (`data.collector.http.retry-after.max`).
- **The address guard:** a metadata address is refused even for a host the specification writes.

## Building it

The page is built one section at a time, each built, checked and measured before the next. The owner reads it on the
published site, and their comments come back as work. The dossier's site plan records each section's state
(`drafted`, `built`, `done`) and what the owner said.

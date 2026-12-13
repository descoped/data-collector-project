# Examples, tables and figures in dc's docs

How an example, a table and a figure are made, so each one helps the reader and stays true.

## Contents

- [Fictional examples](#fictional-examples)
- [What examples run against](#what-examples-run-against)
- [Checked examples](#checked-examples)
- [Code blocks](#code-blocks)
- [Tables](#tables)
- [Figures](#figures)

## Fictional examples

A reader learns dc better from an example about nothing in particular than from one about a real register they do
not know. A fictional example also never goes stale when a real source changes, and never shows a real organisation's
data.

- **The organisation is Acme.** A second organisation, where one is needed, is Example Organization.
- **Hosts** are under the domains reserved for examples (RFC 2606 and RFC 6761):

  | Host | Stands for |
  |---|---|
  | `api.example.com` | Acme's API: orders, customers, an export job |
  | `www.example.com` | Acme's web site, for a crawl |
  | `login.example.com` | Acme's OAuth issuer |
  | `files.example.com` | where a download or a redirect leads |
  | `api.example.org` | a second organisation's API |
  | `*.test` | a host that exists only in a compose setup |

  Not `example.no`, `example-bank.no` or any other name that someone could register.
  The docs use these hosts even where a test's specification names another (core's `extract-job` uses
  `api.acme.example.com`): a test is not a reader's example.
- **Addresses** are from the ranges reserved for documentation: `192.0.2.0/24`, `198.51.100.0/24`, `203.0.113.0/24`
  and `2001:db8::/32`. Loopback (`127.0.0.1`, `localhost`) where a command runs on the reader's machine.
- **Names in the data** describe the data: topics such as `acme-orders`, specification ids such as `AcmeOrders`,
  fields such as `id`, `status`, `updatedAt`. No person's name, no real identity number, no real company.
- **One example grows through the docs.** The Acme orders feed of Getting started is the one Concepts explains. The
  guides add to it: a login at `login.example.com`, a carried value, an export job by a journey, a crawl of
  `www.example.com`.
- **Real sources stay in their place.** A real register, company, tenant or issuer appears in an example only in the
  Collectors section and in the reference of a product-bound plug-in such as SharePoint, whose real hosts its
  readers need. Even there, a tenant is fictional (`contoso`, Microsoft's own example name, is fine).
- **The specification at the hero of the landing page is fictional too:** a whole Acme specification that passes the
  check.

## What examples run against

Every command and request a page shows was run, and the answer shown is the answer it gave. An example host does not
answer, so the docs run against a stand-in:

- **The Acme stand-in** is `examples/compose/acme/` (nginx serving files, with its README), started beside dc by
  `just up acme` (`data-collector-server/compose.acme.yaml`). It answers as three Acme origins would:
  - `api.example.com`: the orders feed in three pages, the customers, an export job (`POST /exports`, then
    `GET /exports/<id>` until it is done, then its file of every order), the same orders under `/v2/orders`,
    which require the token of `login.example.com`, reports that answer `429` with `Retry-After` and partners that
    answer `451`, for the host limiter;
  - `www.example.com`: a small web site for a crawl, with `robots.txt` (one disallowed folder), `sitemap.xml`, a
    page with `noindex`, a link out of scope and one redirect;
  - `login.example.com`: an OAuth issuer with RFC 8414 metadata and a token endpoint for the client credentials
    grant, the client proven by a client secret that the setup gives dc.

  The setup points each origin at it (`data.collector.http.host-mapping`; a mapped origin passes the address guard
  without being resolved, so no address needs allowing). The specification keeps the `https` origin, so what the
  reader sees is what they would write. Its specifications are files there, one for each thing the guides
  show (the README's table lists them), and a page shows them byte for byte; its API documents for drafts
  (`acme-openapi.yaml`, `acme-metadata.xml`) are there too. A page that needs a text of its own (a task slow
  enough to watch, a fault) adds it to the stand-in's folder as a file, with its run in the README, rather than asking
  the reader to save a copy. The README has the command and the real output of
  a run of each.
- **What the stand-in cannot show** runs elsewhere, and the page says where: a crawl through the browser uses
  `examples/compose/crawl` (the host mapping reaches dc's own client, not the browser), a journey in a browser
  `examples/compose/journey`, and a connector that is not in the image (`catalog 1`) a test of the test kit, whose
  output the page shows and names. A guide may restart the stand-in (`docker restart dc-acme-1`) to show what dc does
  when a source forgets, such as an export job that is gone.
- **Getting started runs against it,** and so does every guide that shows an answer. A reader can repeat each step on
  their own machine. When a guide needs more of Acme than the stand-in answers, add it to the stand-in first, then
  write the page from what it answers.
- **A page that shows output** names the command that made it, once, and links to "How the examples were run" in
  Getting started for the rest.
- **Real output, shown honestly:** an answer is shown as it was printed. Leave out what would mislead or go stale,
  with a command that does it in plain sight (`jq 'map(.metadata)'`) or a sentence that says what was left out:
  headers such as `Date` and `Connection`, and fields that carry dc's own version (`User-Agent: data-collector/...`),
  since a page names no version of dc. A failure's cause is shown by its message; the Java class in front of it is
  left out on a page of Using dc, which names no class. Validators such as `etag` and `last-modified` differ from run to run; say so
  once, in "How the examples were run".

## Checked examples

An example that stops working misleads more than no example. So every ` ```dc ` (and ` ```dcl `) block of
`docs/`, `plugins/*/docs/`, `collectors/*/README.md` and the landing page is read by a test, `DocsExamplesTest`
(data-collector-integration-tests, package `io.descoped.dc.integration.docs`), in the language of every feature dc
has, the plug-ins' and the test providers' among them. Each block is one test, named by its page, the line of its
fence and its kind, and a failure gives the diagnostics with their lines on the page. It holds every `.dc` file of
`examples/compose/*/` the same way as a whole text, since the guides show those files and their runs. Run it with
`./mvnw -B -pl data-collector-integration-tests -am verify -Dtest=DocsExamplesTest -Dsurefire.failIfNoSpecifiedTests=false`.
A marker is an HTML comment on the line before the block, which the site and GitHub do not show.

- **A whole specification** (its first line that is not a comment starts with `specification`) must read without an
  error, pass the check (`SpecificationCheck`, as the server's check command does), and be in the formatter's layout
  (`SpecificationFormatter` gives back the same text).
- **A fragment** shows a few lines of a larger text, marked `<!-- fragment -->`. The test puts its lines into a short
  whole text where its first word stands: in each block of the language that has the word (the specification, a
  source, `limits`, a request, a feed, `items`, a crawl, a login, a journey, a connector's block ...), with the lines
  that open that block, the lines the block must have and the fragment lacks (a feed's `start` and `next`, a crawl's
  `within` and one of `sitemaps` and `follow`), and a function at the end. The fragment passes when it parses in one
  of these places; it is not checked or formatted. Its lines must be able to stand in one block together: two
  alternatives of a line a block has once (`follow links ...`) are two fragments. A fragment whose first word stands
  in more than one place and should be held to one is marked `<!-- fragment: in <block> -->`, such as
  `<!-- fragment: in feed -->`. A fragment never leaves something out with `...`. It shows whole lines, and a comment
  says what is left out (`// the source and the login as above`).
- **A block that shows a mistake on purpose** (for a diagnostic) is marked `<!-- mistake: <code> -->`, or
  `<!-- mistake: <code>, <code> -->` when it gives more than one. Reading it, and checking it when it reads, must give
  exactly those codes, warnings included: the marker names every code the block gives, so the prose around it can
  say what each is.
- **A text out of layout on purpose** (the "before" of a formatting example) is marked `<!-- layout: before -->`; the
  test checks only that it reads.
- **A text in a language this repository's tests cannot have** (the plug-in template's `lines 1`, which is not a
  module of the reactor) is marked `<!-- unchecked: <reason> -->`. The test is then skipped with the reason, so the
  report lists and counts it. Use it for nothing else: a block that can be checked is checked.
- **Generated regions** (`<!-- generated ... -->`) are left to `LanguageDocumentsTest` and the plug-ins' documents
  tests, which write them.
- **A block of none of these kinds** fails: a block that is not a whole specification is marked.

`FormatterTest` (core.md's formatting example), `JourneyExampleTest` (journey.md's journey by requests, also run against
a source) and `GrammarTest` (the `## Grammar` block of every language page) and `FeatureDocuments.assertPage` (the shape
of every page of a feature, a plug-in's too: [structure.md](structure.md#a-page-of-a-feature)) read blocks of the docs
too.

Other examples are checked the same way where they can be: a `console` session is copied from a real run; a JSON
answer is the answer the server gave, trimmed only where a comment or the text says so.

- **A caption and a fragment together:** the caption first, then the marker, then the block
  (`<!-- label: ... -->`, `<!-- fragment -->`, the fence); the site reads the caption past the marker.

## Code blocks

- **A line fits the block at 1280 px:** about 78 characters. A longer line wraps in the middle of a word, which
  reads as a broken command. The site wraps a code block's lines rather than scrolling it, so on a phone a long
  command breaks mid-token anyway: one more reason to keep it short. Break a command with `\` before an option or a pipe, and indent what follows by four
  spaces. A specification is in the formatter's layout and keeps its lines short; a long description string is made
  shorter, not wrapped.
- **Output stays as it was printed,** even when a line is long: a reader compares it with their own.
- **Each command block runs as shown** in a shell (`bash -n` reads it), with `$ ` before each command in a `console`
  block and none in a `sh` block.

## Tables

A table helps when the reader compares rows that share the same three or four attributes. For a list of terms with
long meanings, it gets in the way.

- **Use a table** for two-dimensional data: each row has the same columns and each cell is a value, a word or one
  sentence. Otherwise use a list, a definition list, or headings.
- **Introduce every table** with a sentence that says what it lists.
- **The left column is a short key** (a word of the language, a mode, a key, a field), at most about three words or
  30 characters, and it does not wrap.
- **How the site keeps a key whole:** at build, `site/lib/html.ts` (`markKeys`) marks a row's first cell as a key
  when its text is at most 40 characters, or only code of at most 80, and the stylesheet keeps a key cell (and the
  first header cell) on one line; code in any first cell never breaks. A table that is then too wide scrolls in its
  own box. A first cell that is a sentence is not a key and wraps between words: that is a table that should be a
  list, or a key that should be shorter.
- **Long keys are shortened by their group.** A configuration key such as `data.collector.http.max-body-bytes` sits
  under a heading for `data.collector.http.*` and appears in the table as `max-body-bytes`. The full key is in the
  heading and in the text, so a search still finds it. The heading form: `## <area>` keeps the anchor other pages
  link to, and `### <topic> (`prefix.*`)` names the prefix, put last so that the page's outline, which cuts a long
  heading, still shows the topic.
- **Cells hold a phrase or one sentence,** at most about 25 words. Anything longer goes below the table or on the
  topic's home.
- **Split a table** of more than about 12 rows or more than 4 columns by topic, under headings.
- **Sort rows** in the product's order (the order the tables of the language give) or alphabetically, and say which.
- **No merged cells** and no empty first cells.

## Figures

A figure is worth drawing where a structure or a flow is hard to follow in words. Examples:

- the path of a specification from the text to the stream;
- the four collection modes;
- resume after a stop;
- the host limiter's gate;
- where credentials may go;
- the boundary of a plug-in;
- the layers of the modules.

A figure that only repeats a sentence is left out.

### SVG, made by hand, for the concepts

The figures of the concept pages are hand-made SVG files, because they must read well at the text's width, in light
and dark, on the site and on GitHub.

- **Place:** `docs/user/images/<name>.svg` or `docs/developer/images/<name>.svg`, linked from the Markdown as an
  image: `![The four collection modes](images/collection-modes.svg)`. The site puts the SVG into the page itself
  (`site/lib/html.ts`, `inlineFigure`) and leaves out its `<style>`, so the site's theme colours it. GitHub shows it as
  an image, coloured by the SVG's own `<style>`.
- **Classes:** the site's stylesheet styles a figure by its classes under `.diagram` in `site/app/globals.css`. They are
  `bg`, `box`, `part`, `api`, `dc` (dc's own box), `edge`, `dash`, `head`, `title`, `small`, `mono` and `frame`. A
  new class is added there too, in both themes, never as an inline colour. Lines use the site's `--diagram-line`
  (`#74818a` in both themes, at least 3:1); a figure's own `<style>` uses the same colours, so GitHub shows what the
  site shows.
- **Its own `<style>`** gives the same classes light colours and dark ones under
  `@media (prefers-color-scheme: dark)`, for GitHub.
- **Accessible:** `role="img"`, a `<title>` and a `<desc>` referenced by `aria-labelledby`. The alt text of the
  Markdown image says what the figure shows in under 155 characters. The text around the figure says everything the
  figure says.
- **Readable:** the `viewBox` is about 720 units wide, the text column's width. Text is at least 13 units, labels are
  one to four words, and meaning is never carried by colour alone. Contrast is 4.5:1 for text and 3:1 for lines in
  both themes.
- **On a phone:** the site keeps a figure at a size its text can be read at and lets it scroll sideways in its own
  box; Enlarge shows the whole. So put what the reader must see first at the figure's left, keep a figure to three or
  four columns, and check it at 390 px. The Enlarge button sits in a strip above the drawing, so the drawing's corners
  stay free.
- **Plain:** boxes, arrows and words. No shadows, no gradients, no icons that need explaining, no paragraphs inside
  the figure.

### Mermaid, for quick flows

Mermaid stays for sequence diagrams and small flows in the developer pages, where a hand-made figure is not worth it.
Each Mermaid block has `accTitle` and `accDescr`. The site pins Mermaid's layout settings (see the krantho skill), so a
new Mermaid version does not change the figures unseen.

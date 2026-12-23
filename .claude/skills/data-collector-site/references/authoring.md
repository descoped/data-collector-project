# How dc's docs are written

The rules a writer follows, page by page. They come from the owner's goals of 2026-12-13 and from established
practice: Diátaxis, the Google developer documentation style guide, the Microsoft Writing Style Guide, Write the Docs,
and minimalism (sources in the dossier's `docs-research-2026-12-13.md`).

## Contents

- [Know the page's kind](#know-the-pages-kind)
- [Simple first, detail later](#simple-first-detail-later)
- [The shape of each kind](#the-shape-of-each-kind)
- [Plain, concrete English](#plain-concrete-english)
- [The established technical term](#the-established-technical-term)
- [Teaching a concept](#teaching-a-concept)
- [One home for each fact](#one-home-for-each-fact)
- [Showing all that dc can do](#showing-all-that-dc-can-do)
- [Headings and paragraphs](#headings-and-paragraphs)
- [Unfinished work](#unfinished-work)
- [Words to leave out](#words-to-leave-out)

## Know the page's kind

Every page is one of four kinds. A page that mixes them serves no reader well. Diátaxis is used as a test for each
page, not as a set of folders. dc keeps its sections and never adds an empty page to fill a scheme.

| Kind | The reader wants to | dc's pages of this kind |
|---|---|---|
| Tutorial | learn by doing, once, with a result at the end | Getting started |
| Guide | do one task they already understand | Crawling a site, Logins, Drafting, Running dc |
| Concept | understand how something works and why | Concepts, Architecture, Security (its model) |
| Reference | look up one word, key, endpoint or code | the language, Configuration, the REST API |

When a page holds material of another kind, move that material to the page of its kind and leave a sentence and a
link. A guide that stops to explain the engine links to Concepts instead. A reference that teaches a workflow links
to the guide instead.

## Simple first, detail later

The reader's path through the docs goes in layers. Each layer is complete on its own, and each links to the next.

1. **The landing page and What dc can do:** what dc does, one capability at a time, with a link to where each is
   explained.
2. **Concepts:** the model of dc in short sections, each with an example or a figure.
3. **Getting started:** one tutorial, one result.
4. **Guides:** one task each.
5. **Reference:** every word, key, endpoint and code.

Within a page, the same rule holds:

- **The opening** (two or three sentences) says what the page covers, who it is for, and what it leaves out, with a
  link.
- **The simple version comes first:** the common case, with an example.
- **Then the variations, then the limits and the edge cases,** at the end of the page or in the reference.
- **A term is introduced where it is first needed.** A page never relies on a word that only a later page explains.
  When a term is needed early, it gets one sentence there and a link.

## The shape of each kind

### Tutorial (Getting started)

- The first sentence names the result: "You run a specification that collects every order of the Acme API into a
  topic."
- One path, no choices. Each step ends in something the reader can see: an answer, a check that passes, entries in the
  stream.
- No explanation beyond one sentence and a link. The concepts are in Concepts.
- It ends with "What you did" (each part of the text and what dc did with it) and "Next" (three or four links).
- It works every time. Every command was run, as
  [examples-and-figures.md](examples-and-figures.md#what-examples-run-against) says.

### Guide

- The title is the task: "Crawl a site", "Log in with OAuth client credentials", "Run several servers on one host".
- It assumes the concepts and links to them.
- It shows the common way first, as a whole fictional specification. Other ways come in a short section at the end.
- One guide per mode: an API, a site, a journey, a connector. A choice that changes the whole task, such as the kind
  of login, branches at the top ("Pick your login") rather than mixing every variant into one flow.

### Concept

- It builds a model. It answers "what is this, how does it work, why is it so".
- One idea per section, five to twenty lines, with an example or a figure.
- It ends each section with a link to the guide that uses the idea and the reference that defines its words.

### Reference

- It describes, and only describes: one-line meaning, syntax, a short example, rules, codes. No tutorials, no history,
  no reasons longer than one sentence.
- It follows the product's structure: a feature, then its blocks, then its words, in the order the tables give.
- It is consulted, not read: every entry has the same shape, and the outline lets a reader find a word in seconds.
- Long option lists are tables, generated from the code where the code holds them.
- **A page of a feature of the language** (`docs/language/*.md`, `plugins/*/docs/*.md`) opens, after its short
  opening, with `## An example` (a whole specification that uses the feature) and then `## Grammar` (its
  productions). Owner's decision, 2026-12-13; [structure.md](structure.md#a-page-of-a-feature) gives the shape and
  the test that holds it.

## Plain, concrete English

- **Short sentences, active voice, present tense.** "dc stores each entry once." Not "Each entry is stored once by dc."
- **Address the reader as "you"** in tutorials and guides. In concepts and reference, the subject is dc or the word
  being described.
- **A fact instead of an adjective.** Not "a robust resume": "a run that stops goes on from the last page it
  completed, and writes no entry twice." A number, a guarantee or a word of the language beats a quality word.
- **One idea per sentence.** Split a sentence with more than one "and", a semicolon, or a clause in brackets that
  carries a second idea.
- **Verbs, not stacked nouns.** "dc resumes the listing", not "the performing of the resumption of a listing".
- **Name things the way the code and the language name them,** and the same way every time. The glossary holds the
  one name.
- **Write for someone reading in their second language.** No idioms, no metaphors, no puns, no cultural references.

## The established technical term

Simple applies to the sentence, not to the term. dc's docs were once written in a small everyday vocabulary ("the
answer gives", "a place of its own", "the text says"), which made a reader translate each phrase back into the term
they already know. The owner's rule (2026-12-23): no circumlocution. Where the field has a precise term, the docs use
it, in a short sentence. A term the reader may not know gets one clause of explanation at its first use, or a link to
the glossary. It is never replaced by a description.

Before and after, from the guide to rate limits:

> **Before.** Every attempt of every request to the host waits at that gate before it is sent. The attempt waits
> until it is first in line and fewer attempts are in flight than the host's limit. The gate reads each answer. It
> learns how many attempts at once the host takes: it sends more while the host answers well, and fewer when the
> host is slow or busy. A text needs no word for any of this.
>
> **After.** Every attempt of every request to the host is queued at that gate before it is sent. The attempt waits
> until it is at the head of the queue and the number of in-flight attempts is below the host's concurrency limit.
> The gate reads every response and adapts the concurrency limit: it raises the limit while the host responds
> normally and lowers it when the host is slow or returns `429` or `503`. A specification needs no keyword for this.

The terms. The left column is the phrase dc's docs used; a new page never uses it.

| Not | Write |
|---|---|
| the answer, is answered `404`, answers | the response, returns `404`, responds |
| asks for, asks again | requests, fetches, sends a request; retries |
| gives, gives back | returns, contains, provides, reports; returns or releases |
| holds, keeps | contains, has, stores, retains; enforces (a rule) |
| says, tells | specifies, declares, states (a specification); describes, reports, shows (a page, an endpoint) |
| the text, a text | the specification; "the source text" only where it is set against the model |
| reads, does not read (a text) | parses, fails to parse |
| a mistake | an error |
| the check, passes the check | validation, passes validation; `check` only as the name of the command |
| a word of the language | a keyword; `words` only as the key of a feature's JSON document |
| stands (a word in a block) | appears, is allowed |
| a place (at a host's gate) | a permit: an attempt acquires one and releases it |
| a place (in the stream) | a slot |
| a place (in a specification) | a location: its line and column |
| how many at once | the concurrency, the concurrency limit |
| at once (in time) | immediately |
| the most, at most (in prose) | the maximum |
| how far apart | the minimum interval, the request rate |
| a budget's units, the source's own count | a quota of units; the remaining quota the source reports |
| store of host state | host state store |
| reader of API documents | API document reader |
| provider of functions, of signers | function provider, signer provider |
| an instance of dc, a feature of the language | a dc instance, a language feature |
| of its own, of their own | its own, a dedicated, a separate |
| alone ("by its origin alone") | only |
| made-up (cases, sources) | generated (tests), fictional (examples) |
| tried again, starts over, lists again | retried, restarts, re-lists |
| goes on (after a stop) | resumes, continues |
| in force | active |
| held to, is held by (a test) | checked against, verified by |
| who has access | permissions, access control |
| a login that needs a person | an interactive login |
| being gentle with a host | rate limiting, limiting the load on a host |
| loopback, private and metadata addresses (the guard) | name the attack once: server-side request forgery (SSRF) |
| among them, whatever, anew, by hand | including, regardless of, again, manually |

Three rules keep the change honest:

- **dc's own names stay.** A term dc defines and the glossary lists is the term: task, entry, position, topic, page
  topic, listing, pass, carried value, gate, block, lease, allotment, part, walk, hand-over, fetcher, connector,
  journey, stand-in, refuse (dc refuses a run; the exceptions and codes say so). So does every word of the language
  and every name in the code, in code font.
- **The same term every time.** One thing has one term on every page. When a page needs a term this table lacks,
  take the one the relevant standard uses (the HTTP, OAuth, URL and robots.txt RFCs, the JDK, PostgreSQL), and add it
  here.
- **A noun chain is not a term.** "The limits of the host of the request" is "the request host's limits". Two "of"
  in one noun phrase is the sign.

## Teaching a concept

A concept is taught in this order:

1. **What it is,** in one or two sentences, in the reader's words.
2. **An example,** small and fictional, that shows it working.
3. **What dc does** with it, step by step, with a figure where the steps form a flow.
4. **What it guarantees and what it does not.**
5. **Where to go next:** the guide and the reference.

One worked example runs through Concepts and Getting started: the Acme orders API. Later pages grow it rather than
start a new one. They add a login, a carried value, then a crawl of the Acme web site. The reader learns one domain,
not a new one on every page.

## One home for each fact

Every fact has one page that owns it. [structure.md](structure.md#homes-of-the-topics) lists the homes.

- **Any other page** says at most one sentence about the fact and links to its home.
- **The landing page, the README and the docs home** summarise and link. They never restate a rule, an option list or
  a code.
- **Generated material** (feature tables, JSON documents, the TextMate grammar) is the only source of what it holds.
  It is never copied by hand.
- **"About the examples" preambles** do not repeat on every page. There is one note, in Getting started, and each page
  links to it.
- **When a review finds the same paragraph twice,** one copy becomes a link.

## Showing all that dc can do

dc is powerful, and the docs must let a reader see all of it. The inventory in the dossier lists every capability,
read from the code.

- **What dc can do** (`docs/user/overview.md`) is the one page that lists them all. It goes by area, one bold name,
  one sentence and a link for each capability. The landing page summarises it.
- **Every capability of the inventory has a home page** where it is explained, and a line in What dc can do. A
  capability the docs bury (one sentence deep in a long page) gets a section of its own on its home page.
- **Capability is shown with facts:** the words of the language, the guarantee, the number. "A budget of 10,000 units
  a day, shared by every server on the host" says more than "flexible rate limiting".

## Headings and paragraphs

- **A heading names a task or a thing:** "Resume after a stop", "`at most n at once`". Never a theme such as
  "Robustness".
- **Sentence case,** no final punctuation.
- **At least one sentence under every heading** before a subheading, a list or a table.
- **At most three levels** (`##`, `###`, `####`) in a guide or a concept page. A page that needs more is two pages.
- **Paragraphs of at most five sentences,** each led by its key word.
- **Lists for parallel items:** three items or more, each starting the same way. A list item longer than three
  sentences becomes a paragraph or a section.
- **A page's length follows its kind.** A concept or guide page that grows past about 4,000 words is split, or its
  detail moves to the reference. A reference may be long, but each entry is short.

## Unfinished work

What does not work yet is written as a paragraph that begins `Not finished:` at the place it concerns, in the present
tense, and says what the reader can do meanwhile. It is never hidden, and never promised with a date.

## Words to leave out

Leave out these words and habits. Each one has a factual sentence that says more.

- **Hype words:** powerful, seamless, robust, effortless, blazing, enterprise-grade, cutting-edge, best-in-class,
  revolutionary, transform, unlock, supercharge, leverage.
- **Words that judge the reader's task:** simply, just, easy, easily, quickly, obviously, of course.
- **TED-talk habits:** an opening that sets a scene or tells a story, a rhetorical question, "imagine", "Let's",
  exclamation marks, a promise of transformation.
- **Contrast devices** that build suspense: "not X but Y", a colon that reveals the point, a dash that adds a
  dramatic turn.
- **Internal names on a user page before their meaning:** a class name, a code (`model.*`, `check.*`) or an engine
  term before the concept it belongs to.

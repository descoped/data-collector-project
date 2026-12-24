---
name: data-collector-site
description: >-
  The standard for Data Collector's documentation and its site (site/, a krantho static site): how dc's docs are
  structured, written, illustrated and accepted, and the owner's decisions for the site and its landing page. It covers
  docs/user ("Using dc"), docs/language ("The specification language"), docs/extensions and plugins/*/docs
  ("Extension languages"), the collectors' READMEs ("Collectors"), docs/developer ("Developing with dc"), the root
  documents and site/content/landing/home.md. Use it whenever a task writes, revises, reviews, restructures or
  dry-runs dc's documentation or landing page, adds a page, an example, a table or a figure, touches site/, the
  sidebar or the Pages workflow, or asks whether the docs are good enough, even without the words skill or site.
---

# Data Collector's documentation and site

dc does a lot: four collection modes, a host limiter with shared budgets, OAuth with signed and bound tokens, journeys
in a browser, resumable streams, drafts from API documents, plug-ins and an SDK. The documentation's job is to make that
easy to understand and easy to use: simple first, then deeper, every capability shown, nothing said twice.

This skill is the standard for that work. It sits on top of the general method in the skill `krantho-docs-site`
(load it, and the guides it names, before changing `site/`). Where the two differ, this skill wins for dc.
`site/README.md` says how to run and build the site.

## What the owner asked for (2026-12-13)

These are the goals every page is judged by. They are read as intent, not word for word.

1. **The landing page is a tour of capabilities, not a sales poster.** It shows the key features and traits and how dc
   helps its users collect data from APIs and the web.
2. **The docs are correct but too complex.** Each page starts with a simple, clean explanation and gets deeper later.
3. **The docs are built logically.** A reader meets a concept before it is used, in an order that builds up.
4. **SVG diagrams are preferred** for the ideas that are easier to see than to read.
5. **Examples are fictional** (Acme, `example.com`). Real sources such as Norway's register of companies (brreg) are
   not teaching examples. The real collectors are documented on their own, in the Collectors section.
6. **The collection modes (api, crawl, journey, and connector) are key concepts** and come early, as one table.
7. **Simple, concrete English.** No TED-talk tone. Factual, useful, and teaching. No long sections that list every
   detail in prose. And grounded (2026-12-23): the established technical term in a short sentence, never a roundabout
   phrase in its place ([the terms](references/authoring.md#the-established-technical-term)).
8. **Tables are readable.** The left column holds a short key that does not wrap.
9. **No duplication.** Each fact has one home.
10. **dc's full power is shown.** A reader must be able to see everything dc can do, with a link to where it is
    explained.

## Where everything is

| What | Where |
|---|---|
| The writing standard | [references/authoring.md](references/authoring.md) |
| The structure: sections, reading order, homes | [references/structure.md](references/structure.md) |
| Examples, tables and figures | [references/examples-and-figures.md](references/examples-and-figures.md) |
| The landing page | [references/landing-page.md](references/landing-page.md) |
| Acceptance criteria | [references/acceptance.md](references/acceptance.md) |
| Static checks of `docs/` | `scripts/check-docs.py` |
| Measurements in the browser | `scripts/measure-pages.js` |
| What dc can do, read from the code | dossier: `product-inventory-2026-12-13.md` |
| Today's docs measured against this standard | dossier: `docs-audit-2026-12-13.md` |
| The research behind this standard | dossier: `docs-research-2026-12-13.md` |
| The site plan and the landing page's sections | dossier: `site-plan-2026-12-08.md` |

The dossier is `~/.dossier/descoped/data-collector-project/`. Read the inventory before writing about what dc can do,
and the audit before revising a page. The code is the truth: the inventory and the audit are leads to check.

## The owner's decisions

- **Readers, one folder each.** `docs/user/` is for people who write specifications and run the server: no Java
  class, package or module names. `docs/developer/` is for people who build on dc (SDK, plug-ins, embedding, test kit)
  and then for those who change it (architecture, engine, language in code, server, build). The language reference
  stays in `docs/language/`, at the path the code and its tests read.
- **The sidebar's order:** Start here (the root), Using dc, The specification language, Extension languages,
  Collectors, Deprecated collectors, Developing with dc (`docCollections` in `site/lib/krantho.ts`). Within a group, by `order`, then title, in
  one flat list: no subgroups (owner's decision, 2026-12-13: titles that explain themselves, the order as the
  structure, less is more), so no page has a `section` in its front matter. [references/structure.md](references/structure.md) has the pages of each group.
- **Collectors** are documented only in their own section: `collectors/README.md` and `collectors/<name>/README.md`,
  shown on the site the way the extension languages are. Real sources (brreg, Microsoft Graph, Confluence, MOVEit,
  Maskinporten and the deprecated ones) are named there and in the references of product-bound plug-ins, nowhere else.
- **Extension languages** (2026-12-11): each plug-in keeps the reference of its language in
  `plugins/<kind>-<name>/docs/<feature>.md`, written from its tables. The site shows it at `/docs/extensions/<feature>/`
  (`site/extensions.ts`). `docs/extensions/README.md` says what an extension language is. dc's documents link to these
  references and repeat none of them.
- **SharePoint is not promoted** (2026-12-13). It is an extension language with a reference, and its connector has not
  run against a real tenant. The landing page and the overview pages (docs home, What's new, Specifications,
  Concepts) do not hold it up as dc's example. It comes back to the landing page when the connector has run against a
  real tenant.
- **The OData and OpenAPI readers** (2026-12-13) are called "the OData reader" and "the OpenAPI reader" in prose. Their
  names in commands are `odata` and `openapi`, and their plug-ins `apidoc-odata` and `apidoc-openapi`. Never "draft
  OData": in SAP's world that means a service's draft records.
- **No version of dc in a document** except `docs/whats-new.md`, the one document about releases.
  `docs/roadmap.md` is the one document about the future.
- **Generated tables stay generated.** The language documents' tables come from the code, between
  `<!-- generated ... -->` markers, checked by `LanguageDocumentsTest` (and the plug-ins' `FeatureDocuments` tests).
  Only their prose is written by hand.
- **The owner reviews on the published site** (2026-12-13). Nothing waits for a look on localhost: check every page
  yourself (the checks below, and the page in a browser), merge when every check passes, and tell the owner which
  published pages changed. The owner's comments then come back as work.
- **No run stamps in a page.** A page never says when, where or on which commit something was run or checked ("Run
  2026-12-13 on master at ..."). It describes dc as it is. Provenance goes in the pull request's description. A
  timestamp inside real output a page shows stays.
- **The landing page** is built one section at a time (`site/content/landing/home.md`, its section contract in
  `site/krantho.collections.ts`, its rows in `site/app/page.tsx`). Its hero shows a whole fictional specification.
- **The domain** is https://dc.descoped.io. Pages publishes from GitHub Actions on that custom domain, set in the
  repository's Pages settings. With that source the root `CNAME` file (made on GitHub) does nothing; removing it
  is the owner's call. Publishing waits for the repository variable `PAGES_ENABLED`
  (`.github/workflows/pages.yml`).

## How to work

### Revising or writing a page

1. Read the page's row in the audit and its homes in [references/structure.md](references/structure.md).
2. Decide the page's kind (tutorial, guide, concept or reference) and its reader. Material of another kind moves to
   the page of that kind and becomes a link.
3. Check every statement against the code, and run every command and request you show
   ([references/examples-and-figures.md](references/examples-and-figures.md) says against what).
4. Write it as [references/authoring.md](references/authoring.md) says: the opening first, then the simple
   explanation, then the detail.
5. Run the checks below, measure the page in the browser, and read it once as a newcomer.
6. Hold it to every criterion of [references/acceptance.md](references/acceptance.md) before you call it done.

### The upgrade of the whole docs (the dry run, then the upgrade)

The docs were measured against this standard on 2026-12-13 (the audit). The upgrade goes in this order, all of it in
one pull request; the owner reads the result on the published site.

1. **Dry run.** Run `scripts/check-docs.py` and `scripts/measure-pages.js` for the baseline. Apply the standard to
   two pages, Concepts and Getting started, look at them in the browser, and adjust this skill from what they show.
2. **The ground the pages need:**
   - the local stand-in for `api.example.com` that examples run against;
   - done: the test that reads every `dc` block of the docs (`DocsExamplesTest`), the site's table style (key
     cells kept whole), the Collectors section, SVG figures on the landing page, the class `.dc` for a diagram's own
     box, figure lines at 3:1 in both themes, and search of the docs with
     Pagefind (the owner's decision, 2026-12-13): an index built after the site's build, and a search dialog in the
     header (`site/README.md`, *Search*).
3. **Using dc,** in reading order: the docs home and What dc can do, Concepts, Getting started, the guides, then
   Running dc.
4. **The specification language,** its prose only.
5. **Collectors:** the real examples move here from the general pages.
6. **Developing with dc.**
7. **The landing page,** section by section, each measured before the next.
8. **The glossary and the index,** last, from the pages as they then are.

Record each step's state in the dossier's site plan.

## The checks

1. `python3 .claude/skills/data-collector-site/scripts/check-docs.py`: no problem of the kinds it reports as errors.
   Warnings are read and either fixed or left with a reason.
2. `python3 -I ~/.claude/skills/krantho-docs-site/scripts/check-md.py docs`: no problem. Anchors in `plugins/*/docs`
   and `examples/` are reported falsely; each one is checked by hand.
3. `cd site && pnpm build && pnpm check-links`.
4. Search the built site (serve `out/`, `site/README.md` says how): a word of each changed page, and a word of the
   language from a code block, are found, and a section's result leads to its heading.
5. The tests that read the docs pass: `LanguageDocumentsTest`, `GrammarTest`, `FormatterTest`, `JourneyExampleTest`,
   the plug-ins' documents tests, and `DocsExamplesTest` (every `dc` block of the docs, in
   data-collector-integration-tests: [references/examples-and-figures.md](references/examples-and-figures.md#checked-examples)).
6. Look at every changed page yourself. Serve the site from your worktree, which has the branch's `docs/`:
   `cd site && pnpm install --frozen-lockfile && pnpm dev -p <a free port>` (restart it after changing `docs/`; it
   caches the content), then open the page with the browser tools (Playwright, or Claude in Chrome). Never review a
   draft only as Markdown. `pnpm dev` writes an untracked `site/AGENTS.md`: delete it, never commit it. The Playwright
   browser may be shared with another session or agent: open a page of your own (`page.context().newPage()`) and check
   the URL before you measure.
7. `scripts/measure-pages.js` in the browser on every changed page (its `extraCss` argument shows a page with a
   stylesheet change that has not landed yet), at 1280 px and 390 px, light and dark. A table's
   left column does not wrap, and nothing scrolls sideways except a table or a figure in its own box. Playwright's
   `browser_run_code_unsafe` has no `require`: paste the script's function into the code and call it.
8. A change to a page of `docs/user`, `docs/language` or a plug-in's `docs` is copied into the Claude Code plug-in:
   `python3 claude-plugin/sync.py`, committed with the page (the workflow `plugin.yml` fails otherwise).
9. The landing page measured with krantho's `measure.js` at 1657, 1280 and 820 px and a phone width, in light and dark.

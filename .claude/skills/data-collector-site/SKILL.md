---
name: data-collector-site
description: >-
  The standard and the way of working for Data Collector's documentation site (site/, a krantho static site) and its
  landing page, and for the documentation it shows: docs/user ("Using dc", for operators who run the server and write
  specifications), docs/language ("The specification language", the reference of each feature), docs/extensions
  ("Extension languages", with the reference each plug-in keeps in plugins/<kind>-<name>/docs), docs/developer
  ("Developing with dc", for those who write plug-ins, embed dc or change it) and the root (index, What's new, roadmap,
  glossary). Use whenever a task touches site/ or docs/, the landing page's words, rows or figures, the sidebar, the
  Pages workflow, or a document's structure, front matter or links.
---

# The Data Collector site

The site is a krantho static site in `site/`, built as Linked Data Store's was. The method, the reference build and
the checks are in the skill `krantho-docs-site`; load it, and the guides it names, before changing the site. This
skill holds only what is decided for this site. `site/README.md` says how to run and build it.

The plan and the state of each section of the landing page are kept outside the repository, in the owner's dossier
for this repository (`site-plan-*.md`, and `docs-rewrite-brief-*.md` for the map of the documents). Read it first.

## The owner's decisions

- **Two readers, one folder each.** `docs/user/` for operators (no Java class, package or module names), and
  `docs/developer/` for developers, whose first documents (SDK, plug-ins, embedding, test kit) serve those who build
  on dc and the rest (engine, language in code, server, build) those who change it. The reference of the language
  stays in `docs/language/`, at the path the code and its tests read, as a group of its own between the two.
- **The sidebar's order:** Start here (the root), Using dc, The specification language, Extension languages,
  Developing with dc (`docCollections` in `site/lib/krantho.ts`). Within a group, by `order`, then title, indented
  under `section`.
- **Extension languages** (owner's decision, 2026-12-11): the reference of each plug-in's language stays in the
  plug-in's module, `plugins/<kind>-<name>/docs/<feature>.md`, written from its tables, and the site shows it from there
  at `/docs/extensions/<feature>/` (`site/extensions.ts` reads `plugins/` at build); `docs/extensions/README.md`
  says what an extension language is. A new plug-in's reference joins the section with no change to `docs/` or
  `site/`; dc's documents link to it and hold none of it.
- **No version of dc in a document** except `docs/whats-new.md`, the one document about releases;
  `docs/roadmap.md` is the one document about the future.
- **The language documents' tables are written from the code** (between `<!-- generated ... -->` markers, checked by
  `LanguageDocumentsTest`); only their prose is written by hand.
- **The landing page** is made one section at a time, each signed off by the owner on localhost
  (`site/content/landing/home.md`, its section contract in `site/krantho.collections.ts`, its rows in
  `site/app/page.tsx`). The hero shows a whole real specification beside it, from `collectors/brreg/specs`.
- **The domain** is https://dc.descoped.io, the site built for its root (`site/krantho.config.ts`, `pages.yml`); Pages
  publishes from GitHub Actions on that custom domain, set in the repository's Pages settings, with no CNAME file.
- **Publishing** waits for the repository variable `PAGES_ENABLED` (`.github/workflows/pages.yml`).

## The checks

1. `cd site && pnpm build && pnpm check-links`.
2. `python3 -I ~/.claude/skills/krantho-docs-site/scripts/check-md.py docs`: 0 problems.
3. The language documents still pass `LanguageDocumentsTest`, `GrammarTest` and `FormatterTest`.
4. The landing page measured with the skill's `measure.js` at 1657, 1280 and 820 pixels and a phone width, in light
   and dark.

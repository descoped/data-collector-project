# Acceptance criteria for dc's docs

When a page, a section or the landing page is done. Each criterion can be answered yes or no. A tool measures it
where it can; otherwise a reviewer reads for it. A page is done when every criterion that applies to it is yes and
you have looked at it in the browser. The owner reviews it once it is published.

## Contents

- [Every page](#every-page)
- [By kind of page](#by-kind-of-page)
- [Every section](#every-section)
- [The landing page](#the-landing-page)
- [The whole of the docs](#the-whole-of-the-docs)
- [How each criterion is measured](#how-each-criterion-is-measured)

## Every page

**Opening and order**

1. The first two or three sentences say what the page covers, who it is for, and what it leaves out (with a link).
2. The page is one kind (tutorial, guide, concept, reference). Material of another kind has moved to its page and is
   a link here.
3. Every term is explained on the page or linked to its home. Nothing relies on a page the reader has not reached in
   the reading order.
4. The simple, common case comes first. Variations, limits and edge cases come after it, or in the reference.

**Truth**

5. Every statement agrees with the code. Every command and request shown was run, and the output shown is what it
   gave.
6. Every `dc` block is checked: a whole specification passes the check and is in the formatter's layout, a fragment
   is marked and parses, a mistake is marked with its code.
7. What is not finished is a `Not finished:` paragraph at its place.
8. No run stamp: the page never says when, where or on which commit something was run or checked.

**Examples**

9. Every example uses only Acme and Example Organization, hosts under `example.com`, `example.org`, `example.net`,
   `.example` or `.test`, loopback, or the documentation address ranges. Exception: the Collectors section, and the
   real hosts a product-bound plug-in's reference needs.
10. Where a page grows the shared example, it uses the Acme orders example, not a new domain.

**Writing**

11. Sentences are short and active, in the present tense. There are no hype words, no "simply/just/easy", no
    metaphors, rhetorical questions, exclamation marks or scene-setting openings. Each thing is called by its
    established technical term, the same on every page, and no phrase of the left column of
    [the terms](authoring.md#the-established-technical-term) is used.
12. Every heading names a task or a thing, in sentence case, with at least one sentence under it before anything
    else. A guide or concept page uses at most three heading levels.
13. Paragraphs have at most five sentences. A list has parallel items, none longer than three sentences.

**No duplication**

14. Each fact on the page is either owned here, by the homes of [structure.md](structure.md#homes-of-the-topics), or
    given in at most one sentence with a link to its home. No copied paragraph, option list or rule.

**Tables and figures**

15. Every table is introduced by a sentence and holds two-dimensional data. Its left column is a short key that does
    not wrap at 1280 px or at 390 px. Its cells hold at most about 25 words. It has at most about 12 rows and 4
    columns, or is split under headings.
16. Every figure explains something the text would struggle to say. It is an SVG with `role="img"`, a title and a
    description (or a Mermaid block with `accTitle` and `accDescr`). Its labels are a few words, it is readable in
    light and dark, and the text says what it shows.

**The page in the browser**

17. It renders at 390 px without sideways scrolling of the page. A table or a figure may scroll inside its own box;
    a code block wraps its lines in the page. Its links and anchors resolve, and it reads well in light and dark.

## By kind of page

- **Tutorial:** the reader reaches the stated result by following it as written, against the stand-in, on a clean
  machine with the tools it names. Each step shows a result. It ends with "What you did" and "Next".
- **Guide:** the title is the task. The common way comes first, as a whole fictional specification. A choice that
  changes the task branches at the top.
- **Concept:** each section teaches one idea in five to twenty lines, with an example or a figure, and ends with links
  to the guide and the reference. On Concepts, the table of the collection modes comes right after "what dc is", in the
  first screens of the page.
- **Reference:** every entry has the same shape (meaning, syntax, example, rules, codes). The generated tables match
  the code (`LanguageDocumentsTest`). A reader finds a word from the page's outline in seconds. A page of a feature
  of the language opens with `## An example` and then `## Grammar` ([structure.md](structure.md#a-page-of-a-feature)).

## Every section

1. The pages follow the reading order of [structure.md](structure.md). The section's first page says where to start.
2. Every capability of the product inventory that belongs to the section has a home page in it, and a line in What
   dc can do.
3. No two pages of the section explain the same thing (the homes table).

## The landing page

1. The hero says what dc does in one sentence, without AI and without naming a product, beside a whole fictional
   specification that passes the check.
2. Each row names one capability, holds facts rather than adjectives, shows a fictional snippet, a command with its
   answer, or a figure, and links to its owner page.
3. The rows cover the areas of [landing-page.md](landing-page.md#the-capabilities-the-tour-covers).
4. There are no testimonials, logo walls, slogans, real organisations or versions of dc. SharePoint is not promoted.
5. It is measured with krantho's `measure.js` at 1657, 1280 and 820 px and a phone width, in light and dark:
   `over` is 0, the columns start on their grid lines, and code blocks fit on desktop widths.
6. No section says when or on which commit something was run.

## The whole of the docs

1. The sidebar follows [structure.md](structure.md): Start here, Using dc, The specification language, Extension
   languages, Collectors, Developing with dc.
2. No page outside the Collectors section and the product-bound references names brreg, Enhetsregisteret, a real
   tenant or another real organisation's source in an example.
3. `check-docs.py` reports no error, `check-md.py` no problem, and `pnpm build && pnpm check-links` passes.
4. The tests that read the docs pass.

## How each criterion is measured

| Criterion | Measured by |
|---|---|
| Real sources in examples (9) | `scripts/check-docs.py` (hosts and names outside the allowed ones) |
| No run stamp (8) | `scripts/check-docs.py` |
| `dc` blocks checked (6) | `DocsExamplesTest` (data-collector-integration-tests); `check-docs.py` warns of a block that is not marked |
| Hype words, TED-talk habits and roundabout phrases (11) | `scripts/check-docs.py` (two lists), then a reviewer reads |
| Heading levels, paragraph and page length (12, 13) | `scripts/check-docs.py` |
| Table shape: rows, columns, key length, cell words (15) | `scripts/check-docs.py` |
| Left column wraps, sideways scrolling (15, 17) | `scripts/measure-pages.js` in the browser, at 1280 and 390 px |
| Figures: title, description, role (16) | `scripts/check-docs.py` (reads each SVG of `docs/*/images`) |
| Links and anchors (17) | `check-md.py`, `pnpm check-links` |
| Generated tables (reference) | `LanguageDocumentsTest` and the plug-ins' documents tests |
| A page of a feature: an example, then the grammar | `FeatureDocuments.assertPage` (test kit): core's `LanguageDocumentsTest`, each plug-in's documents test |
| Truth, order, one kind, no duplication (1 to 5, 14) | a reviewer, with the audit and the homes table |

# The site of Data Collector

The site that GitHub Pages is to serve: a landing page, and the documentation in `../docs` as pages. It is a static
site made with [krantho](https://krantho.com) and Next.js; nothing of it runs on a server.

```sh
cd site
pnpm install
pnpm dev           # http://localhost:3000, read again when a file changes
pnpm build         # the whole site, as static files in out/, and its search index in out/pagefind/
pnpm check-links   # after a build: every link and #anchor of out/ leads somewhere
```

The build reads the Markdown files as they are in the working tree, and is for the root of the site's domain,
https://dc.descoped.io (`krantho.config.ts`), which every canonical link, the sitemap, robots.txt and llms.txt name.
`.github/workflows/pages.yml` builds the site and checks its links when `docs/`, `site/` or the workflow changes, on
`master` and in a pull request, and publishes it from `master` once the repository variable `PAGES_ENABLED` is
`true`. Pages serves it on the custom domain set in the repository's Pages settings, with no CNAME file.

## Where the pages come from

| Address | From |
|---|---|
| `/` | `content/landing/home.md`: the hero is its front matter, and each `##` section of the body is a row of the page, in the order the collection's section contract gives (`krantho.collections.ts`); the `###` headings of a section are its columns. The first section, "A whole specification", is not a row: its code is shown beside the hero |
| `/docs/` | `../docs/README.md` |
| `/docs/<name>/` | `../docs/<name>.md` (What's new, the roadmap, the glossary) |
| `/docs/user/<name>/` | `../docs/user/<name>.md`, for those who run dc and write specifications |
| `/docs/language/` | `../docs/language/README.md` |
| `/docs/language/<name>/` | `../docs/language/<name>.md`, the reference of each feature of the language |
| `/docs/extensions/` | `../docs/extensions/README.md`, what an extension language is, and below it the list of the plug-ins' references, made at build (`app/docs/extensions/page.tsx`) |
| `/docs/extensions/<feature>/` | `../plugins/<kind>-<name>/docs/<feature>.md`, the reference of a plug-in's language, which the plug-in keeps in its module |
| `/docs/collectors/` | `../collectors/README.md`, what a collector is and the catalogue of the collectors |
| `/docs/collectors/<name>/` | `../collectors/<name>/README.md`, the page of one collector, which it keeps in its folder |
| `/docs/developer/<name>/` | `../docs/developer/<name>.md`, for those who build on dc or change it |

Each folder of `docs/` is a collection of its own, because a collection reads one folder, and so is the `docs` folder
of each module of `../plugins` that holds a reference (`extensions.ts`, read at build): a plug-in added there with its
reference joins the site with no change here. So is each folder of `../collectors` that holds a README.md
(`collectors.ts`, read at build), beside `../collectors` itself: a collector added there with its README joins the
site the same way. The sidebar shows them in the order of `docCollections` in `lib/krantho.ts`, under the headings
"Start here", "Using dc", "The specification language", "Extension languages" (`docs/extensions/` and the plug-ins'
references, by `order`, then title), "Collectors" (`collectors/README.md` and each collector's README, by `order`,
then title), "Deprecated collectors" (a collector whose README's front matter says `deprecated: true`, kept for
reference only) and "Developing with dc". Every page starts
with front matter (a plug-in's reference too: the test kit's `FeatureDocuments` fails a reference without it): `title` (the name in the sidebar
and the browser tab), `description` (the page's description for search engines, `llms.txt` and the sitemap), `order`
(its place in the sidebar's group). A group is one flat list: the sidebar has no subgroups, so a page's title says
what it is.
The `# Title` of the file is the heading of the page.

## What the site adds to the Markdown

- A link to another page's file (`../glossary.md#page-mark`, `../../collectors/brreg/README.md`) becomes that page's
  address, under the path the site is served under. krantho does this.
- A link to any other file of the repository (`../CHANGELOG.md`, `api-1.json`, `../../collectors/brreg/specs`) goes to that
  file or folder on GitHub, as it does when GitHub shows the Markdown (`resolveRepositoryUrl` in `lib/krantho.ts`).
- Every heading gets the id GitHub gives it (`lib/html.ts`, with `github-slugger`), so a link to a section leads to
  the same place on the site as on GitHub. The `##` and `###` headings are the page's contents, beside it.
- The first cell of a table's row that is a key (40 characters at most, or code alone up to 80) is marked `key`
  (`lib/html.ts`), and the stylesheet keeps it on one line and the code of any first cell whole, so a key column never
  breaks mid-word. A table too wide for the page then scrolls in its own box.
- A ` ```mermaid ` block is drawn in the browser by Mermaid, which only a page with a figure loads
  (`components/mermaid.tsx`), in the theme the page is in.
- An image alone in its paragraph whose file is an SVG of `docs/images`, `docs/user/images` or
  `docs/developer/images` is put into the page itself (`inlineFigures` in `lib/html.ts`), without its own `<style>`,
  so the stylesheet colours it in the page's theme by its classes under `.diagram` (`dc` is dc's own box). On the
  landing page such a figure goes to the side of its row, as a code block does.
- Every other code block is coloured by its language when the site is built, with Shiki in GitHub's light and dark
  themes (`lib/html.ts`), so the page sends no script for it. A bar above the block names the language (a block
  without one, and a specification, is "Text"), and holds a button that copies the code (`components/code-copy.tsx`).
- As the reader scrolls, the address follows the heading in view, and "On this page" marks that heading
  (`components/section-hash.tsx`). The address is replaced, never added, so Back leaves the page.

## Search

The header's search button, Cmd-K or Ctrl-K, and `/` open a search of the documentation (`components/search.tsx`).
Its index is [Pagefind](https://pagefind.app)'s: `pnpm build` runs `pagefind --site out` after `next build`, which
writes it to `out/pagefind/`, so the Pages workflow publishes it with the pages. What it indexes:

- The article of each documentation page (`data-pagefind-body` in `components/doc-page.tsx`), its code blocks too, so a
  word of the language such as `carry` is found. Not the sidebar, the header, the footer, the pager, the label and copy
  button of a code block, or a heading's `#`. The landing page has no such article and is not indexed.
- Each page under its sidebar group (Start here, Using dc, The specification language, Extension languages,
  Collectors, Deprecated collectors, Developing with dc), the filter `group`, which the dialog's select narrows the results by.
- Each `##` and `###` heading as a section of its page: a result shows the page (its title, its group and an excerpt
  with the match marked) and its best sections, each leading to its heading's anchor.

The dialog loads Pagefind's script on its first open, from under the site's base path, and only the parts of the
index a query needs after that. Under `pnpm dev` there is no index, and the dialog says so. To try search, build the
site and serve `out/` as static files:

```sh
pnpm build
python3 -m http.server 4000 --directory out   # http://localhost:4000
```

## Look

The tokens of colour, type and space are in `app/globals.css`, once for light and once for dark. The theme follows
the system until the reader picks light or dark with the button in the header; the choice is kept in the browser and
set before the page is painted. The mark in the header and the tab icon (`app/icon.svg`) is Descoped's, `|>o|`,
drawn as shapes in `components/brand.tsx`.

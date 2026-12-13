# dc specification language for VS Code

This extension colours the specifications of [Data Collector](https://github.com/descoped/data-collector-project)
(dc) in Visual Studio Code: files that end in `.dc`, and code blocks of Markdown named `dc` or `dcl`.

It colours with the TextMate grammar of the language, [`dc.tmLanguage.json`](../../docs/language/dc.tmLanguage.json),
which is written from the same tables as the language's documents, so a word a feature adds is coloured as the others
are. The extension adds the grammars of the plug-ins this repository ships that have words of their own (the query
language `css`, the fetcher `browser` and the connector `sharepoint`), each injected into the language's grammar. The
grammars are the same files the documentation site colours its examples with ([The grammar of the
colours](../../docs/language/README.md#the-grammar-of-the-colours)).

It also sets `//` as the comment of a line, the brackets `{ }` and `( )`, and the quotes `"` and `'` that close by
themselves.

## What it does not do

It only colours. A TextMate grammar reads a line by patterns, not by the grammar of the language, so a name that is
also a word may now and then be coloured as the word, and a mistake is not shown. To check a specification, use
`just check <file>` in this repository, which checks it in the server's image as the server's
`POST /specifications/validate` does, or that endpoint itself, which gives each mistake with its code, line and column
([REST API](../../docs/user/rest-api.md#check-a-specification)).

## Install it

The extension is built, not published: it is on neither the Visual Studio Marketplace nor Open VSX until dc 4.0.0 is
released. Every run of CI builds it as the artifact `dc-language-0.0.0.vsix`:

1. Open a run of the workflow [CI](https://github.com/descoped/data-collector-project/actions/workflows/ci.yml) on
   `master`, and download the artifact `dc-language-0.0.0.vsix` at the bottom of its page. It is the file itself, not
   zipped. CI keeps it for 7 days, and runs on `master` every night. `gh run download` unpacks an artifact into a
   folder of its name, so take the file from the page.
2. Install it: `code --install-extension dc-language-0.0.0.vsix --force`, or, in VS Code, *Extensions*, the menu
   `...`, *Install from VSIX...*. `--force` replaces a build installed before, which has the same version.

Or build it from a checkout and install it in one step, with Node, pnpm and `just`, from the root of the repository:

```sh
just vscode-install      # build it and install it, over the build installed before
just vscode-uninstall    # remove it
```

Or build it by hand:

```sh
cd editors/vscode
pnpm install
pnpm build      # dc-language-0.0.0.vsix
pnpm test       # colours real specifications and checks a few of the colours
```

Its version is `0.0.0` until dc 4.0.0 is released: a build of the extension is a build of `master`, not a release.

## Plug-ins of other authors

A plug-in with words of its own keeps its own TextMate grammar beside its reference, `<name>.tmLanguage.json`, injected
into the language's grammar (`source.dc`) ([Writing a plug-in](../../docs/developer/plugins.md)). This extension adds
the grammars of the plug-ins in this repository only. The grammar of a plug-in of another author is added by an
extension of its own that contributes it with `"injectTo": ["source.dc"]`, beside this one.

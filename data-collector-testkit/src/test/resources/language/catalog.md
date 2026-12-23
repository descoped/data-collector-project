---
title: "catalog 1"
description: >-
  The connector catalog 1, made up for tests: a catalog of books.
---

# catalog 1: The catalog

## An example

```dc
specification CATALOG "Collect a catalog" {
  uses api 1, auth 1, catalog 1
  topic "catalog"
  source "https://source.test"

  auth library oauth {
    issuer "https://login.test/library"
    client id "dc-library"
    client secret "library-secret"
    grant client credentials
  }

  catalog books {
    auth library
    shelves all {
      books all
      pages
    }
    files up to 1 MB
  }
}
```

The function reads every shelf of the made-up catalog with the login `library`, each book and its pages, and stores
each file up to 1 MB.

## Grammar

```ebnf
catalog-function   = "catalog" name "{" catalog-block "}" ;
catalog-block      = { catalog-line } ;
catalog-line       = "auth" name
                   | "shelves" ( "all" | string { "," string } ) "{" catalog-shelf-block "}"
                   | "files" ( "none" | "up" "to" number "MB" )
                   | "every" duration [ "from" name ]
                   | "tag" "(" value ")" ;
catalog-shelf-block = { catalog-shelf-line } ;
catalog-shelf-line = "books" ( "all" | data-name { "," data-name } )
                   | "pages" [ "with" "auth" login "at" string ] ;
```

<!-- generated about -->
| | |
|---|---|
| Feature | `catalog` |
| Version | 1 |
| Kind | connector |
| Uses line | `uses catalog 1` |
| Builds on | `api`, `auth` |
| JSON document | [`catalog-1.json`](catalog-1.json) |
<!-- end generated about -->

<!-- generated blocks -->
| Block | Description | Lines, in order | Requires at least one |
|---|---|---|---|
| `catalog` | What a catalog's function reads. | the login, then the shelves, then the content | a shelves |
| `catalog-shelf` | What is read of a shelf. | the lines |  |
<!-- end generated blocks -->

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `catalog` | `specification`, the functions | `"catalog" name "{" catalog-block "}"` |  | Reads a made-up catalog of books, for tests. |
| `shelves` | `catalog`, the shelves | `"shelves" ( "all" \| string { "," string } ) "{" catalog-shelf-block "}"` |  | The shelves read, and what of them. |
| `books` | `catalog-shelf`, the lines | `"books" ( "all" \| data-name { "," data-name } )` | once; default: `all` | The books of a shelf that are read. |
| `pages` | `catalog-shelf`, the lines | `"pages" [ "with" "auth" login "at" string ]` | once | The pages of the books are read too: at the source, or with another login than the block's at an origin that login lists. |
| `files` | `catalog`, the content | `"files" ( "none" \| "up" "to" number "MB" )` | once; default: `up to 250 MB` | Which files' content is stored. |
| `every` | `catalog`, the content | `"every" duration [ "from" name ]` | once | How often the catalog is read again. |
| `tag` | `catalog`, the content | `"tag" "(" value ")"` |  | A tag the catalog's requests send, which may come from the operator's configuration. |
<!-- end generated words -->

<!-- generated takes -->
| Keyword | Feature | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|---|
| `auth` | `auth` | `catalog`, the login | `"auth" name` | once | The login whose session every request of the connector sends, except a request that the connector's keywords send with another login of the block. The request must target the origin of the source's URL or an origin the login lists. |
<!-- end generated takes -->

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `catalog.out-of-range` | A number of megabytes above 1000. |
| `catalog.reset` | The catalog refused a link of a shelf: the shelf is listed again from its start. |
<!-- end generated codes -->

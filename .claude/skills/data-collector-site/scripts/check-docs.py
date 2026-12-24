#!/usr/bin/env python3
"""Static checks of dc's documentation against the standard of the skill data-collector-site.

Run from the repository's root:

    python3 .claude/skills/data-collector-site/scripts/check-docs.py [--summary] [paths...]

With no paths it reads docs/**/*.md, plugins/*/docs/*.md, collectors/README.md, collectors/*/README.md and the
landing page, and the SVG figures of docs/*/images. It reports, per file:

  errors    a real source in an example (a host or a name outside the allowed ones, in code), a run stamp (when,
            where or on which commit something was run), an SVG figure without role="img", <title> or <desc>
  warnings  a command or specification line over 78 characters, an unmarked dc fragment, hype words, TED-talk habits and roundabout phrases, tables that break the table rules, a heading
            straight after a heading, headings deeper than ####, paragraphs of more than five sentences, pages of
            more than 4,000 words (not reference pages)

It exits 1 when there is an error. A warning is read and fixed, or left with a reason. The checks are deliberately
simple text checks: they point a reviewer at a line, they do not judge the page.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path.cwd()

# Hosts an example may use: reserved for documentation (RFC 2606, RFC 6761), loopback, and documentation addresses.
ALLOWED_HOST = re.compile(
    r"^(?:[a-z0-9-]+\.)*(?:example\.(?:com|org|net)|example|test|localhost|invalid)$"
    r"|^localhost$|^127\.0\.0\.1$|^0\.0\.0\.0$|^\[?::1\]?$"
    r"|^192\.0\.2\.\d+$|^198\.51\.100\.\d+$|^203\.0\.113\.\d+$|^\[?2001:db8:.*$"
    # private networks, in an operator's configuration
    r"|^10\.\d+\.\d+\.\d+$|^192\.168\.\d+\.\d+$|^172\.(1[6-9]|2\d|3[01])\.\d+\.\d+$"
    # a service of a compose setup, which has no dot, and Docker's name for the machine
    r"|^[a-z][a-z0-9-]*$|^host\.docker\.internal$"
    # the metadata address, which a page shows refused
    r"|^169\.254\.169\.254$"
    # dc's own places and the standards an example names (a namespace, a repository)
    r"|^(github\.com|dc\.descoped\.io|maven\.descoped\.io|repo\.maven\.apache\.org|"
    r"token\.actions\.githubusercontent\.com|www\.w3\.org|docs\.oasis-open\.org|www\.sitemaps\.org|json-schema\.org)$",
    re.I)
# Names of real sources that belong in the Collectors section, not in a general page's examples.
REAL_NAMES = re.compile(
    r"\b(brreg|enhetsregister\w*|br[øo]nn[øo]ysund\w*|maskinporten|altinn|skatteetaten|tolletaten|ssb\.no|helseid|"
    r"freg|sirius|toll-tvinn|moveit|atlassian|confluence|contoso|graph\.microsoft\.com|login\.microsoftonline\.com|"
    r"sharepoint\.com)\b", re.I)
# Where real sources are in place: the collectors, and the product-bound plug-ins' references.
REAL_ALLOWED = [re.compile(p) for p in (r"^collectors/", r"^plugins/connector-sharepoint/docs/")]
HYPE = re.compile(
    r"\b(powerful|seamless(?:ly)?|robust|effortless(?:ly)?|blazing|enterprise-grade|cutting-edge|best-in-class|"
    r"revolutionary|supercharge|unlock|leverage|simply|just|easy|easily|obviously|of course|imagine|let's)\b|!(?=\s|$)",
    re.I)
# Roundabout phrases dc's docs once used where the field has a term (references/authoring.md, the terms).
ROUNDABOUT = re.compile(
    r"\bof (?:its|their|your) own\b|\bmade[- ]up\b|\bgives? (?:\w+ ){0,3}back\b|\b(?:is|are|was) answered\b"
    r"|\banswers?\b|\bmistakes?\b|\bstores? of host state\b|\breaders? of API documents\b"
    r"|\bproviders? of (?:functions|signers)\b|\b(?:an? |the )texts?\b(?! (?:file|editor|field|box|value))|\btried again\b|\bstarts? (?:\w+ )?over\b"
    r"|\bin force\b|\banew\b|\bamong (?:them|it)\b|\bby hand\b|\bwho has access\b|\bgo(?:es)? on\b"
    r"|\bheld (?:to|by)\b|\binstances? of dc\b|\bfeatures? of the language\b|\bwords? of the language\b",
    re.I)
# A page describes dc as it is: no when, where or on which commit something was run or checked.
RUN_STAMP = re.compile(
    r"\bon (?:master|main) at\b|\bcommit `?[0-9a-f]{7,40}\b|\bat `[0-9a-f]{7,40}`"
    r"|\b(?:run|ran|checked|verified|measured|tested)\b[^.]{0,40}\b20\d\d-\d\d-\d\d", re.I)
REFERENCE = re.compile(r"^(docs/language/|plugins/.*/docs/|docs/user/(configuration|rest-api)\.md)")
URL_HOST = re.compile(r"\bhttps?://([^/\s\"'`<>)\]]+)", re.I)


def files(args):
    if args:
        return [pathlib.Path(a) for a in args]
    found = sorted(ROOT.glob("docs/**/*.md")) + sorted(ROOT.glob("plugins/*/docs/*.md"))
    found += [p for p in [ROOT / "collectors/README.md"] if p.exists()] + sorted(ROOT.glob("collectors/*/README.md"))
    found += [p for p in [ROOT / "site/content/landing/home.md"] if p.exists()]
    found += sorted(ROOT.glob("docs/*/images/*.svg")) + sorted(ROOT.glob("docs/images/*.svg"))
    return found


def rel(path):
    try:
        return path.resolve().relative_to(ROOT.resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def host_of(netloc):
    host = netloc.replace("\\", "").split("=")[0].split("@")[-1]
    if host.startswith("["):
        return host.split("]")[0] + "]"
    return host.split(":")[0].strip(".").lower()


def check_svg(_name, text):
    problems = []
    if 'role="img"' not in text:
        problems.append(("error", 1, 'the figure has no role="img"'))
    if "<title" not in text:
        problems.append(("error", 1, "the figure has no <title>"))
    if "<desc" not in text:
        problems.append(("error", 1, "the figure has no <desc>"))
    return problems


def check_markdown(name, text):
    problems = []
    real_ok = any(p.search(name) for p in REAL_ALLOWED)
    lines = text.split("\n")
    in_code, fence, lang, block_start, generated = False, "", "", 0, False
    code_lines, prev_heading, words = [], None, 0
    paragraph, para_start = [], 0
    table, table_start = [], 0

    def flush_paragraph():
        if paragraph:
            sentences = re.findall(r"[.?!](?:\s|$)", " ".join(paragraph))
            if len(sentences) > 5:
                problems.append(("warning", para_start, f"a paragraph of {len(sentences)} sentences (at most 5)"))
        paragraph.clear()

    def flush_table():
        if len(table) >= 3 and not generated:
            rows = [[c.strip() for c in r.strip().strip("|").split("|")] for r in table]
            body = rows[2:]
            cols = len(rows[0])
            if len(body) > 12:
                problems.append(("warning", table_start, f"a table of {len(body)} rows (split it above about 12)"))
            if cols > 4:
                problems.append(("warning", table_start, f"a table of {cols} columns (at most about 4)"))
            for i, row in enumerate(body):
                key = row[0].strip() if row else ""
                code_only = re.fullmatch(r"`[^`]+`", key) and len(key) <= 82
                if key and not code_only and len(re.sub(r"[`*\[\]]|\(.*?\)", "", key)) > 30:
                    problems.append(("warning", table_start + 2 + i, f"a long key in the left column: {row[0][:50]}"))
                for cell in row[1:]:
                    n = len(re.sub(r"`[^`]*`", "x", cell).split())
                    if n > 25:
                        problems.append(("warning", table_start + 2 + i, f"a cell of {n} words (at most about 25)"))
                        break
        table.clear()

    for number, line in enumerate(lines, 1):
        stripped = line.strip()
        if stripped.startswith("<!-- generated"):
            generated = True
        if stripped.startswith("<!-- /generated") or stripped.startswith("<!-- end generated"):
            flush_table()  # the generated table ends here, before the flag is cleared
            generated = False
        opener = re.match(r"^(`{3,}|~{3,})\s*([\w+-]*)", stripped)
        if opener and not in_code:
            flush_paragraph(); flush_table()
            in_code, fence, lang, block_start, code_lines = True, opener.group(1), opener.group(2), number, []
            pending = ""
            prev_heading = None
            continue
        if in_code:
            if stripped.startswith(fence):
                in_code = False
                if lang in ("dc", "dcl"):
                    marker = next((lines[i].strip() for i in range(block_start - 2, -1, -1) if lines[i].strip()), "")
                    first = next((l.strip() for l in code_lines if l.strip() and not l.strip().startswith("//")), "")
                    if not first.startswith("specification") and not re.match(r"<!-- (fragment|mistake)", marker):
                        problems.append(("warning", block_start, "a dc fragment not marked <!-- fragment -->"))
            else:
                code_lines.append(line)
                if lang == "console":
                    # a command starts with "$ " and goes on while its line ends in \ or a quote is open
                    if line.startswith("$ "):
                        pending = line
                        command = True
                    elif pending and (pending.rstrip().endswith("\\") or pending.count("'") % 2 == 1):
                        pending += "\n" + line
                        command = True
                    else:
                        pending, command = "", False
                else:
                    command = lang in ("sh", "shell", "bash", "dc", "dcl")
                if command and len(line) > 78:
                    problems.append(("warning", number, f"a code line of {len(line)} characters wraps at 1280 px"))
                if not real_ok:
                    for netloc in URL_HOST.findall(line):
                        host = host_of(netloc)
                        if host and not ALLOWED_HOST.match(host) and "${" not in netloc:
                            problems.append(("error", number, f"a real host in an example: {host}"))
                    m = REAL_NAMES.search(line)
                    if m:
                        problems.append(("error", number, f"a real source in an example: {m.group(0)}"))
            continue
        # outside code
        words += len(re.sub(r"`[^`]*`", "x", line).split())
        heading = re.match(r"^(#{1,6})\s", line)
        if heading:
            flush_paragraph(); flush_table()
            level = len(heading.group(1))
            if prev_heading is not None and level > prev_heading:
                problems.append(("warning", number, "a heading straight after a heading, with no text between"))
            if level > 4:
                problems.append(("warning", number, "a heading deeper than ####"))
            prev_heading = level
            continue
        if stripped:
            prev_heading = None
        if stripped.startswith("|"):
            flush_paragraph()
            if not table:
                table_start = number
            table.append(stripped)
            continue
        flush_table()
        if not stripped or stripped.startswith(("- ", "* ", "<!--", ">")) or re.match(r"^\d+\. ", stripped):
            flush_paragraph()
        else:
            if not paragraph:
                para_start = number
            paragraph.append(stripped)
        prose = re.sub(r"`[^`]*`", "", line)
        prose = re.sub(r"\]\([^)]*\)", "]", prose)
        stamp = RUN_STAMP.search(prose)
        if stamp:
            problems.append(("error", number, f"a run stamp (when or where something was run): {stamp.group(0)!r}"))
        for m in HYPE.finditer(prose):
            problems.append(("warning", number, f"a word to leave out: {m.group(0)!r}"))
        for m in ROUNDABOUT.finditer(prose):
            problems.append(("warning", number, f"a roundabout phrase, use the term: {m.group(0)!r}"))
        if not real_ok:
            for m in re.finditer(r"`([^`]*)`", line):
                for netloc in URL_HOST.findall(m.group(1)):
                    host = host_of(netloc)
                    if host and not ALLOWED_HOST.match(host) and "${" not in netloc:
                        problems.append(("error", number, f"a real host in an example: {host}"))
            m = REAL_NAMES.search(prose)
            # the one sentence allowed: it links to the collector that meets the source
            if m and not re.search(r"\]\([^)]*collectors/[\w-]+/README\.md", line):
                problems.append(("warning", number, f"a real source named: {m.group(0)} (one sentence and a link at most)"))
    flush_paragraph(); flush_table()
    if words > 4000 and not REFERENCE.search(name):
        problems.append(("warning", 1, f"{words:,} words: split a guide or concept page above about 4,000"))
    return problems, words


def main(argv):
    summary = "--summary" in argv
    paths = files([a for a in argv if not a.startswith("--")])
    errors = warnings = 0
    rows = []
    for path in paths:
        name = rel(path)
        text = path.read_text(encoding="utf-8")
        if name.endswith(".svg"):
            problems, words = check_svg(name, text), 0
        else:
            problems, words = check_markdown(name, text)
        e = sum(1 for p in problems if p[0] == "error")
        w = len(problems) - e
        errors += e
        warnings += w
        rows.append((name, words, e, w))
        if problems and not summary:
            print(f"\n{name}")
            for kind, line, message in sorted(problems, key=lambda p: (p[1], p[0])):
                print(f"  {kind:7} {line:5}  {message}")
    print("\n| File | Words | Errors | Warnings |\n|---|---|---|---|")
    for name, words, e, w in rows:
        if e or w or summary:
            print(f"| `{name}` | {words:,} | {e} | {w} |")
    print(f"\n{len(paths)} files, {errors} errors, {warnings} warnings")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

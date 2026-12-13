#!/usr/bin/env python3
"""Copies what the Claude Code plug-in `dc` bundles from this repository, so that the plug-in installs on its own.

The plug-in is installed without the rest of the repository, so its documents, its compose files and its example
specifications are copies of the repository's: this script makes them, and `--check` fails when a copy is not what the
script makes of its source. Nothing in `claude-plugin/dc/docs` or `claude-plugin/dc/assets` is edited by hand.

    python3 claude-plugin/sync.py            write the copies
    python3 claude-plugin/sync.py --check    fail when a copy differs from its source (CI runs this)

A relative link of a copied document is rewritten: to the copy when its target is copied too, to the file on GitHub
when it is not (the code, the other documents of the repository).
"""
import posixpath
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PLUGIN = "claude-plugin/dc"
GITHUB = "https://github.com/descoped/data-collector-project"

LANGUAGE = ["README", "core", "api", "crawl", "journey", "auth", "jq", "xpath", "regex"]
EXTENSIONS = {"css": "plugins/query-css/docs/css.md",
              "browser": "plugins/fetcher-browser/docs/browser.md",
              "sharepoint": "plugins/connector-sharepoint/docs/sharepoint.md"}


def sources() -> dict[str, str]:
    """The copies of documents: the source of each, by its path in the repository, to its path in the plug-in."""
    copies = {"docs/glossary.md": "docs/glossary.md", "docs/whats-new.md": "docs/whats-new.md",
              "docs/extensions/README.md": "docs/extensions/README.md"}
    for document in sorted((ROOT / "docs/user").glob("*.md")):
        copies[f"docs/user/{document.name}"] = f"docs/user/{document.name}"
    for name in LANGUAGE:
        copies[f"docs/language/{name}.md"] = f"docs/language/{name}.md"
    for name, source in EXTENSIONS.items():
        copies[source] = f"docs/extensions/{name}.md"
    return copies


def assets() -> dict[str, str]:
    """The copies of files that are not documents: the Acme stand-in, the two examples of a crawl and a journey."""
    copies = {}
    for file in sorted((ROOT / "examples/compose/acme").rglob("*")):
        if file.is_file():
            relative = file.relative_to(ROOT).as_posix()
            copies[relative] = "assets/acme/" + file.relative_to(ROOT / "examples/compose/acme").as_posix()
    copies["examples/compose/crawl/crawl.dc"] = "assets/examples/crawl.dc"
    copies["examples/compose/journey/journey.dc"] = "assets/examples/journey.dc"
    return copies


def replace_once(text: str, old: str, new: str, source: str) -> str:
    if text.count(old) != 1:
        raise SystemExit(f"{source}: expected exactly one occurrence of {old!r}, found {text.count(old)}: "
                         "the compose file changed, so claude-plugin/sync.py must follow it")
    return text.replace(old, new)


def compose() -> dict[str, str]:
    """The base compose file and the setup acme, as the plug-in runs them: from the image, beside its own folder."""
    base = (ROOT / "data-collector-server/compose.yaml").read_text(encoding="utf-8")
    base = replace_once(base, "    build: .\n", "", "compose.yaml")
    base = replace_once(base, "${DC_IMAGE:-data-collector:dev}", "${DC_IMAGE:-descoped/data-collector:latest}",
                        "compose.yaml")
    base = replace_once(base, "# A whole dc to try on one machine: the server, built from this repository, and a browser",
                        "# A whole dc to try on one machine: the server, from its image, and a browser", "compose.yaml")
    base = replace_once(base, "(just sets DC_USER to its uid, in group 0, which the image lets",
                        "(dc-up.sh sets DC_USER to its uid, in group 0, which the image lets", "compose.yaml")
    base = replace_once(base, "(just jmx); nothing answers here otherwise",
                        "(DC_JMX_PORT); nothing answers here otherwise", "compose.yaml")
    base = base[base.index("name: dc"):]
    base = ("# dc and the browser that the crawls which render pages use, from the plug-in dc of Claude Code.\n"
            "# The image is DC_IMAGE (descoped/data-collector:latest, or one you built: DC_IMAGE=data-collector:dev).\n"
            "# Every port is published on 127.0.0.1 only. What dc collects is written to ./local/rawdata.\n"
            "# Start it with scripts/dc-up.sh, which makes the token and the folders this file reads.\n") + base
    acme = (ROOT / "data-collector-server/compose.acme.yaml").read_text(encoding="utf-8")
    acme = acme.replace("../examples/compose/acme/", "./acme/")
    acme = acme[acme.index("services:"):]
    acme = ("# The setup acme: a stand-in for Acme, the made-up company the examples collect from (see ./acme/README.md).\n"
            "# With compose.yaml: scripts/dc-up.sh acme\n") + acme
    postgres = (ROOT / "data-collector-server/compose.postgres.yaml").read_text(encoding="utf-8")
    postgres = replace_once(postgres, "# With compose.yaml: just up postgres. The database is kept in the volume postgres; just clean removes it.",
                            "# With compose.yaml: scripts/dc-up.sh postgres. The database is kept in the volume postgres;\n"
                            "# scripts/dc-down.sh --clean removes it.", "compose.postgres.yaml")
    return {"assets/compose.yaml": base, "assets/compose.acme.yaml": acme, "assets/compose.postgres.yaml": postgres}


LINK = re.compile(r"(\]\(|^\[[^\]]+\]:\s*)(<?)([^)\s>]+)(>?)", re.M)


def rewrite(text: str, source: str, destination: str, copied: dict[str, str]) -> str:
    """Rewrites the relative links of a copied document, as the module's description says."""
    source_dir = posixpath.dirname(source)
    destination_dir = posixpath.dirname(destination)

    def link(match: re.Match) -> str:
        head, open_, target, close = match.groups()
        if re.match(r"([a-z][a-z0-9+.-]*:|#|/)", target):
            return match.group(0)
        path, _, fragment = target.partition("#")
        resolved = posixpath.normpath(posixpath.join(source_dir, path))
        suffix = "#" + fragment if fragment else ""
        if resolved in copied:
            relative = posixpath.relpath(copied[resolved], destination_dir)
            return f"{head}{open_}{relative}{suffix}{close}"
        kind = "tree" if (ROOT / resolved).is_dir() else "blob"
        return f"{head}{open_}{GITHUB}/{kind}/master/{resolved}{suffix}{close}"

    return LINK.sub(link, text)


def expected() -> dict[str, str | bytes]:
    """Every file of the plug-in's docs and assets, by its path in the plug-in, with what it must hold."""
    documents = sources()
    # a document's link may point to a document of the plug-in, to an asset or to the repository
    copied = {**documents, **assets()}
    made: dict[str, str | bytes] = {}
    for source, destination in documents.items():
        text = (ROOT / source).read_text(encoding="utf-8")
        made[destination] = rewrite(text, source, destination, copied)
    for source, destination in assets().items():
        file = ROOT / source
        if file.suffix == ".md":
            made[destination] = rewrite(file.read_text(encoding="utf-8"), source, destination, copied)
        elif file.suffix in {".dc", ".yaml", ".yml", ".json", ".conf", ".js", ".html", ".xml", ".txt", ""}:
            try:
                made[destination] = file.read_text(encoding="utf-8")
            except UnicodeDecodeError:
                made[destination] = file.read_bytes()
        else:
            made[destination] = file.read_bytes()
    made.update(compose())
    return made


IMAGE = re.compile(rb"(image:\s*)\S+")


def differs(destination: str, found: bytes, data: bytes, check: bool) -> bool:
    """Whether a copy differs from what is made. The image references of a compose file are Renovate's, which bumps
    them in the repository's files: a check does not compare them, a sync writes the current ones."""
    if check and destination.endswith((".yaml", ".yml")):
        return IMAGE.sub(rb"\1", found) != IMAGE.sub(rb"\1", data)
    return found != data


def main() -> int:
    check = "--check" in sys.argv[1:]
    made = expected()
    plugin = ROOT / PLUGIN
    problems = []
    for destination, content in sorted(made.items()):
        file = plugin / destination
        data = content if isinstance(content, bytes) else content.encode()
        if not file.is_file() or differs(destination, file.read_bytes(), data, check):
            problems.append(f"differs: {PLUGIN}/{destination}")
            if not check:
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_bytes(data)
    for folder in ("docs", "assets"):
        for file in sorted((plugin / folder).rglob("*")):
            relative = file.relative_to(plugin).as_posix()
            if file.is_file() and relative not in made:
                problems.append(f"left over: {PLUGIN}/{relative}")
                if not check:
                    file.unlink()
    if check and problems:
        print("\n".join(problems))
        print("\nThe plug-in's copies are not what claude-plugin/sync.py makes of their sources: "
              "run python3 claude-plugin/sync.py and commit the result.")
        return 1
    if not check:
        print(f"{len(made)} files written, {len(problems)} changed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

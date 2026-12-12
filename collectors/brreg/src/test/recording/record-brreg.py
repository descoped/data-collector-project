#!/usr/bin/env python3
"""Records the Brreg (Enhetsregisteret) answers the golden runs of the collector's three specifications need.

Run from the repository root:  python3 collectors/brreg/src/test/recording/record-brreg.py
It replaces collectors/brreg/src/test/resources/recorded/enhetsregisteret-{enheter,updates,download}/; then run the
collector's golden runs with -Dgolden.update=true, read the golden files' diff, and commit both.

It follows the specifications' requests as dc makes them (the same targets, in the same order) and keeps:
- only the content-type header (no cookies, no dates);
- every entry, but each unit keeps only the fields in UNIT_KEPT: no address, email, phone, website or free text,
  since the repository is public and those name or reach private persons. A sole proprietorship (organisasjonsform
  ENK, or a foreign one: foretaksformIHjemlandet ENK) is named after its owner, so its name becomes "ENK <number>"
  (redact below). The update feed itself holds numbers, dates and links only and is kept as answered;
- for the download, the first entries of the full file, as a gzip JSON array.
"""
import gzip
import json
import os
import shutil
import sys
import urllib.error
import urllib.request
import zlib

BASE = "https://data.brreg.no"
ROOT = "collectors/brreg/src/test/resources/recorded"
ENHETER_PAGES = 4          # enhetsregisteret-test publishes pages 0..2 and is cut at page 3 (EnheterGoldenRunTest)
UPDATES_PAGES = 3          # enhetsregisteret-updates publishes two pages and is cut at the third
UPDATES_OFFSET = "2021-03-11T00:00:00.000Z"   # the since of collectors/brreg/specs/enhetsregisteret-updates-spec.dc
DOWNLOAD_ENTRIES = 30


def fetch(target, accept="application/json"):
    request = urllib.request.Request(BASE + target, headers={"accept": accept, "user-agent": "dc-recorder"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.status, response.headers.get("content-type"), response.read()
    except urllib.error.HTTPError as e:
        return e.code, e.headers.get("content-type"), e.read()


def compact(document):
    return json.dumps(document, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


class Recording:
    def __init__(self, name):
        self.folder = os.path.join(ROOT, name)
        shutil.rmtree(self.folder, ignore_errors=True)
        os.makedirs(self.folder)
        self.exchanges = []

    def add(self, target, status, content_type, body, file):
        with open(os.path.join(self.folder, file), "wb") as out:
            out.write(body)
        self.exchanges.append({"method": "GET", "target": target, "status": status,
                               "headers": {"Content-Type": [content_type]}, "body": file})

    def save(self):
        with open(os.path.join(self.folder, "recording.json"), "w") as out:
            json.dump(self.exchanges, out, indent=2)
            out.write("\n")
        print(f"{self.folder}: {len(self.exchanges)} exchanges")


# an allow-list: a field Brreg adds later is left out until it is looked at
UNIT_KEPT = ("organisasjonsnummer", "navn", "organisasjonsform", "naeringskode1", "institusjonellSektorkode",
             "registreringsdatoEnhetsregisteret", "slettedato", "konkurs", "underAvvikling",
             "underTvangsavviklingEllerTvangsopplosning", "_links")


def is_sole_proprietorship(unit):
    return (unit.get("organisasjonsform", {}).get("kode") == "ENK"
            or unit.get("foretaksformIHjemlandet", {}).get("kode") == "ENK")


def redact(unit):
    kept = {key: unit[key] for key in UNIT_KEPT if key in unit}
    if is_sole_proprietorship(unit):
        kept["navn"] = "ENK " + unit["organisasjonsnummer"]
    return kept


def enheter():
    recording = Recording("enhetsregisteret-enheter")
    for page in range(ENHETER_PAGES):
        target = f"/enhetsregisteret/api/enheter/?page={page}&size=20"
        status, content_type, body = fetch(target)
        assert status == 200, (target, status)
        document = json.loads(body)
        document["_embedded"]["enheter"] = [redact(u) for u in document["_embedded"]["enheter"]]
        recording.add(target, status, content_type, compact(document), f"page-{page}.json")
    recording.save()


def updates():
    recording = Recording("enhetsregisteret-updates")
    target = f"/enhetsregisteret/api/oppdateringer/enheter?dato={UPDATES_OFFSET}&page=0&size=1"
    status, content_type, body = fetch(target)
    assert status == 200, (target, status)
    recording.add(target, status, content_type, body, "first-position.json")
    next_position = json.loads(body)["_embedded"]["oppdaterteEnheter"][0]["oppdateringsid"]
    for page in range(UPDATES_PAGES):
        target = f"/enhetsregisteret/api/oppdateringer/enheter?oppdateringsid={next_position}&page=0&&size=20"
        status, content_type, body = fetch(target)
        assert status == 200, (target, status)
        updates = json.loads(body)["_embedded"]["oppdaterteEnheter"]
        recording.add(target, status, content_type, body, f"page-{page}.json")
        # the last page is fetched and cut by the iteration limit, so its documents are not asked for
        if page < UPDATES_PAGES - 1:
            for update in updates:
                unit_target = update["_links"]["enhet"]["href"].removeprefix(BASE)
                unit_status, unit_type, unit_body = fetch(unit_target)
                # only what redact filtered is saved: a body that is not JSON stops the recording
                if not unit_type or "json" not in unit_type:
                    sys.exit(f"{unit_target}: not JSON ({unit_type}), so it cannot be redacted")
                unit_body = compact(redact(json.loads(unit_body)))
                recording.add(unit_target, unit_status, unit_type, unit_body, f"enhet-{update['oppdateringsid']}.json")
        next_position = updates[-1]["oppdateringsid"] + 1
    recording.save()


def download():
    recording = Recording("enhetsregisteret-download")
    target = "/enhetsregisteret/api/enheter/lastned"
    request = urllib.request.Request(BASE + target, headers={"user-agent": "dc-recorder"})
    decoder, decompressor, text, units = json.JSONDecoder(), zlib.decompressobj(16 + zlib.MAX_WBITS), "", []
    with urllib.request.urlopen(request, timeout=60) as response:
        content_type = response.headers.get("content-type")
        position = None
        while len(units) < DOWNLOAD_ENTRIES:
            chunk = response.read(64 * 1024)
            assert chunk, "the download ended early"
            text += decompressor.decompress(chunk).decode("utf-8", errors="ignore")
            if position is None:
                position = text.index("[") + 1
            while len(units) < DOWNLOAD_ENTRIES:
                rest = text[position:].lstrip(" \r\n\t,")
                try:
                    unit, end = decoder.raw_decode(rest)
                except json.JSONDecodeError:
                    break
                position = len(text) - len(rest) + end
                units.append(redact(unit))
    body = gzip.compress(compact(units), mtime=0)
    recording.add(target, 200, content_type, body, "enheter.json.gz")
    recording.save()


if __name__ == "__main__":
    if not os.path.isdir(ROOT):
        sys.exit(f"run from the repository root: {ROOT} not found")
    enheter()
    updates()
    download()

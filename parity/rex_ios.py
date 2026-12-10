#!/usr/bin/env python3
"""Track Rex for iOS releases from Superlogical's public changelog, for the Rexling parity loop.

  rex_ios.py fetch      download the iOS changelog, record new releases and items, print what's new
  rex_ios.py pending    print items not yet triaged in parity/BACKLOG.md (JSON lines)
  rex_ios.py show ID    print one cached item (an item ID or a release anchor such as ios-1.0.1)

Rex for iOS is closed source: the loop re-implements the behaviour a note describes, never code.
Superlogical's note text stays in a local cache (selfhost/out/parity/rex-ios.json, gitignored);
the repository keeps links, item IDs and Rexling's own summaries only.

An item ID is the first 12 hex digits of the SHA-256 of the note's normalised text. A stable
release usually repeats its previews' notes in new words, so each item also records the earlier
item it most resembles (`dup_of`), and `pending` lists only items that are not duplicates.
Stdlib only.
"""
import argparse
import datetime
import difflib
import hashlib
import html.parser
import json
import os
import re
import sys
import tempfile
import urllib.request
from pathlib import Path

URL = "https://www.superlogical.com/rex/changelog?platform=ios"
ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / "selfhost" / "out" / "parity" / "rex-ios.json"
BACKLOG = ROOT / "parity" / "BACKLOG.md"
ANCHOR = re.compile(r"^ios-[0-9A-Za-z.\-]{1,64}$")
DUP_RATIO = 0.72
MAX_BYTES = 8 << 20


class ChangelogParser(html.parser.HTMLParser):
    """Collect <li class="release ..." id="ios-..."> blocks: time, title, build and note items."""

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.releases, self.cur, self.depth, self.field, self.item_depth = [], None, 0, None, None
        self.text = []

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if self.cur is None:
            if tag == "li" and "release" in (a.get("class") or "").split() and ANCHOR.match(a.get("id") or ""):
                self.cur = {"anchor": a["id"], "date": None, "title": "", "build": None, "items": []}
                self.depth = 1
            return
        if tag == "li":
            self.depth += 1
            if self.item_depth is None:
                self.item_depth, self.text = self.depth, []
            return
        if tag == "time" and a.get("datetime"):
            self.cur["date"] = a["datetime"]
        elif tag == "a" and self.field is None and not self.cur["title"]:
            self.field, self.text = "title", []
        elif tag == "span" and "build" in (a.get("class") or "").split():
            self.field, self.text = "build", []

    def handle_endtag(self, tag):
        if self.cur is None:
            return
        if tag == "a" and self.field == "title":
            self.cur["title"], self.field = "".join(self.text).strip(), None
        elif tag == "span" and self.field == "build":
            m = re.search(r"\d+", "".join(self.text))
            self.cur["build"], self.field = (int(m.group()) if m else None), None
        elif tag == "li":
            if self.item_depth is not None and self.depth == self.item_depth:
                note = " ".join("".join(self.text).split())
                if note:
                    self.cur["items"].append(note)
                self.item_depth = None
            self.depth -= 1
            if self.depth == 0:
                self.releases.append(self.cur)
                self.cur = None

    def handle_data(self, data):
        if self.cur is not None and (self.field or self.item_depth is not None):
            self.text.append(data)


def normalise(text):
    return " ".join(re.sub(r"^(fix|new)\s*:\s*", "", text.strip(), flags=re.I).lower().split())


def item_id(text):
    return hashlib.sha256(normalise(text).encode()).hexdigest()[:12]


def load_cache():
    if CACHE.exists():
        return json.loads(CACHE.read_text())
    return {"source": URL, "releases": {}, "items": {}}


def save_cache(cache):
    CACHE.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=CACHE.parent, prefix=".tmp-")
    with os.fdopen(fd, "w") as f:
        json.dump(cache, f, indent=1, ensure_ascii=False)
    os.replace(tmp, CACHE)


def download():
    req = urllib.request.Request(URL, headers={"User-Agent": "rexling-parity/1 (changelog reader)"})
    with urllib.request.urlopen(req, timeout=60) as r:
        body = r.read(MAX_BYTES + 1)
    if len(body) > MAX_BYTES:
        sys.exit("rex_ios.py: changelog page larger than expected")
    return body.decode("utf-8", "replace")


def cmd_fetch(a):
    cache = load_cache()
    parser = ChangelogParser()
    parser.feed(download() if not a.file else Path(a.file).read_text())
    if not parser.releases:
        sys.exit("rex_ios.py: no iOS releases found; the changelog markup may have changed")
    # Oldest first, so duplicates point at the earlier wording.
    releases = sorted(parser.releases, key=lambda r: (r["date"] or "", r["build"] or 0))
    seen_texts = [(i, normalise(v["text"])) for i, v in cache["items"].items()]
    new_releases, new_items = [], []
    now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat()
    for rel in releases:
        if rel["anchor"] not in cache["releases"]:
            new_releases.append(rel["anchor"])
        ids = []
        for text in rel["items"]:
            iid = item_id(text)
            ids.append(iid)
            if iid in cache["items"]:
                continue
            norm = normalise(text)
            best, ratio = None, 0.0
            for other, other_norm in seen_texts:
                r = difflib.SequenceMatcher(None, norm, other_norm).ratio()
                if r > ratio:
                    best, ratio = other, r
            cache["items"][iid] = {"text": text, "release": rel["anchor"], "first_seen": now,
                                   "dup_of": best if ratio >= DUP_RATIO else None,
                                   "similarity": round(ratio, 2)}
            seen_texts.append((iid, norm))
            new_items.append(iid)
        cache["releases"][rel["anchor"]] = {"title": rel["title"], "build": rel["build"],
                                            "date": rel["date"], "items": ids,
                                            "url": f"https://www.superlogical.com/rex/changelog?platform=ios#{rel['anchor']}"}
    cache["fetched_at"] = now
    save_cache(cache)
    fresh = [i for i in new_items if not cache["items"][i]["dup_of"]]
    print(json.dumps({"releases_total": len(cache["releases"]), "new_releases": new_releases,
                      "new_items": len(new_items), "new_unique_items": len(fresh)}))


def triaged_ids():
    if not BACKLOG.exists():
        return set()
    return set(re.findall(r"\bitem ([0-9a-f]{12})\b", BACKLOG.read_text()))


def cmd_pending(a):
    cache = load_cache()
    done = triaged_ids()
    order = {anchor: (r["date"] or "", r["build"] or 0) for anchor, r in cache["releases"].items()}
    rows = [(order.get(v["release"], ("", 0)), i, v) for i, v in cache["items"].items()
            if i not in done and (a.all or not v["dup_of"])]
    for _, iid, v in sorted(rows, key=lambda x: x[0], reverse=True):
        rel = cache["releases"].get(v["release"], {})
        print(json.dumps({"item": iid, "release": v["release"], "title": rel.get("title"),
                          "url": rel.get("url"), "dup_of": v["dup_of"], "text": v["text"]}, ensure_ascii=False))


def cmd_show(a):
    cache = load_cache()
    if a.id in cache["items"]:
        print(json.dumps({"item": a.id, **cache["items"][a.id]}, indent=1, ensure_ascii=False))
    elif a.id in cache["releases"]:
        rel = cache["releases"][a.id]
        print(json.dumps({**rel, "notes": [cache["items"][i]["text"] for i in rel["items"]]}, indent=1, ensure_ascii=False))
    else:
        sys.exit(f"rex_ios.py: no item or release {a.id!r} in the cache")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("fetch"); s.add_argument("--file", help="parse a saved copy of the page instead"); s.set_defaults(fn=cmd_fetch)
    s = sub.add_parser("pending"); s.add_argument("--all", action="store_true", help="include duplicates"); s.set_defaults(fn=cmd_pending)
    s = sub.add_parser("show"); s.add_argument("id"); s.set_defaults(fn=cmd_show)
    a = p.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()

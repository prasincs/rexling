#!/usr/bin/env python3
"""APK content digest: the APK without its signature.

    apk_content_digest.py APP.apk              print the content digest
    apk_content_digest.py A.apk B.apk          compare two APKs; list differing entries; exit 1 if any

The digest is SHA-256 over one line per ZIP entry, in archive order:
    <entry name> <compression method> <SHA-256 of the uncompressed bytes>
leaving out the signature: the APK Signing Block (v2/v3/v3.1, which is not a ZIP entry) and v1
signature files (META-INF/MANIFEST.MF, *.SF, *.RSA, *.DSA, *.EC). Two builds of one commit made
with different keys (CI's release key, a local development key) have the same content digest
exactly when they contain the same files, bytes and order. Standard library only.
"""
import hashlib
import re
import sys
import zipfile

V1_SIGNATURE = re.compile(r"^META-INF/(MANIFEST\.MF|[^/]+\.(SF|RSA|DSA|EC))$", re.I)


def entries(path):
    with zipfile.ZipFile(path) as z:
        for info in z.infolist():
            if info.is_dir() or V1_SIGNATURE.match(info.filename):
                continue
            yield info.filename, info.compress_type, hashlib.sha256(z.read(info)).hexdigest()


def digest(path):
    h = hashlib.sha256()
    for name, method, sha in entries(path):
        h.update(f"{name} {method} {sha}\n".encode())
    return h.hexdigest()


def main(argv):
    if len(argv) == 2:
        print(digest(argv[1]))
        return 0
    if len(argv) != 3:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    a, b = list(entries(argv[1])), list(entries(argv[2]))
    da, db = digest(argv[1]), digest(argv[2])
    print(f"{da}  {argv[1]}\n{db}  {argv[2]}")
    if da == db:
        print("content identical (signatures ignored)")
        return 0
    ma, mb = {n: (m, s) for n, m, s in a}, {n: (m, s) for n, m, s in b}
    for name in sorted(set(ma) | set(mb)):
        if name not in ma:
            print(f"only in B: {name}")
        elif name not in mb:
            print(f"only in A: {name}")
        elif ma[name] != mb[name]:
            what = "method" if ma[name][0] != mb[name][0] else "bytes"
            print(f"differs ({what}): {name}")
    if [n for n, _, _ in a] == [n for n, _, _ in b] and ma == mb:
        print("same entries, different order")
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))

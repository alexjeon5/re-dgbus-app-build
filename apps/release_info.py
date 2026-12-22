#!/usr/bin/env python3
"""Release notes and, for Android, latest.json. Used by the app-* workflows.

release_info.py notes            the newest section of CHANGES.md as the release body
release_info.py latest <apk>     latest.json for the update check of the Android app
Reads GITHUB_SHA, GITHUB_REF_NAME and APP_BUILD.
"""
import datetime, hashlib, json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
sha = os.environ.get("GITHUB_SHA", "0000000")


def changes():
    text = open(os.path.join(HERE, "CHANGES.md"), encoding="utf-8").read()
    m = re.search(r"^## [^\n]*\n(.*?)(?=^## |\Z)", text, re.S | re.M)
    return m.group(1).strip() if m else ""


def notes():
    # The text under the first heading, up to the rule, is what the update notice shows.
    return f"""## 바뀐 점

{changes()}

---

commit: {sha}
branch: {os.environ.get("GITHUB_REF_NAME", "")}
built: {now}
"""


def latest(apk):
    version = re.search(r'versionName = "([^"]+)"', open(os.path.join(HERE, "android/build.gradle.kts")).read()).group(1)
    digest = hashlib.sha256()
    with open(apk, "rb") as f:
        while block := f.read(1 << 20):
            digest.update(block)
    return json.dumps({
        "version_name": f"{version}-{sha[:7]}", "commit": sha[:7], "build_version": os.environ["APP_BUILD"],
        "date": now, "apk": os.path.basename(apk), "bytes": os.path.getsize(apk),
        "sha256": digest.hexdigest(), "notes": changes(),
    }, ensure_ascii=False, indent=1)


print(notes() if sys.argv[1] == "notes" else latest(sys.argv[2]), end="")

#!/usr/bin/env python3
"""Prepare and publish a version archive before changing the legacy alias.

All network mutations are behind the publish command. Unit tests use an
in-memory implementation of the API without credentials or network.
"""
import hashlib
import json
import re
import sys
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener, urlopen

APK = "switchyard-android.apk"
VERSION = "version.json"
CHECKSUM = "SHA256SUMS"
ALIAS = "android-latest"
FILES = {APK: "application/vnd.android.package-archive", VERSION: "application/json",
         CHECKSUM: "text/plain"}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def prepare(work, code, name, commit, changelog):
    if not re.fullmatch(r"[1-9][0-9]{0,8}", code):
        raise ValueError("Invalid versionCode")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", name):
        raise ValueError("versionName must be a numeric release version x.y.z")
    if not re.fullmatch(r"[a-f0-9]{40}", commit):
        raise ValueError("Invalid commit ID")
    # Notes must be deliberately finalized, not silently fabricated from Unreleased.
    text = changelog.read_text()
    pattern = r"^## (?:\[" + re.escape(name) + r"\]|" + re.escape(name) + r") - \d{4}-\d{2}-\d{2}\s*$"
    match = re.search(pattern, text, re.MULTILINE)
    if not match:
        raise ValueError(f"Add a dated '## {name} - YYYY-MM-DD' changelog section before publishing.")
    notes = re.split(r"^## ", text[match.end():], maxsplit=1, flags=re.MULTILINE)[0].strip()
    if not notes:
        raise ValueError("Version changelog section is empty")
    (work / VERSION).write_text(json.dumps({"versionCode": int(code), "versionName": name}) + "\n")
    (work / CHECKSUM).write_text("".join(f"{digest(work / fn)}  {fn}\n" for fn in (APK, VERSION)))
    (work / "release-plan.json").write_text(json.dumps({"code": int(code), "name": name,
                                                         "commit": commit, "notes": notes}))


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class GitHub:
    def __init__(self, repo, token):
        if repo != "Tickip/Switchyard":
            raise ValueError("Unexpected GitHub repository")
        self.base = "https://api.github.com/repos/" + repo
        self.repo = repo
        self.token = token
        self.opener = build_opener(NoRedirect())

    def request(self, method, path, body=None, *, data=None, mime=None, missing=False):
        url = self.base + path if path.startswith("/") else path
        parsed = urlsplit(url)
        if parsed.scheme != "https" or parsed.netloc not in ("api.github.com", "uploads.github.com"):
            raise ValueError("Unexpected GitHub API destination")
        headers = {"Authorization": "Bearer " + self.token, "Accept": "application/vnd.github+json",
                   "X-GitHub-Api-Version": "2022-11-28"}
        if body is not None:
            data = json.dumps(body).encode()
            mime = "application/json"
        if mime:
            headers["Content-Type"] = mime
        try:
            with self.opener.open(Request(url, data=data, headers=headers, method=method), timeout=120) as response:
                result = response.read()
                return json.loads(result) if result else None
        except HTTPError as exc:
            if missing and exc.code == 404:
                return None
            # Do not print response bodies, headers, or token-bearing request objects.
            raise RuntimeError(f"GitHub {method} {parsed.path}: HTTP {exc.code}") from None

    def asset(self, release, filename, path, mime):
        url = release["upload_url"].split("{", 1)[0]
        expected = f"https://uploads.github.com/repos/{self.repo}/releases/{release['id']}/assets"
        if url.lower() != expected.lower():
            raise ValueError("Unexpected release upload endpoint")
        return self.request("POST", url + "?" + urlencode({"name": filename}),
                            data=path.read_bytes(), mime=mime)

    def read_alias_version(self):
        # This is the same public URL installed clients use: no auth header.
        url = f"https://github.com/{self.repo}/releases/download/{ALIAS}/{VERSION}"
        with urlopen(url, timeout=20) as response:
            raw = response.read(16385)
        if len(raw) > 16384:
            raise ValueError("Legacy version metadata too large")
        return json.loads(raw)


def assets(api, release):
    rows = api.request("GET", f"/releases/{release['id']}/assets?per_page=100")
    if len(rows) >= 100:
        raise RuntimeError("Unexpectedly large asset list; inspect manually")
    result = {a["name"]: a for a in rows}
    if len(result) != len(rows):
        raise RuntimeError("Duplicate asset names; inspect manually")
    return result


def verify_asset(asset, path):
    if (asset.get("state") != "uploaded" or asset.get("size") != path.stat().st_size
            or asset.get("digest") != "sha256:" + digest(path)):
        raise RuntimeError(f"Missing or nonmatching asset digest: {asset.get('name')}")


def ref(api, tag):
    return api.request("GET", f"/git/ref/tags/{tag}", missing=True)


def ref_sha(row):
    if not row or row["object"]["type"] != "commit":
        raise RuntimeError("Expected direct commit tag; inspect manually")
    return row["object"]["sha"]


def release_at(api, tag):
    return api.request("GET", f"/releases/tags/{tag}", missing=True)


def create_draft(api, tag, plan):
    return api.request("POST", "/releases", {
        "tag_name": tag, "target_commitish": plan["commit"],
        "name": "Switchyard Android " + plan["name"], "body": plan["notes"],
        "draft": True, "prerelease": False, "make_latest": "false",
    })


def upload_complete(api, release, work, names):
    listed = assets(api, release)
    for filename in names:
        if filename in listed:
            verify_asset(listed[filename], work / filename)
        else:
            verify_asset(api.asset(release, filename, work / filename, FILES[filename]), work / filename)
    verify_complete(api, release, work, names)


def verify_complete(api, release, work, names):
    listed = assets(api, release)
    if set(listed) != set(names):
        raise RuntimeError("Unexpected archive asset(s); inspect manually")
    for filename in names:
        verify_asset(listed[filename], work / filename)


def archive(api, work, plan, tag):
    release = release_at(api, tag)
    existing_ref = ref(api, tag)
    if existing_ref and ref_sha(existing_ref) != plan["commit"]:
        raise RuntimeError("Version tag already points to another commit; never reuse a version")
    if release is not None:
        if not existing_ref or ref_sha(existing_ref) != plan["commit"]:
            raise RuntimeError("Existing version release does not have the intended commit tag")
        if release["draft"]:
            raise RuntimeError("Existing version draft needs manual inspection; do not overwrite it")
        # An interrupted alias update may be retried only when every archive byte matches.
        listed = assets(api, release)
        if set(listed) != set(FILES):
            raise RuntimeError("Existing version release has different assets")
        for filename in FILES:
            verify_asset(listed[filename], work / filename)
        return release
    if existing_ref:
        raise RuntimeError("Version tag already exists without its release; inspect manually")
    release = create_draft(api, tag, plan)
    upload_complete(api, release, work, FILES)
    published = api.request("PATCH", f"/releases/{release['id']}", {
        "draft": False, "make_latest": "true",
    })
    if published["draft"] or ref_sha(ref(api, tag)) != plan["commit"]:
        raise RuntimeError("Version release publication could not be verified")
    verify_complete(api, published, work, FILES)
    print(f"Published version archive {tag}.")
    return published


def rename(api, asset, name):
    updated = api.request("PATCH", f"/releases/assets/{asset['id']}", {"name": name})
    if updated["id"] != asset["id"] or updated["name"] != name:
        raise RuntimeError("Asset rename could not be verified")


def advance_alias(api, work, plan, old, previous_ref, tag):
    if old is None:
        draft = create_draft(api, ALIAS, plan)
        upload_complete(api, draft, work, (APK, VERSION))
        published = api.request("PATCH", f"/releases/{draft['id']}", {"draft": False, "make_latest": "false"})
        if published["draft"] or ref_sha(ref(api, ALIAS)) != plan["commit"]:
            raise RuntimeError("Initial compatibility release could not be verified")
        verify_complete(api, published, work, (APK, VERSION))
        return
    prior = assets(api, old)
    if set(prior) != {APK, VERSION}:
        raise RuntimeError("Legacy alias not in expected state; inspect staged/backup assets manually")
    suffix = "-staged-" + plan["name"]
    backup = "-previous-" + plan["name"]
    staged = {}
    # Upload and verify both new files before disturbing existing fixed URLs.
    for filename in (APK, VERSION):
        new = api.asset(old, filename + suffix, work / filename, FILES[filename])
        verify_asset(new, work / filename)
        staged[filename] = new
    now = assets(api, old)
    if set(now) != {APK, VERSION, APK + suffix, VERSION + suffix} or any(
        now[name]["id"] != a["id"] for name, a in prior.items()):
        raise RuntimeError("Legacy release changed during staging; stop and inspect")
    # GitHub cannot atomically swap two asset names. APK first, manifest last.
    # Until the last rename, old clients either see old metadata or a brief 404.
    # Keep both previous asset IDs until verification succeeds; no deletion on failure.
    try:
        for filename in (APK, VERSION):
            rename(api, prior[filename], filename + backup)
            rename(api, staged[filename], filename)
        api.request("PATCH", "/git/refs/tags/" + ALIAS, {"sha": plan["commit"], "force": True})
        if ref_sha(ref(api, ALIAS)) != plan["commit"]:
            raise RuntimeError("Alias tag update could not be verified")
        current = assets(api, old)
        for filename in (APK, VERSION):
            verify_asset(current[filename], work / filename)
        api.request("PATCH", f"/releases/{old['id']}", {
            "name": "Switchyard Android " + plan["name"] + " (compatibility)",
            "body": f"Compatibility download for installed clients. Version archive: {tag}.",
            "make_latest": "false",
        })
    except Exception:
        # Query actual state: an API timeout may have applied a rename.
        # Restore old fixed names, APK first; staged bytes remain for diagnosis.
        try:
            by_id = {a["id"]: a for a in assets(api, old).values()}
            for filename in (APK, VERSION):
                a = by_id[staged[filename]["id"]]
                b = by_id[prior[filename]["id"]]
                if a["name"] == filename:
                    rename(api, a, filename + suffix)
                if b["name"] != filename:
                    rename(api, b, filename)
            if ref_sha(ref(api, ALIAS)) != ref_sha(previous_ref):
                api.request("PATCH", "/git/refs/tags/" + ALIAS,
                            {"sha": ref_sha(previous_ref), "force": True})
        except Exception:
            print("Alias rollback incomplete. Inspect the legacy release and preserved assets.", file=sys.stderr)
        raise
    # Only remove the two previous alias assets after new assets are verified.
    for filename in (APK, VERSION):
        api.request("DELETE", f"/releases/assets/{prior[filename]['id']}")


def publish(api, work, plan):
    tag = "v" + plan["name"]
    old = release_at(api, ALIAS)
    previous_ref = ref(api, ALIAS)
    if old is None:
        if previous_ref:
            raise RuntimeError("Compatibility tag exists without release")
    else:
        if old.get("immutable") or old["draft"]:
            raise RuntimeError("Compatibility release cannot be changed; inspect repository policy")
        ref_sha(previous_ref)
        if set(assets(api, old)) != {APK, VERSION}:
            raise RuntimeError("Compatibility release has unexpected assets; inspect manually")
        old_version = api.read_alias_version()
        if type(old_version.get("versionCode")) is not int or old_version["versionCode"] <= 0:
            raise RuntimeError("Invalid existing compatibility metadata")
        if old_version["versionCode"] >= plan["code"]:
            raise RuntimeError("Version code must exceed the currently published compatibility version")
    archive(api, work, plan, tag)
    advance_alias(api, work, plan, old, previous_ref, tag)
    print(f"Published {tag} and refreshed {ALIAS} compatibility downloads.")


def main(argv):
    op, folder, *args = argv
    work = Path(folder)
    if op == "prepare":
        code, name, commit, changelog = args
        prepare(work, code, name, commit, Path(changelog))
    elif op == "publish":
        repo, = args
        token = (work / "token").read_text()
        (work / "token").unlink()
        plan = json.loads((work / "release-plan.json").read_text())
        publish(GitHub(repo, token), work, plan)
    else:
        raise ValueError("Unknown release operation")


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except Exception as exc:
        print(f"release_history: {exc}", file=sys.stderr)
        sys.exit(1)

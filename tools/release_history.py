#!/usr/bin/env python3
"""Prepare and publish a version archive before changing the legacy alias.

All network mutations are behind the publish command. Unit tests use an
in-memory implementation of the API without credentials or network.
"""
import copy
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


def read_plan(code, name, commit, changelog):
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
    return {"code": int(code), "name": name, "commit": commit, "notes": notes}


def verify_badging(text, code, name):
    # Both aapt and aapt2 emit this package line from the packaged manifest.
    lines = [line for line in text.splitlines() if line.startswith("package: ")]
    if len(lines) != 1:
        raise RuntimeError("Cannot identify exactly one compiled APK package")
    fields = re.findall(r"([A-Za-z][A-Za-z0-9]*)='([^']*)'", lines[0])
    for key, expected in (("name", "com.tickip.switchyard"),
                          ("versionCode", code), ("versionName", name)):
        values = [value for field, value in fields if field == key]
        if values != [expected]:
            raise RuntimeError(f"Compiled APK {key} differs from the expected release identity")


def prepare(work, code, name, commit, changelog):
    plan = read_plan(code, name, commit, changelog)
    (work / VERSION).write_text(json.dumps({"versionCode": plan["code"], "versionName": plan["name"]}) + "\n")
    (work / CHECKSUM).write_text("".join(f"{digest(work / fn)}  {fn}\n" for fn in (APK, VERSION)))
    (work / "release-plan.json").write_text(json.dumps(plan))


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

    def public_asset(self, tag, filename, limit):
        # This is the same public URL installed clients use: no auth header.
        if not re.fullmatch(r"(?:android-latest|v[0-9]+\.[0-9]+\.[0-9]+)", tag) or filename not in FILES:
            raise ValueError("Unexpected public download URL")
        url = f"https://github.com/{self.repo}/releases/download/{tag}/{filename}"
        with urlopen(url, timeout=120) as response:
            raw = response.read(limit + 1)
        if len(raw) > limit:
            raise ValueError("Public asset exceeds expected length")
        return raw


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


def validate_bundle(work, plan):
    expected = {"versionCode": plan["code"], "versionName": plan["name"]}
    if type(plan["code"]) is not int or plan["code"] <= 0 or json.loads((work / VERSION).read_bytes()) != expected:
        raise RuntimeError("Local version metadata does not match release plan")
    if type(json.loads((work / VERSION).read_bytes()).get("versionCode")) is not int:
        raise RuntimeError("Invalid local version code type")
    manifest = "".join(f"{digest(work / fn)}  {fn}\n" for fn in (APK, VERSION))
    if (work / CHECKSUM).read_bytes() != manifest.encode():
        raise RuntimeError("Local checksum does not match exact artifact bytes")


def read_bound_asset(api, tag, asset, filename, limit):
    raw = api.public_asset(tag, filename, limit)
    if (asset.get("state") != "uploaded" or asset.get("size") != len(raw)
            or asset.get("digest") != "sha256:" + hashlib.sha256(raw).hexdigest()):
        raise RuntimeError(f"Public {tag}/{filename} does not match REST asset metadata")
    return raw


def remote_version(api, release, listed):
    metadata = json.loads(read_bound_asset(api, release["tag_name"], listed[VERSION], VERSION, 16384))
    if type(metadata.get("versionCode")) is not int or metadata["versionCode"] <= 0:
        raise RuntimeError("Invalid remote version metadata")
    return metadata


def highest_archive(api, plan):
    seen = set()
    for page in range(1, 101):
        rows = api.request("GET", f"/releases?per_page=100&page={page}")
        for release in rows:
            tag = release["tag_name"]
            if release["draft"] or not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag):
                continue
            if tag in seen:
                raise RuntimeError("Release list changed during pagination")
            seen.add(tag)
            listed = assets(api, release)
            if set(listed) != set(FILES):
                raise RuntimeError("Published version archive is incomplete; inspect manually")
            metadata = remote_version(api, release, listed)
            if metadata.get("versionName") != tag[1:]:
                raise RuntimeError("Published version archive has inconsistent version name")
            manifest = read_bound_asset(api, tag, listed[CHECKSUM], CHECKSUM, 16384)
            expected = ""
            for filename in (APK, VERSION):
                a = listed[filename]
                digest_value = a.get("digest") or ""
                if a.get("state") != "uploaded" or not re.fullmatch(r"sha256:[a-f0-9]{64}", digest_value):
                    raise RuntimeError("Published version archive has invalid asset digest")
                expected += f"{digest_value[7:]}  {filename}\n"
            if manifest != expected.encode():
                raise RuntimeError("Published archive checksums do not match REST asset digests")
            ref_sha(ref(api, tag))
            if metadata["versionCode"] > plan["code"] or (
                    metadata["versionCode"] == plan["code"] and tag != "v" + plan["name"]):
                raise RuntimeError("Version code must exceed every published version archive")
        if len(rows) < 100:
            return
    raise RuntimeError("Too many release pages; inspect manually")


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


def archive(api, work, plan, tag, prior_alias):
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
        assert_latest(api, release)
        return release
    if existing_ref:
        raise RuntimeError("Version tag already exists without its release; inspect manually")
    release = create_draft(api, tag, plan)
    upload_complete(api, release, work, FILES)
    validate_bundle(work, plan)
    # Upload may be lengthy: repeat the global version and exact compatibility
    # fingerprint checks immediately before making this draft public as Latest.
    highest_archive(api, plan)
    expect_alias(api, prior_alias)
    current_ref = ref(api, tag)
    if current_ref and ref_sha(current_ref) != plan["commit"]:
        raise RuntimeError("Version tag changed while uploading; keep draft unpublished")
    published = api.request("PATCH", f"/releases/{release['id']}", {
        "draft": False, "make_latest": "true",
    })
    if published["draft"] or ref_sha(ref(api, tag)) != plan["commit"]:
        raise RuntimeError("Version release publication could not be verified")
    verify_complete(api, published, work, FILES)
    assert_latest(api, published)
    print(f"Published version archive {tag}.")
    return published



def assert_latest(api, release):
    latest = api.request("GET", "/releases/latest")
    if latest["id"] != release["id"] or latest["tag_name"] != release["tag_name"]:
        raise RuntimeError("Version archive is not marked Latest")


def rename(api, asset, name):
    updated = api.request("PATCH", f"/releases/assets/{asset['id']}", {"name": name})
    if updated["id"] != asset["id"] or updated["name"] != name:
        raise RuntimeError("Asset rename could not be verified")


def asset_fingerprint(a):
    if (type(a.get("id")) is not int or type(a.get("size")) is not int or a["size"] <= 0
            or a.get("state") != "uploaded" or not re.fullmatch(r"sha256:[a-f0-9]{64}", a.get("digest") or "")):
        raise RuntimeError("Asset fingerprint lacks an uploaded ID, size or SHA-256 digest")
    return {key: a.get(key) for key in ("id", "name", "size", "digest", "state")}


def alias_state(api):
    release = release_at(api, ALIAS)
    reference = ref(api, ALIAS)
    if release is None:
        if reference:
            raise RuntimeError("Compatibility tag exists without release")
        return None
    if release.get("immutable") or release["draft"]:
        raise RuntimeError("Compatibility release cannot be changed; inspect repository policy")
    return {
        "id": release["id"], "ref": ref_sha(reference),
        "metadata": {key: release.get(key) for key in ("name", "body", "draft", "prerelease", "tag_name")},
        "assets": {name: asset_fingerprint(a) for name, a in assets(api, release).items()},
    }


def expect_alias(api, expected):
    if alias_state(api) != expected:
        raise RuntimeError("Compatibility release changed concurrently; stop, preserve assets, inspect manually")


def exact_alias_public(api, work, state):
    for name in (APK, VERSION):
        raw = read_bound_asset(api, ALIAS, state["assets"][name], name, (work / name).stat().st_size)
        if raw != (work / name).read_bytes():
            raise RuntimeError("Public compatibility download is not the intended file")


def current_alias_version(api, state):
    raw = read_bound_asset(api, ALIAS, state["assets"][VERSION], VERSION, 16384)
    metadata = json.loads(raw)
    if type(metadata.get("versionCode")) is not int or metadata["versionCode"] <= 0:
        raise RuntimeError("Invalid existing compatibility metadata")
    return metadata


def renamed_state(state, oldname, newname):
    result = copy.deepcopy(state)
    asset = result["assets"].pop(oldname)
    asset["name"] = newname
    result["assets"][newname] = asset
    return result


def advance_alias(api, work, plan, prior_state, archive_release):
    tag = archive_release["tag_name"]
    expect_alias(api, prior_state)
    assert_latest(api, archive_release)
    highest_archive(api, plan)
    if prior_state is None:
        draft = create_draft(api, ALIAS, plan)
        upload_complete(api, draft, work, (APK, VERSION))
        published = api.request("PATCH", f"/releases/{draft['id']}", {"draft": False, "make_latest": "false"})
        if published["draft"] or ref_sha(ref(api, ALIAS)) != plan["commit"]:
            raise RuntimeError("Initial compatibility release could not be verified")
        verify_complete(api, published, work, (APK, VERSION))
        exact_alias_public(api, work, alias_state(api))
        assert_latest(api, archive_release)
        return
    # Check old public metadata against exact previous REST bytes again, after archiving.
    if current_alias_version(api, prior_state)["versionCode"] >= plan["code"]:
        raise RuntimeError("Compatibility version advanced while archiving")
    old = release_at(api, ALIAS)
    expect_alias(api, prior_state)
    suffix = "-staged-" + plan["name"]
    backup = "-previous-" + plan["name"]
    state = copy.deepcopy(prior_state)
    for filename in (APK, VERSION):
        expect_alias(api, state)
        new = api.asset(old, filename + suffix, work / filename, FILES[filename])
        verify_asset(new, work / filename)
        state["assets"][filename + suffix] = asset_fingerprint(new)
        expect_alias(api, state)
    # The public version is still the old one; bind it again before the first rename.
    if current_alias_version(api, state)["versionCode"] >= plan["code"]:
        raise RuntimeError("Compatibility version advanced during staging")
    assert_latest(api, archive_release)
    highest_archive(api, plan)
    undo = []
    safe = True

    def change(after, apply, reverse):
        nonlocal state, safe
        before = state
        try:
            expect_alias(api, before)
            apply()
            expect_alias(api, after)
        except Exception:
            # A timeout can mean the mutation succeeded. Only the exact known
            # pre/post fingerprints are eligible for rollback.
            try:
                observed = alias_state(api)
            except Exception:
                safe = False
                raise
            if observed == after:
                state = after
                undo.append((before, reverse))
            elif observed != before:
                safe = False
            raise
        state = after
        undo.append((before, reverse))

    def move(oldname, newname):
        a = state["assets"][oldname]
        change(renamed_state(state, oldname, newname),
               lambda: rename(api, a, newname),
               lambda: rename(api, a, oldname))

    def set_ref(sha):
        api.request("PATCH", "/git/refs/tags/" + ALIAS, {"sha": sha, "force": True})

    def set_metadata(fields):
        api.request("PATCH", f"/releases/{old['id']}", fields)

    try:
        for filename in (APK, VERSION):
            move(filename, filename + backup)
            move(filename + suffix, filename)
        assert_latest(api, archive_release)
        highest_archive(api, plan)
        previous_sha = state["ref"]
        after = copy.deepcopy(state)
        after["ref"] = plan["commit"]
        change(after, lambda: set_ref(plan["commit"]), lambda: set_ref(previous_sha))
        previous_fields = {key: state["metadata"][key] for key in ("name", "body")}
        fields = {"name": "Switchyard Android " + plan["name"] + " (compatibility)",
                  "body": f"Compatibility download for installed clients. Version archive: {tag}."}
        after = copy.deepcopy(state)
        after["metadata"].update(fields)
        change(after, lambda: set_metadata(fields), lambda: set_metadata(previous_fields))
        expect_alias(api, state)
        for filename in (APK, VERSION):
            verify_asset(state["assets"][filename], work / filename)
    except Exception:
        # Do not roll back a differently fingerprinted transaction or a newer
        # archive; the caller must inspect preserved bytes and state instead.
        try:
            if not safe:
                raise RuntimeError("Foreign transaction detected")
            assert_latest(api, archive_release)
            highest_archive(api, plan)
            for before, reverse in reversed(undo):
                expect_alias(api, state)
                reverse()
                expect_alias(api, before)
                state = before
        except Exception:
            print("Alias rollback stopped. Inspect release/ref and preserved assets; do not overwrite another writer.", file=sys.stderr)
        raise

    # REST and fixed public URLs must agree before deleting old alias backups.
    # CDN propagation is not transactional: if verification fails, retain both
    # backups and stop rather than blindly reversing a published transaction.
    expect_alias(api, state)
    exact_alias_public(api, work, state)
    expect_alias(api, state)
    assert_latest(api, archive_release)
    highest_archive(api, plan)
    for filename in (APK, VERSION):
        expect_alias(api, state)
        name = filename + backup
        api.request("DELETE", f"/releases/assets/{state['assets'][name]['id']}")
        del state["assets"][name]
        expect_alias(api, state)
    assert_latest(api, archive_release)


def publish(api, work, plan):
    validate_bundle(work, plan)
    tag = "v" + plan["name"]
    highest_archive(api, plan)
    prior = alias_state(api)
    if prior is not None:
        if set(prior["assets"]) != {APK, VERSION}:
            raise RuntimeError("Compatibility release has unexpected assets; inspect manually")
        old_version = current_alias_version(api, prior)
        old_apk = prior["assets"][APK]
        if old_apk["size"] > 100 * 1024 * 1024:
            raise RuntimeError("Legacy APK exceeds validation size limit; inspect manually")
        read_bound_asset(api, ALIAS, old_apk, APK, old_apk["size"])
        if old_version["versionCode"] >= plan["code"]:
            raise RuntimeError("Version code must exceed the currently published compatibility version")
    expect_alias(api, prior)
    archive_release = archive(api, work, plan, tag, prior)
    archived = assets(api, archive_release)
    for filename in FILES:
        raw = read_bound_asset(api, tag, archived[filename], filename, (work / filename).stat().st_size)
        if raw != (work / filename).read_bytes():
            raise RuntimeError("Public version archive download is not the intended file")
    advance_alias(api, work, plan, prior, archive_release)
    print(f"Published {tag} and refreshed {ALIAS} compatibility downloads.")


def main(argv):
    op, folder, *args = argv
    work = Path(folder)
    if op == "verify-badging":
        code, name = args
        verify_badging(sys.stdin.read(), code, name)
        print("Compiled APK package and version match.")
    elif op == "plan":
        code, name, commit, changelog = args
        plan = read_plan(code, name, commit, Path(changelog))
        print(f"Local preflight: planned version {plan['name']} ({plan['code']}) at {plan['commit'][:7]}; no build/signing, credentials or network.")
    elif op == "prepare":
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

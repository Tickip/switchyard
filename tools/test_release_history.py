"""No GitHub calls, no keys, no Android build. Test using only synthetic artifacts."""
import copy
import hashlib
import json
from pathlib import Path
import tempfile
import os
import shutil
import subprocess
import unittest

import release_history as rh


class FakeGitHub:
    def __init__(self):
        self.releases = {}
        self.refs = {}
        self.rows = {}
        self.next_id = 1
        self.calls = []
        self.fail_upload = None
        self.fail_rename = None
        self.blobs = {}
        self.latest = None
        self.on_call = None
        self.fail_metadata_after_apply = False
        self.corrupt_public = None

    def clone(self, value):
        return copy.deepcopy(value)

    def request(self, method, path, body=None, **kwargs):
        self.calls.append((method, path))
        if self.on_call:
            self.on_call(method, path, body)
        if path == "/releases/latest":
            return self.clone(self.releases[self.latest])
        if path.startswith("/releases?"):
            return self.clone(list(self.releases.values()))
        if path.startswith("/releases/tags/"):
            return self.clone(self.releases.get(path.split("/")[-1]))
        if path.startswith("/git/ref/tags/"):
            sha = self.refs.get(path.split("/")[-1])
            return {"object": {"type": "commit", "sha": sha}} if sha else None
        if path.startswith("/git/refs/tags/"):
            self.refs[path.split("/")[-1]] = body["sha"]
            return {}
        if path == "/releases":
            tag = body["tag_name"]
            assert tag not in self.releases
            result = dict(body, id=self.next_id, immutable=False)
            self.next_id += 1
            self.releases[tag] = result
            self.rows[result["id"]] = {}
            return self.clone(result)
        if path.startswith("/releases/assets/"):
            aid = int(path.split("/")[-1])
            for rows in self.rows.values():
                if aid in rows:
                    if method == "DELETE":
                        del rows[aid]
                        return None
                    if body["name"] == self.fail_rename:
                        self.fail_rename = None
                        raise RuntimeError("simulated alias promotion failure")
                    assert not any(a["name"] == body["name"] for a in rows.values())
                    rows[aid]["name"] = body["name"]
                    return self.clone(rows[aid])
            raise AssertionError(path)
        if path.startswith("/releases/"):
            rid = int(path.split("/")[2])
            if "/assets?" in path:
                return self.clone(list(self.rows[rid].values()))
            result = next(r for r in self.releases.values() if r["id"] == rid)
            assert method == "PATCH"
            result.update(body)
            if not result["draft"]:
                self.refs.setdefault(result["tag_name"], result["target_commitish"])
                if body.get("make_latest") == "true":
                    self.latest = result["tag_name"]
            if self.fail_metadata_after_apply and result["tag_name"] == rh.ALIAS and "body" in body:
                self.fail_metadata_after_apply = False
                raise RuntimeError("simulated timeout after metadata update")
            return self.clone(result)
        raise AssertionError((method, path))

    def asset(self, release, filename, path, mime):
        self.calls.append(("UPLOAD", release["tag_name"] + "/" + filename))
        if self.on_call:
            self.on_call("UPLOAD", release["tag_name"] + "/" + filename, None)
        if filename == self.fail_upload:
            raise RuntimeError("simulated upload failure")
        data = path.read_bytes()
        row = {"id": self.next_id, "name": filename, "state": "uploaded",
               "size": len(data), "digest": "sha256:" + hashlib.sha256(data).hexdigest()}
        self.next_id += 1
        self.rows[release["id"]][row["id"]] = row
        self.blobs[row["id"]] = data
        return self.clone(row)

    def public_asset(self, tag, name, limit):
        release = self.releases[tag]
        asset = next(a for a in self.rows[release["id"]].values() if a["name"] == name)
        if self.corrupt_public == (tag, name):
            return b"wrong bytes"
        return self.blobs[asset["id"]]

    def replace_bytes(self, tag, filename, data):
        release = self.releases[tag]
        a = next(a for a in self.rows[release["id"]].values() if a["name"] == filename)
        self.blobs[a["id"]] = data
        a["size"] = len(data)
        a["digest"] = "sha256:" + hashlib.sha256(data).hexdigest()


class ReleasesTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.work = Path(self.temp.name)
        (self.work / rh.APK).write_bytes(b"synthetic unsigned test only")
        self.changelog = self.work / "changes.md"
        self.changelog.write_text("# Changes\n\n## Unreleased\n\n- Not published.\n\n## 0.4.3 - 2026-12-27\n\n- Example change.\n\n## 0.4.2 - 2026-12-20\n\n- Previous.\n")
        rh.prepare(self.work, "8", "0.4.3", "a" * 40, self.changelog)
        self.plan = json.loads((self.work / "release-plan.json").read_text())
        self.api = FakeGitHub()
        old = rh.create_draft(self.api, rh.ALIAS, dict(self.plan, name="0.4.2", commit="b" * 40))
        for name in (rh.APK, rh.VERSION):
            self.api.asset(old, name, self.work / name, rh.FILES[name])
        self.api.request("PATCH", f"/releases/{old['id']}", {"draft": False, "make_latest": "true"})
        self.api.replace_bytes(rh.ALIAS, rh.VERSION, b'{"versionCode":7,"versionName":"0.4.2"}')
        self.api.calls.clear()

    def test_notes_and_checksum(self):
        self.assertEqual("- Example change.", self.plan["notes"])
        self.assertEqual({"versionCode": 8, "versionName": "0.4.3"},
                         json.loads((self.work / rh.VERSION).read_text()))
        for line in (self.work / rh.CHECKSUM).read_text().splitlines():
            sha, filename = line.split()
            self.assertEqual(sha, rh.digest(self.work / filename))
        self.changelog.write_text("## Unreleased\n\n- No finalized version.\n")
        with self.assertRaises(ValueError):
            rh.prepare(self.work, "8", "0.4.3", "a" * 40, self.changelog)

    def test_archive_first_then_alias(self):
        rh.publish(self.api, self.work, self.plan)
        archive = self.api.releases["v0.4.3"]
        old = self.api.releases[rh.ALIAS]
        self.assertFalse(archive["draft"])
        self.assertEqual(self.api.refs["v0.4.3"], "a" * 40)
        self.assertEqual(self.api.refs[rh.ALIAS], "a" * 40)
        self.assertEqual(set(rh.assets(self.api, archive)), set(rh.FILES))
        self.assertEqual(set(rh.assets(self.api, old)), {rh.APK, rh.VERSION})
        publication = self.api.calls.index(("PATCH", f"/releases/{archive['id']}"))
        staging = self.api.calls.index(("UPLOAD", f"{rh.ALIAS}/{rh.APK}-staged-0.4.3"))
        self.assertLess(publication, staging)
        self.assertFalse(any(method == "DELETE" and "/releases/assets/" not in path
                             for method, path in self.api.calls))

    def test_archive_upload_failure_leaves_previous_alias_untouched(self):
        self.api.fail_upload = rh.CHECKSUM
        with self.assertRaises(RuntimeError):
            rh.publish(self.api, self.work, self.plan)
        self.assertTrue(self.api.releases["v0.4.3"]["draft"])
        self.assertEqual(self.api.refs[rh.ALIAS], "b" * 40)
        self.assertFalse(any(p.startswith(rh.ALIAS + "/") and m == "UPLOAD"
                             for m, p in self.api.calls))

    def test_failed_promotion_preserves_archive_and_rolls_back_alias(self):
        old = self.api.releases[rh.ALIAS]
        before = {name: row["id"] for name, row in rh.assets(self.api, old).items()}
        self.api.fail_rename = rh.VERSION
        with self.assertRaises(RuntimeError):
            rh.publish(self.api, self.work, self.plan)
        self.assertFalse(self.api.releases["v0.4.3"]["draft"])
        after = rh.assets(self.api, old)
        for name, aid in before.items():
            self.assertEqual(after[name]["id"], aid)
        self.assertEqual(self.api.refs[rh.ALIAS], "b" * 40)
        self.assertFalse(any(method == "DELETE" for method, _ in self.api.calls))

    def test_ref_cannot_be_reused(self):
        self.api.refs["v0.4.3"] = "c" * 40
        with self.assertRaises(RuntimeError):
            rh.publish(self.api, self.work, self.plan)
        self.assertTrue(all(method == "GET" for method, _ in self.api.calls))

    def test_stale_version_refused_before_any_write(self):
        self.api.replace_bytes(rh.ALIAS, rh.VERSION, b'{"versionCode":8,"versionName":"0.4.3"}')
        with self.assertRaises(RuntimeError):
            rh.publish(self.api, self.work, self.plan)
        self.assertTrue(all(method == "GET" for method, _ in self.api.calls))

    def test_initial_release(self):
        api = FakeGitHub()
        rh.publish(api, self.work, self.plan)
        self.assertEqual(api.refs[rh.ALIAS], "a" * 40)
        self.assertEqual(set(rh.assets(api, api.releases[rh.ALIAS])), {rh.APK, rh.VERSION})

    def test_immutable_alias_refused_before_any_write(self):
        self.api.releases[rh.ALIAS]["immutable"] = True
        with self.assertRaises(RuntimeError):
            rh.publish(self.api, self.work, self.plan)
        self.assertTrue(all(method == "GET" for method, _ in self.api.calls))


    def test_local_checksum_tamper_refused_before_any_api_call(self):
        (self.work / rh.APK).write_bytes(b"changed after checksum")
        with self.assertRaises(RuntimeError):
            rh.publish(self.api, self.work, self.plan)
        self.assertEqual([], self.api.calls)

    def test_public_prior_version_must_match_rest_digest(self):
        self.api.corrupt_public = (rh.ALIAS, rh.VERSION)
        with self.assertRaises(RuntimeError):
            rh.publish(self.api, self.work, self.plan)
        self.assertTrue(all(m == "GET" for m, _ in self.api.calls))

    def test_highest_archive_beats_older_alias(self):
        old = self.api.releases[rh.ALIAS]
        higher = dict(self.plan, name="0.4.4", code=9, commit="c" * 40)
        (self.work / rh.VERSION).write_text(json.dumps({"versionCode":9,"versionName":"0.4.4"}))
        (self.work / rh.CHECKSUM).write_text("".join(f"{rh.digest(self.work / n)}  {n}\n" for n in (rh.APK,rh.VERSION)))
        rh.archive(self.api, self.work, higher, "v0.4.4", rh.alias_state(self.api))
        rh.prepare(self.work,"8","0.4.3","a"*40,self.changelog)
        self.api.calls.clear()
        with self.assertRaises(RuntimeError):
            rh.publish(self.api, self.work, self.plan)
        self.assertTrue(all(m == "GET" for m, _ in self.api.calls))
        self.assertEqual(self.api.refs[rh.ALIAS], "b"*40)

    def test_foreign_alias_change_between_archive_and_staging(self):
        def other_writer(method,path,body):
            if method == "GET" and path == "/releases/latest" and self.api.latest == "v0.4.3":
                self.api.refs[rh.ALIAS] = "d"*40
                self.api.on_call = None
        self.api.on_call = other_writer
        with self.assertRaises(RuntimeError):
            rh.publish(self.api,self.work,self.plan)
        self.assertEqual(self.api.refs[rh.ALIAS],"d"*40)
        self.assertFalse(any(m == "UPLOAD" and p.startswith(rh.ALIAS + "/") for m,p in self.api.calls))
        self.assertFalse(any(m == "DELETE" for m,_ in self.api.calls))

    def test_foreign_change_mid_promotion_is_never_rolled_back(self):
        def other_writer(method,path,body):
            if method == "PATCH" and path.startswith("/releases/assets/"):
                self.api.refs[rh.ALIAS] = "d"*40
                self.api.on_call = None
        self.api.on_call = other_writer
        with self.assertRaises(RuntimeError):
            rh.publish(self.api,self.work,self.plan)
        self.assertEqual(self.api.refs[rh.ALIAS],"d"*40)
        self.assertEqual(sum(m == "PATCH" and p.startswith("/releases/assets/") for m,p in self.api.calls),1)
        self.assertFalse(any(m == "DELETE" for m,_ in self.api.calls))

    def test_metadata_applied_then_timeout_rolls_back_name_body_and_ref(self):
        before = rh.alias_state(self.api)
        self.api.fail_metadata_after_apply = True
        with self.assertRaises(RuntimeError):
            rh.publish(self.api,self.work,self.plan)
        after = rh.alias_state(self.api)
        self.assertEqual(before["metadata"], after["metadata"])
        self.assertEqual(before["ref"], after["ref"])
        for name, row in before["assets"].items():
            self.assertEqual(row, after["assets"][name])
        self.assertFalse(any(m == "DELETE" for m,_ in self.api.calls))

    def test_public_cdn_staleness_retains_backups(self):
        def stale_cdn(method,path,body):
            if method == "PATCH" and path == "/git/refs/tags/" + rh.ALIAS:
                self.api.corrupt_public = (rh.ALIAS,rh.APK)
                self.api.on_call = None
        self.api.on_call = stale_cdn
        with self.assertRaises(RuntimeError):
            rh.publish(self.api,self.work,self.plan)
        self.assertEqual(self.api.refs[rh.ALIAS],"a"*40)
        self.assertFalse(any(m == "DELETE" for m,_ in self.api.calls))
        self.assertIn(rh.APK+"-previous-0.4.3",rh.alias_state(self.api)["assets"])


    def test_shell_dry_run_in_synthetic_repo_never_accesses_secrets_build_or_remote(self):
        root = self.work / "offline-fixture"
        tools = root / "tools"
        android = root / "android" / "app"
        poison = root / "guard-bin"
        for folder in (tools, android, poison):
            folder.mkdir(parents=True, exist_ok=True)
        for filename in ("release.sh", "release_history.py"):
            shutil.copyfile(Path(__file__).parent / filename, tools / filename)
        (android / "build.gradle.kts").write_text('versionCode = 8\nversionName = "0.4.3"\n')
        shutil.copyfile(self.changelog, root / "CHANGELOG.md")
        blocked = root / "blocked"
        for name in ("cat", "curl", "ssh", "flock", "java", "apksigner", "base64"):
            stub = poison / name
            stub.write_text(f'#!/bin/sh\nprintf "%s\\n" {name} >> "{blocked}"\nexit 97\n')
            stub.chmod(0o755)
        gradlew = root / "android" / "gradlew"
        gradlew.write_text(f'#!/bin/sh\nexec "{poison / "java"}"\n')
        gradlew.chmod(0o755)
        real_git = shutil.which("git")
        git = poison / "git"
        git.write_text(f'#!/bin/sh\ncase "$1" in ls-remote|fetch|push|clone) printf "remote\\n" >> "{blocked}"; exit 97;; esac\nexec "{real_git}" "$@"\n')
        git.chmod(0o755)
        env = dict(os.environ, HOME=str(self.work / "synthetic-home"), GIT_CONFIG_NOSYSTEM="1",
                   SWITCHYARD_CONFIG_DIR=str(self.work / "no-secrets-existent"),
                   PATH=str(poison) + os.pathsep + os.environ["PATH"])
        def local_git(*args):
            subprocess.run([real_git, *args], cwd=root, env=env, check=True, capture_output=True)
        local_git("init")
        local_git("add", ".")
        local_git("-c", "user.name=Offline Test", "-c", "user.email=test@local.invalid", "commit", "-m", "synthetic")
        result = subprocess.run(["bash", str(tools / "release.sh"), "--dry-run"],
                                cwd=root, env=env, capture_output=True, text=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("no build/signing, credentials or network", result.stdout)
        self.assertFalse(blocked.exists())


    def test_compiled_manifest_identity_matches_source(self):
        valid = "package: name='com.tickip.switchyard' versionCode='8' versionName='0.4.3' platformBuildVersionName='15'\n"
        rh.verify_badging(valid, "8", "0.4.3")
        for wrong in (valid.replace("com.tickip.switchyard", "com.other.app"),
                      valid.replace("versionCode='8'", "versionCode='9'"),
                      valid.replace("versionName='0.4.3'", "versionName='0.4.4'"),
                      valid + valid, "not a package", valid.replace("versionCode='8'", "")):
            with self.assertRaises(RuntimeError):
                rh.verify_badging(wrong, "8", "0.4.3")

    def test_alias_change_while_uploading_archive_blocks_draft_publication(self):
        def other_writer(method,path,body):
            if method == "UPLOAD" and path == "v0.4.3/" + rh.CHECKSUM:
                self.api.refs[rh.ALIAS] = "d"*40
                self.api.on_call = None
        self.api.on_call = other_writer
        with self.assertRaises(RuntimeError):
            rh.publish(self.api,self.work,self.plan)
        self.assertTrue(self.api.releases["v0.4.3"]["draft"])
        self.assertEqual(self.api.latest,rh.ALIAS)
        self.assertEqual(self.api.refs[rh.ALIAS],"d"*40)
        self.assertFalse(any(m == "DELETE" for m,_ in self.api.calls))

    def test_higher_archive_appears_during_upload_blocks_older_publication(self):
        high_work = self.work / "high"
        high_work.mkdir()
        (high_work / rh.APK).write_bytes(b"higher synthetic APK")
        high_changelog = high_work / "changes"
        high_changelog.write_text("## 0.4.4 - 2026-12-27\n\n- Higher.\n")
        rh.prepare(high_work, "9", "0.4.4", "c"*40, high_changelog)
        higher = json.loads((high_work / "release-plan.json").read_text())
        def other_writer(method,path,body):
            if method == "UPLOAD" and path == "v0.4.3/" + rh.CHECKSUM:
                self.api.on_call = None
                # Another authorized operator publishes a separate, higher draft.
                new = rh.create_draft(self.api, "v0.4.4", higher)
                rh.upload_complete(self.api,new,high_work,rh.FILES)
                self.api.request("PATCH", f"/releases/{new['id']}", {"draft": False, "make_latest": "true"})
        self.api.on_call = other_writer
        with self.assertRaises(RuntimeError):
            rh.publish(self.api,self.work,self.plan)
        self.assertTrue(self.api.releases["v0.4.3"]["draft"])
        self.assertEqual(self.api.latest, "v0.4.4")
        self.assertEqual(self.api.refs[rh.ALIAS], "b"*40)


if __name__ == "__main__":
    unittest.main()

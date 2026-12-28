"""No GitHub calls, no keys, no Android build. Test using only synthetic artifacts."""
import copy
import hashlib
import json
from pathlib import Path
import tempfile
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
        self.legacy_code = 7

    def clone(self, value):
        return copy.deepcopy(value)

    def request(self, method, path, body=None, **kwargs):
        self.calls.append((method, path))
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
            return self.clone(result)
        raise AssertionError((method, path))

    def asset(self, release, filename, path, mime):
        self.calls.append(("UPLOAD", release["tag_name"] + "/" + filename))
        if filename == self.fail_upload:
            raise RuntimeError("simulated upload failure")
        data = path.read_bytes()
        row = {"id": self.next_id, "name": filename, "state": "uploaded",
               "size": len(data), "digest": "sha256:" + hashlib.sha256(data).hexdigest()}
        self.next_id += 1
        self.rows[release["id"]][row["id"]] = row
        return self.clone(row)

    def read_alias_version(self):
        return {"versionCode": self.legacy_code, "versionName": "0.4.2"}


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
        self.api.request("PATCH", f"/releases/{old['id']}", {"draft": False})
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
        self.api.legacy_code = 8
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


if __name__ == "__main__":
    unittest.main()

"""What stops release.py before anything reaches the server; run with python3 scripts/test_release.py."""
import hashlib
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import release  # noqa: E402

SIGNER = "ab" * 32


def git_answers(branch="main", status=""):
    answers = {("rev-parse", "--abbrev-ref", "HEAD"): branch + "\n", ("status", "--porcelain"): status}
    return lambda *args: answers[args]


class Tree(unittest.TestCase):
    def test_main_with_everything_committed_is_released(self):
        self.assertEqual(release.tree_refusals(git_answers()), [])

    def test_another_branch_or_uncommitted_work_is_not(self):
        self.assertEqual(release.tree_refusals(git_answers(branch="feat/x")), ["on feat/x, not main"])
        said = release.tree_refusals(git_answers(status=" M app/build.gradle.kts\n"))
        self.assertEqual(len(said), 1)
        self.assertIn("not committed", said[0])
        self.assertEqual(len(release.tree_refusals(git_answers(branch="feat/x", status="?? x\n"))), 2)


class Config(unittest.TestCase):
    def good(self, **over):
        doc = {"server": "https://hub.example/xrnhub/", "ssh": ["one", "two"], "signer": SIGNER}
        doc.update(over)
        return doc

    def test_a_whole_config_reads(self):
        self.assertEqual(release.read_config(self.good()),
                         ("https://hub.example/xrnhub", ["one", "two"], SIGNER, "xrnhub/data/update/xrnfit"))
        self.assertEqual(release.read_config(self.good(ssh="one", dir="/hub/data/update/xrnfit/"))[1:],
                         (["one"], SIGNER, "hub/data/update/xrnfit"))

    def test_the_signer_is_taken_as_apksigner_or_keytool_prints_it(self):
        colons = ":".join(["AB"] * 32)
        self.assertEqual(release.read_config(self.good(signer=colons))[2], SIGNER)

    def test_anything_missing_or_odd_is_refused(self):
        for over in ({"server": "http://hub.example"}, {"server": ""}, {"ssh": []}, {"ssh": [""]}, {"ssh": None},
                     {"signer": ""}, {"signer": "ab" * 31}, {"signer": "zz" * 32}, {"dir": "../elsewhere"},
                     {"dir": "a;rm -rf ~"}, {"dir": "x/../../y"}):
            with self.assertRaises(release.Refused, msg=over):
                release.read_config(self.good(**over))
        with self.assertRaises(release.Refused):
            release.read_config([])


class Version(unittest.TestCase):
    def test_the_version_code_comes_from_the_build_file(self):
        self.assertEqual(release.version_code('        versionCode = 27\n        versionName = "1.3.0"\n'), 27)
        with open(release.GRADLE, encoding="utf-8") as f:
            self.assertGreater(release.version_code(f.read()), 0)
        with self.assertRaises(release.Refused):
            release.version_code("versionName = 1")

    def test_only_a_newer_build_than_the_servers_goes_up(self):
        release.check_newer(27, None)
        release.check_newer(27, {"versionCode": 26, "versionName": "1.2.0"})
        for live in (27, 28):
            with self.assertRaises(release.Refused) as said:
                release.check_newer(27, {"versionCode": live, "versionName": "1.3.0"})
            self.assertIn("bump versionCode", str(said.exception))


class Checks(unittest.TestCase):
    APKSIGNER = f"Signer #1 certificate DN: CN=Someone\nSigner #1 certificate SHA-256 digest: {SIGNER}\n" \
                "Signer #1 certificate SHA-1 digest: 00\n"

    def test_the_signer_must_be_the_pinned_one(self):
        cert = release.signer_of(self.APKSIGNER)
        self.assertEqual(cert, SIGNER)
        release.check_signer(cert, SIGNER)
        with self.assertRaises(release.Refused):
            release.check_signer("cd" * 32, SIGNER)
        with self.assertRaises(release.Refused):  # unreadable counts as wrong
            release.check_signer(release.signer_of("WARNING: nothing here"), SIGNER)

    def test_only_the_permissions_xrnfit_already_asks_for_go_through(self):
        dump = ("package: com.xern.xrnfit\n"
                "uses-permission: name='android.permission.INTERNET'\n"
                "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'\n"
                "permission: com.xern.xrnfit.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION\n"
                "uses-permission: name='com.xern.xrnfit.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'\n")
        asked = release.asked_permissions(dump)
        self.assertEqual(asked, ["android.permission.INTERNET", "android.permission.REQUEST_INSTALL_PACKAGES",
                                 "com.xern.xrnfit.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"])
        release.check_permissions(asked)
        # One a library brought along, unseen: refused, and named.
        location = dump + "uses-permission: name='android.permission.ACCESS_FINE_LOCATION'\n"
        with self.assertRaises(release.Refused) as said:
            release.check_permissions(release.asked_permissions(location))
        self.assertIn("ACCESS_FINE_LOCATION", str(said.exception))
        self.assertNotIn("INTERNET", str(said.exception))

    def test_every_permission_in_the_manifest_is_allowed(self):
        # A permission added to the manifest is added here on purpose too, or the release stops.
        with open(release.MANIFEST, encoding="utf-8") as f:
            declared = release.manifest_permissions(f.read())
        self.assertIn("android.permission.REQUEST_INSTALL_PACKAGES", declared)
        self.assertGreater(len(declared), 20)
        self.assertEqual(sorted(set(declared) - release.ALLOWED_PERMISSIONS), [])

    def test_app_json_names_the_apk_with_its_size_and_hash(self):
        apk = b"PK\x03\x04 made up"
        self.assertEqual(release.release_doc(apk, 27, "1.3.0"), {
            "versionCode": 27, "versionName": "1.3.0", "apk": "xrnfit-27.apk", "size": len(apk),
            "sha256": hashlib.sha256(apk).hexdigest(),
        })


class Build(unittest.TestCase):
    def test_the_build_waits_for_the_shared_gradle_lock_and_leaves_no_daemon(self):
        # Run beside another session's Gradle build, two builds at once overran the laptop's memory.
        lock = os.path.join(os.path.dirname(release.REPO), ".wt", ".gradle.lock")
        self.assertEqual(release.gradle_command(":app:assembleRelease"),
                         ["flock", lock, "./gradlew", "--no-daemon", "-Pkotlin.compiler.execution.strategy=in-process",
                          ":app:assembleRelease"])

    def test_gradle_signs_with_the_key_in_dot_android(self):
        # Gradle's own default is another folder with another debug key, which the phone refuses.
        self.assertEqual(release.gradle_env({"PATH": "/bin"}, "/srv/alex")["ANDROID_USER_HOME"], "/srv/alex/.android")
        self.assertEqual(release.gradle_env({"ANDROID_USER_HOME": "/keys"}, "/srv/alex")["ANDROID_USER_HOME"], "/keys")


if __name__ == "__main__":
    unittest.main()

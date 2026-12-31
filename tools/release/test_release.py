import argparse
import hashlib
import os
from pathlib import Path
import tempfile
import unittest
from unittest import mock

import release


GRADLE = '''
    defaultConfig {
        minSdk = 29
        versionCode = 55
        versionName = "0.1.54"
    }
'''


class ReleaseTest(unittest.TestCase):
    def test_bump_moves_name_and_code_together(self):
        text, code = release.bump(GRADLE, "0.1.55")
        self.assertEqual(code, 56)
        self.assertEqual(release.read_version(text), ("0.1.55", 56))
        self.assertIn("minSdk = 29", text)

    def test_bump_refuses_versions_that_are_not_newer_or_malformed(self):
        for bad in ("0.1.54", "0.1.9", "0.2", "v0.1.55", "0.1.55-beta"):
            with self.assertRaises(release.ReleaseError, msg=bad):
                release.bump(GRADLE, bad)
        self.assertEqual(release.bump(GRADLE, "0.2.0")[1], 56)

    def test_next_version_increments_patch_numerically(self):
        self.assertEqual(release.next_version("0.1.54"), "0.1.55")
        self.assertEqual(release.next_version("1.2.9"), "1.2.10")

    def test_parse_badging_and_certs(self):
        badging = "package: name='com.shlok.ezer' versionCode='56' versionName='0.1.55' platformBuildVersionName='16'"
        self.assertEqual(release.parse_badging(badging), {"package": "com.shlok.ezer", "code": 56, "name": "0.1.55"})
        certs = "Signer #1 certificate DN: CN=Ezer\nSigner #1 certificate SHA-256 digest: " + "a" * 64 + "\n"
        self.assertEqual(release.parse_certs(certs), ["a" * 64])

    def test_parse_certs_reads_the_output_of_build_tools_37(self):
        line = "{} Signer: certificate SHA-256 digest: {}\n"
        self.assertEqual(release.parse_certs(line.format("V2", "a" * 64) + line.format("V3.0", "a" * 64)), ["a" * 64])
        self.assertEqual(release.parse_certs(line.format("V2", "a" * 64) + line.format("V3.0", "b" * 64)), ["a" * 64, "b" * 64])
        self.assertEqual(release.parse_certs(line.format("Source Stamp", "a" * 64)), [])

    def test_read_properties_skips_comments_and_keeps_equals_in_values(self):
        props = release.read_properties("# c\n\nezerReleaseStorePassword=ab=c\nsdk.dir = /sdk\n")
        self.assertEqual(props, {"ezerReleaseStorePassword": "ab=c", "sdk.dir": "/sdk"})

    def test_apk_names_match_the_published_assets(self):
        self.assertEqual(release.apk_names("0.1.55"), ["Ezer-v0.1.55.apk"])

    def test_the_first_full_version(self):
        text, code = release.bump(GRADLE.replace("0.1.54", "0.1.67"), "1.0.0")
        self.assertEqual(release.read_version(text), ("1.0.0", code))
        with self.assertRaises(release.ReleaseError):
            release.bump(text, "0.9.0")

    def test_a_debuggable_app_is_noticed(self):
        self.assertTrue(release.is_debuggable("package: name='x'\napplication-debuggable\n"))
        self.assertFalse(release.is_debuggable("package: name='x'\napplication-label:'Ezer'\n"))

    def test_hashes_are_written_for_sha256sum(self):
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "a.apk"
            file.write_bytes(b"ezer")
            self.assertEqual(release.hash_lines([file]), hashlib.sha256(b"ezer").hexdigest() + "  a.apk\n")

    def test_signing_without_a_key_stops_and_names_what_is_missing(self):
        with mock.patch.dict(os.environ, {"EZER_KEYSTORE_PASSWORD": "secret"}, clear=True), self.assertRaises(release.ReleaseError) as e:
            release.cmd_sign(None)
        self.assertIn("EZER_KEYSTORE,", str(e.exception))
        self.assertNotIn("secret", str(e.exception))

    def test_publishing_needs_notes_and_sources(self):
        with tempfile.TemporaryDirectory() as folder:
            notes = Path(folder) / "notes.md"
            for text in (None, " \n", "News"):
                if text is not None:
                    notes.write_text(text)
                with self.assertRaises(release.ReleaseError):
                    release.cmd_publish(argparse.Namespace(notes=str(notes), sources=str(Path(folder) / "none.tar.gz")))


if __name__ == "__main__":
    unittest.main()

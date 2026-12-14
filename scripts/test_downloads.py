import json
import unittest
import xml.etree.ElementTree as ET
from unittest.mock import Mock, patch

import downloads


class DownloadTests(unittest.TestCase):
    def test_release_apks_only_and_deduplicated_by_file_id(self):
        rows = [
            {"id": 1, "name_all": "AirPords-0.5.2.apk", "downs": "6"},
            {"id": "1", "name_all": "AirPords-0.5.2.apk", "downs": "6"},
            {"id": 2, "name_all": "AirPords-0.5.2.apk", "downs": "2"},
            {"id": 3, "name_all": "AirPords-0.5.2-alpha.apk", "downs": "10"},
            {"id": 4, "name_all": "notes.txt", "downs": "1"},
        ]
        self.assertEqual(downloads.counts(rows, "name_all", "downs"), {"0.5.2": 8})

    @patch("downloads.subprocess.run")
    def test_github_pagination_skips_drafts_and_prereleases(self, run):
        draft = dict(draft=True, prerelease=False)
        beta = dict(draft=False, prerelease=True)
        asset = dict(id=1, name="AirPords-0.5.2.apk", download_count=107)
        release = dict(draft=False, prerelease=False, assets=[asset])
        run.side_effect = [Mock(returncode=0, stdout=json.dumps(page))
                           for page in [[draft, beta] * 50, [release]]]
        self.assertEqual(list(downloads.github_assets()), [asset])
        self.assertIn("page=2", run.call_args.args[0][-1])

    def test_partial_or_invalid_data_does_not_become_zero(self):
        client = Mock()
        client.call.side_effect = [dict(zt=1, text=[{}]), dict(zt=0, text=[])]
        with self.assertRaises(ValueError):
            list(downloads.lanzou_files(client))
        for rows in ([], [dict(id=1, name_all="AirPords-0.5.2.apk", downs="--")]):
            with self.assertRaises(ValueError):
                downloads.counts(rows, "name_all", "downs")

    def test_table_and_badge(self):
        gh = {"0.5.2": 107, "0.5.10": 15}
        lz = {"0.5.2": 6}
        text = downloads.report(gh, lz, "2026-12-14")
        self.assertLess(text.index("0.5.10"), text.index("0.5.2"))
        self.assertIn("107 | 6 | 113", text)
        self.assertIn("**128**", text)
        svg = ET.fromstring(downloads.badge(122, 6, "2026-12-14"))
        self.assertIn("128 (GitHub 122, Lanzou 6)", svg.attrib["aria-label"])
        self.assertIsNotNone(svg.find(".//{*}rect[@fill='#c45100']"))


if __name__ == "__main__":
    unittest.main()

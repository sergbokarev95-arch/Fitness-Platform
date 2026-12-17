import os
from pathlib import Path
import tempfile
import unittest

from prune_releases import prune


class PruneTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.root = self.base / "releases"
        self.root.mkdir()
        for i in range(1, 7):
            p = self.root / (str(i) * 40)
            p.mkdir()
            marker = p / ".ready"
            marker.touch()
            os.utime(marker, (i, i))
        self.current = self.root / ("3" * 40)
        (self.base / "current").symlink_to(self.current)
        (self.root / "bootstrap").mkdir()
        (self.root / ("7" * 40)).mkdir()
        (self.root / ("8" * 40)).symlink_to(self.current)

    def test_retains_current_two_recent_and_unmanaged(self):
        prune(self.base, "releases/" + "3" * 40)
        self.assertEqual({p.name for p in self.root.iterdir()},
                         {"3"*40, "5"*40, "6"*40, "7"*40, "8"*40, "bootstrap"})
        prune(self.base, "releases/" + "3" * 40)
        self.assertTrue(self.current.exists())

    def test_disagreeing_current_and_good_refuses_deletion(self):
        before = set(self.root.iterdir())
        with self.assertRaises(RuntimeError):
            prune(self.base, "releases/" + "6" * 40)
        self.assertEqual(before, set(self.root.iterdir()))

    def test_unready_current_refuses_deletion(self):
        (self.current / ".ready").unlink()
        before = set(self.root.iterdir())
        with self.assertRaises(RuntimeError):
            prune(self.base, "releases/" + "3" * 40)
        self.assertEqual(before, set(self.root.iterdir()))

    def test_bootstrap_no_deletion(self):
        before = set(self.root.iterdir())
        prune(self.base, "releases/bootstrap")
        self.assertEqual(before, set(self.root.iterdir()))


if __name__ == "__main__":
    unittest.main()

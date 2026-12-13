"""Exercise the actual deploy control flow in temporary directories, without VPS access.

Systemd, network, Git remote and dependency preparation are simulated. No live
service, repository or database is modified. Run: python3 ops/test_deploy.py
"""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SOURCE = Path(__file__).with_name("deploy.sh")
OLD = "a" * 40
NEW = "b" * 40


class DeployTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="trenday-deploy-test-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.base = self.root / "app"
        self.state = self.root / "state"
        self.bin = self.root / "bin"
        for directory in (self.base, self.state, self.bin):
            directory.mkdir()
        (self.base / "repository").mkdir()
        (self.root / "override.conf").touch()
        for sha in (OLD, NEW):
            release = self.base / "releases" / sha
            (release / "backend").mkdir(parents=True)
            (release / "backend" / "app.py").touch()
            (release / "venv" / "bin").mkdir(parents=True)
            python = release / "venv" / "bin" / "python"
            python.write_text("#!/bin/sh\nexit 0\n")
            python.chmod(0o700)
            (release / ".ready").touch()
        (self.base / "current").symlink_to("releases/" + OLD)
        (self.state / "good").write_text("releases/" + OLD + "\n")

        source = SOURCE.read_text()
        # Exact paths from the installed script; all writes are redirected.
        replacements = {
            "/opt/trenday": str(self.base),
            "/var/lib/trenday-deploy": str(self.state),
            "/etc/systemd/system/trenday.service.d/10-release.conf": str(self.root / "override.conf"),
            "/run/lock/trenday-deploy.lock": str(self.root / "deploy.lock"),
        }
        for original, replacement in replacements.items():
            self.assertIn(original, source)
            source = source.replace(original, replacement)
        self.script = self.root / "deploy.sh"
        self.script.write_text(source)
        self.stub("id", 'printf "0\\n"')
        self.stub("runuser", 'test "$1" = -u && test "$2" = trenday && test "$3" = -- || exit 99; shift 3; exec "$@"')
        self.stub("git", """
case "$*" in
  *" fetch "*) exit 0 ;;
  *" rev-parse "*) printf '%s\\n' "$TEST_NEW" ;;
  *" merge-base "*) exit "${TEST_DIVERGED:-0}" ;;
  *) exit 99 ;;
esac
""")
        self.stub("systemctl", """
case "$1" in
  is-active) exit 0 ;;
  restart) readlink "$TEST_BASE/current" >> "$TEST_RESTARTS" ;;
  *) exit 99 ;;
esac
""")
        self.stub("curl", """
current=$(readlink "$TEST_BASE/current") || exit 99
if [ "$current" = "releases/$TEST_NEW" ] && [ "${TEST_BAD:-0}" = 1 ]; then
  exit 22
fi
printf '%s\\n' '{"app":"TrenDay","status":"online","database":"connected"}'
""")
        self.stub("sleep", "exit 0")
        self.env = dict(os.environ, PATH=str(self.bin) + ":" + os.environ["PATH"],
                        TEST_BASE=str(self.base), TEST_NEW=NEW,
                        TEST_RESTARTS=str(self.root / "restarts"))

    def stub(self, name, body):
        path = self.bin / name
        path.write_text("#!/bin/sh\n" + body + "\n")
        path.chmod(0o700)

    def deploy(self, **env):
        return subprocess.run(["bash", str(self.script), "deploy"],
                              env=dict(self.env, **env), text=True,
                              capture_output=True, timeout=30)

    def assert_current(self, sha):
        self.assertEqual(os.readlink(self.base / "current"), "releases/" + sha)
        self.assertEqual((self.state / "good").read_text().strip(), "releases/" + sha)

    def test_successful_update(self):
        result = self.deploy()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("DEPLOY OK " + NEW, result.stdout)
        self.assert_current(NEW)

    def test_unhealthy_release_rolls_back_and_is_not_retried(self):
        result = self.deploy(TEST_BAD="1")
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("ROLLBACK OK releases/" + OLD, result.stdout)
        self.assert_current(OLD)
        self.assertEqual((self.state / "failed").read_text().strip(), NEW)
        restarts = (self.root / "restarts").read_text()
        self.assertEqual(restarts.splitlines(), ["releases/" + NEW, "releases/" + OLD])
        again = self.deploy(TEST_BAD="1")
        self.assertEqual(again.returncode, 0)
        self.assertIn("Previously failed release", again.stdout)
        self.assertEqual((self.root / "restarts").read_text(), restarts)
        self.assert_current(OLD)

    def test_divergent_release_refused(self):
        result = self.deploy(TEST_DIVERGED="1")
        self.assertEqual(result.returncode, 1)
        self.assertIn("Non-fast-forward release refused", result.stdout)
        self.assert_current(OLD)
        self.assertFalse((self.root / "restarts").exists())


if __name__ == "__main__":
    unittest.main(verbosity=2)

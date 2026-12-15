import unittest
from unittest.mock import patch

import psycopg
from fastapi import HTTPException
from backend.app import app, health, version
from backend.version import VERSION


class HealthTests(unittest.TestCase):
    def test_route_registered(self):
        self.assertIn("/api/health", [getattr(route, "path", None) for route in app.routes])

    def test_version(self):
        self.assertIn("/api/version", [getattr(route, "path", None) for route in app.routes])
        self.assertEqual(version(), {"app": "TrenDay", "version": VERSION})

    def test_database_connected(self):
        self.assertEqual(
            health(),
            {"app": "TrenDay", "status": "online", "database": "connected"},
        )

    def test_database_unavailable(self):
        with patch("backend.app.psycopg.connect", side_effect=psycopg.OperationalError):
            with self.assertRaises(HTTPException) as ctx:
                health()
        self.assertEqual(ctx.exception.status_code, 503)
        self.assertEqual(ctx.exception.detail, "Database unavailable")


if __name__ == "__main__":
    unittest.main()

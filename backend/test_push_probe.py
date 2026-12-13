"""No external calls: exercise validation, encryption, key persistence and queue."""
import asyncio
import base64
import hashlib
import json
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

import requests
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec
from fastapi import BackgroundTasks, HTTPException, Request

from backend import push_probe as probe


def b64(data):
    return base64.urlsafe_b64encode(data).decode().rstrip("=")


def example():
    public = ec.generate_private_key(ec.SECP256R1()).public_key().public_bytes(
        serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)
    return {"endpoint": "https://fcm.googleapis.com/fcm/send/test-only",
            "keys": {"p256dh": b64(public), "auth": b64(bytes(range(16)))}}


class PushTests(unittest.TestCase):
    def setUp(self):
        with probe.LOCK:
            probe.JOBS.clear()
            probe.RECENT.clear()

    def test_allowed_hosts(self):
        for endpoint in ("https://fcm.googleapis.com/fcm/send/test",
                         "https://fcm.googleapis.com/wp/test",
                         "https://web.push.apple.com/test",
                         "https://updates.push.services.mozilla.com/push/v1/test"):
            self.assertTrue(probe.endpoint_allowed(endpoint), endpoint)
        for endpoint in ("http://fcm.googleapis.com/fcm/send/test",
                         "https://127.0.0.1/test", "https://example.com/push",
                         "https://web.push.apple.com.example.org/test",
                         "https://web.push.apple.com@localhost/test",
                         "https://web.push.apple.com:444/test",
                         "https://web.push.apple.com/../test",
                         "https://web.push.apple.com/test?url=https://localhost",
                         "https://fcm.googleapis.com/other/test"):
            self.assertFalse(probe.endpoint_allowed(endpoint), endpoint)

    def test_subscription_validation(self):
        sub = example()
        self.assertEqual(probe.subscription_of(sub), sub)
        sub["keys"]["p256dh"] = b64(b"\x04" + bytes(64))
        with self.assertRaises(ValueError):
            probe.subscription_of(sub)
        sub = example()
        sub["keys"]["auth"] = "broken"
        with self.assertRaises(ValueError):
            probe.subscription_of(sub)

    def test_key_persistence_and_real_encryption_without_network(self):
        with tempfile.TemporaryDirectory() as directory:
            path, public = probe.key_material(directory)
            self.assertEqual(probe.key_material(directory), (path, public))
            self.assertEqual(len(probe.decode_key(public, 65)), 65)
            self.assertEqual(path.stat().st_mode & 0o777, 0o600)
            self.assertEqual(Path(directory).stat().st_mode & 0o777, 0o700)
            sub = example()
            response = requests.Response()
            response.status_code = 201
            response._content = b""
            with patch.object(requests.Session, "request", return_value=response) as mock:
                self.assertEqual(probe.deliver(sub, path), 201)
                args, kwargs = mock.call_args
                self.assertEqual(args[0].upper(), "POST")
                self.assertEqual(args[1], sub["endpoint"])
                self.assertFalse(kwargs["allow_redirects"])
                self.assertEqual(kwargs["headers"]["Content-Encoding"], "aes128gcm")
                self.assertNotIn(b"TrenDay", kwargs["data"])

    def test_rate_limit_and_result(self):
        sub = example()
        job = probe.reserve(sub)
        with self.assertRaises(HTTPException) as ctx:
            probe.reserve(sub)
        self.assertEqual(ctx.exception.status_code, 429)
        with patch.object(probe.time, "sleep"), patch.object(probe, "deliver", return_value=201):
            probe.send_later(job, sub, "unused")
        result = json.loads(probe.job_status(job).body)
        self.assertEqual(result, {"state": "accepted", "provider_status": 201})
        self.assertNotIn("endpoint", result)
        self.assertEqual(probe.job_status("unknown").status_code, 404)

    def test_request_gate_and_queue(self):
        def send(body, origin="https://trenday.ru"):
            data = json.dumps(body).encode()
            async def receive():
                return {"type": "http.request", "body": data, "more_body": False}
            request = Request({"type": "http", "method": "POST",
                               "headers": [(b"origin", origin.encode()),
                                           (b"content-type", b"application/json")]}, receive)
            tasks = BackgroundTasks()
            result = asyncio.run(probe.queue_push(request, tasks))
            return result, tasks

        synthetic_code = "a" * 16
        digest = hashlib.sha256(synthetic_code.encode()).hexdigest()
        with patch.object(probe, "CODE_HASH", digest), \
             patch.object(probe, "CODE_EXPIRES", time.time() + 100), \
             patch.object(probe, "key_material", return_value=("unused", "public")):
            sub = example()
            result, tasks = send({"code": "wrong", "subscription": sub})
            self.assertEqual(result.status_code, 403)
            self.assertFalse(tasks.tasks)
            result, tasks = send({"code": synthetic_code, "subscription": sub}, "https://evil.example")
            self.assertEqual(result.status_code, 403)
            self.assertFalse(tasks.tasks)
            result, tasks = send({"code": synthetic_code, "subscription": sub})
            self.assertEqual(result.status_code, 202)
            self.assertEqual(len(tasks.tasks), 1)
            data = json.loads(result.body)
            self.assertEqual(data["delay"], 15)
            self.assertNotIn("subscription", data)
        with patch.object(probe, "CODE_EXPIRES", 0):
            self.assertFalse(probe.valid_code(synthetic_code))


if __name__ == "__main__":
    unittest.main()

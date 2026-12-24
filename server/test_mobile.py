"""Exercise the Termux HTTP and WebSocket routes."""
import unittest

from starlette.testclient import TestClient

from server.test_flow import receive, send
from server.mobile import Discovery, app
from unittest.mock import Mock


class DiscoveryTest(unittest.TestCase):
    def test_matching_query_only(self):
        service = Discovery(18009, 18555)
        transport = Mock()
        service.connection_made(transport)
        peer = ("10.0.0.2", 40500)
        nonce = b"abcdef01" * 4
        for payload in (b"", b"LINKRESCUE/1 FIND bad", b"LINKRESCUE/2 FIND " + nonce):
            service.datagram_received(payload, peer)
        transport.sendto.assert_not_called()
        service.datagram_received(b"LINKRESCUE/1 FIND " + nonce, peer)
        transport.sendto.assert_called_once_with(
            b"LINKRESCUE/1 HERE " + nonce + b" 18009 18555", peer
        )


class Mobile(unittest.TestCase):
    def test_routes(self):
        with TestClient(app) as api:
            self.assertEqual(api.get("/health").json(), {"ok": True})
            for path in ("/devices", "/events"):
                self.assertIsInstance(api.get(path).json(), list)

    def test_control(self):
        with TestClient(app) as api, api.websocket_connect("/ws") as ws:
            send(ws, "PHONE10", "REGISTER", role="COMMAND")
            receive(ws, "REGISTERED")
            send(ws, "PHONE10", "PROBE")
            receive(ws, "PROBE_REPLY")
            devices = api.get("/devices").json()
            self.assertTrue(any(d["id"] == "PHONE10" and d["online"] for d in devices))

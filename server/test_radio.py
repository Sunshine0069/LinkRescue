import unittest
from unittest.mock import patch

from fastapi.testclient import TestClient
from server.test_flow import app, send, receive
from server.main import radio


def join(ws, device, role):
    send(ws, device, "REGISTER", role=role)
    receive(ws, "REGISTERED")
    send(ws, device, "PTT_JOIN")
    return receive(ws, "PTT_STATE")


class RadioFlow(unittest.TestCase):
    def test_exclusive_audio_and_disconnect(self):
        with TestClient(app) as api, api.websocket_connect("/ws") as a:
            self.assertEqual(join(a, "P01", "FIELD")["members"], 1)
            with api.websocket_connect("/ws") as b:
                self.assertEqual(join(b, "P02", "COMMAND")["members"], 2)
                receive(a, "PTT_STATE")
                send(a, "P01", "PTT_REQUEST")
                self.assertEqual(receive(a, "PTT_STATE")["speaker"], "P01")
                self.assertEqual(receive(b, "PTT_STATE")["speaker"], "P01")
                send(b, "P02", "PTT_REQUEST")
                self.assertEqual(receive(a, "PTT_STATE")["speaker"], "P01")
                receive(b, "PTT_STATE")
                b.send_bytes(b"x" * 640)
                send(b, "P02", "PTT_RELEASE")
                send(b, "P02", "PROBE")
                receive(b, "PROBE_REPLY")
                a.send_bytes(b"short")
                a.send_bytes(b"a" * 640)
                self.assertEqual(b.receive_bytes(), b"a" * 640)
                send(a, "P01", "PTT_RELEASE")
                self.assertEqual(receive(a, "PTT_STATE")["speaker"], "")
                receive(b, "PTT_STATE")
                send(b, "P02", "PTT_REQUEST")
                self.assertEqual(receive(a, "PTT_STATE")["speaker"], "P02")
            self.assertEqual(receive(a, "PTT_STATE"), {"speaker": "", "members": 1})
            send(a, "P01", "PTT_REQUEST")
            self.assertEqual(receive(a, "PTT_STATE")["speaker"], "P01")
            send(a, "P01", "PTT_LEAVE")
            send(a, "P01", "PROBE")
            receive(a, "PROBE_REPLY")
            self.assertIsNone(radio.holder)

    def test_lease_expiry(self):
        with patch.object(radio, "limit", 0.1), TestClient(app) as api, api.websocket_connect("/ws") as a:
            join(a, "P03", "FIELD")
            msg = send(a, "P03", "PTT_REQUEST")
            grant = a.receive_json()
            self.assertEqual(grant["refId"], msg["messageId"])
            self.assertEqual(receive(a, "PTT_STATE")["speaker"], "")

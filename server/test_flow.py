import os
import unittest
import uuid

from fastapi.testclient import TestClient

os.environ["LINK_DB"] = ":memory:"
from server.main import app, now


def send(ws, sender, kind, target="SERVER", **data):
    message = dict(version=1, messageId=str(uuid.uuid4()), type=kind, to=target,
                   payload=data, **{"from": sender})
    ws.send_json(message)
    return message


def receive(ws, kind):
    for _ in range(20):
        msg = ws.receive_json()
        if msg["type"] == kind:
            return msg["payload"]
        assert msg["type"] != "ERROR", msg
    raise AssertionError(kind)


class Flow(unittest.TestCase):
    def test_control(self):
        with TestClient(app) as api, api.websocket_connect("/ws") as a:
            send(a, "A01", "REGISTER", role="FIELD")
            receive(a, "REGISTERED")
            sos = send(a, "A01", "SOS", "COMMAND", eventId="s")
            receive(a, "ACK")
            a.send_json(sos)
            receive(a, "ACK")
            send(a, "A01", "SOS", "COMMAND", eventId="s")
            receive(a, "ACK")
            send(a, "A01", "SOS_ACCEPT", eventId="s")
            receive(a, "ERROR")
            with api.websocket_connect("/ws") as b:
                send(b, "B01", "REGISTER", role="COMMAND")
                events = receive(b, "REGISTERED")["events"]
                self.assertEqual([e["state"] for e in events], ["RECEIVED"])
                send(a, "A01", "STREAM_STATUS", "COMMAND", state="LIVE")
                send(a, "A01", "PROBE")
                receive(a, "PROBE_REPLY")
                self.assertEqual(api.get("/devices").json()[0]["stream"], "LIVE")
                send(b, "B01", "STREAM_STATUS", "COMMAND", state="LIVE")
                receive(b, "ERROR")
                send(a, "A01", "LOCATION_REPORT", "COMMAND", latitude=31, longitude=121,
                     accuracyMeters=10, locationTime=now(), placeName="公园北门")
                send(a, "A01", "PROBE")
                receive(a, "PROBE_REPLY")
                location = api.get("/events").json()[0]["location"]
                self.assertEqual(location["latitude"], 31)
                self.assertEqual(location["placeName"], "公园北门")
                self.assertEqual(api.get("/devices").json()[0]["location"]["placeName"], "公园北门")
                send(b, "B01", "SOS_ACCEPT", eventId="s")
                self.assertEqual(receive(a, "SOS_STATUS")["events"][0]["state"], "ACCEPTED")
                send(b, "B01", "COMMAND", "A01", eventId="c", command="请确认现场情况", expires=now()+60000)
                receive(a, "COMMAND")
                send(a, "A01", "COMMAND_RESULT", eventId="c", result="CONFIRMED")
                receive(b, "COMMAND_RESULT")
                send(b, "B01", "SOS_CLOSE", eventId="s")
                receive(a, "SOS_STATUS")
            with api.websocket_connect("/ws") as b:
                send(b, "B01", "REGISTER", role="COMMAND")
                rows = receive(b, "REGISTERED")["events"]
                self.assertEqual({r["state"] for r in rows}, {"CLOSED", "CONFIRMED"})

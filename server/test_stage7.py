"""Stage 7. Exercise the real WebSocket transport with a disposable SQLite database."""
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import uuid
from contextlib import contextmanager

from websockets.sync.client import connect


@contextmanager
def service(database):
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    with subprocess.Popen(
        [sys.executable, "-m", "uvicorn", "server.main:app", "--host", "127.0.0.1",
         "--port", str(port), "--log-level", "warning"],
        cwd=Path(__file__).resolve().parents[1], env={**os.environ, "LINK_DB": str(database)}
    ) as server:
        try:
            for _ in range(100):
                if server.poll() is not None:
                    raise RuntimeError("Uvicorn exited before startup")
                try:
                    with socket.create_connection(("127.0.0.1", port), timeout=0.2):
                        break
                except OSError:
                    time.sleep(0.05)
            else:
                raise TimeoutError("Uvicorn startup")
            yield f"ws://127.0.0.1:{port}/ws"
        finally:
            if server.poll() is None:
                server.terminate()
                server.wait(timeout=5)


def send(ws, sender, kind, target="SERVER", **payload):
    wire = json.dumps({"version": 1, "messageId": str(uuid.uuid4()), "from": sender,
                       "type": kind, "to": target, "payload": payload})
    ws.send(wire)
    return wire


def receive(ws, kind):
    for _ in range(30):
        message = json.loads(ws.recv(timeout=4))
        if message["type"] == kind:
            return message["payload"]
        if message["type"] == "ERROR":
            raise AssertionError(message)
    raise AssertionError(kind)


def states(snapshot):
    return {event["id"]: event["state"] for event in snapshot["events"]}


class DispatchRestart(unittest.TestCase):
    def test_dispatch_and_restart(self):
        with tempfile.TemporaryDirectory() as directory:
            database = Path(directory) / "stage7.db"
            with service(database) as url, connect(url, proxy=None) as a, connect(url, proxy=None) as b:
                send(a, "A01", "REGISTER", role="FIELD")
                receive(a, "REGISTERED")
                send(b, "B01", "REGISTER", role="COMMAND")
                receive(b, "REGISTERED")
                sos = send(a, "A01", "SOS", "COMMAND", eventId="rescue")
                self.assertEqual(states(receive(b, "SOS_ALERT")), {"rescue": "RECEIVED"})
                send(b, "B01", "SOS_ACCEPT", eventId="rescue")
                self.assertEqual(states(receive(a, "SOS_STATUS"))["rescue"], "ACCEPTED")
                for event, command, result in (
                    ("confirm", "请确认现场情况", "CONFIRMED"),
                    ("location", "上报当前位置", "DECLINED"),
                    ("video", "请求现场视频", "DECLINED"),
                ):
                    send(b, "B01", "COMMAND", "A01", eventId=event, command=command,
                         expires=int(time.time() * 1000) + 60000)
                    self.assertEqual(states(receive(a, "COMMAND"))[event], "PENDING")
                    send(a, "A01", "COMMAND_RESULT", eventId=event, result=result)
                    self.assertEqual(states(receive(b, "COMMAND_RESULT"))[event], result)
                deadline = int(time.time() * 1000) + 1000
                send(b, "B01", "COMMAND", "A01", eventId="timeout", command="请返回集合点",
                     expires=deadline)
                receive(a, "COMMAND")
                time.sleep(max(0, deadline / 1000 - time.time()) + 0.05)
                send(a, "A01", "COMMAND_RESULT", eventId="timeout", result="CONFIRMED")
                self.assertEqual(receive(a, "ERROR")["reason"], "INVALID_OR_EXPIRED")

            with service(database) as url, connect(url, proxy=None) as a, connect(url, proxy=None) as b:
                send(a, "A01", "REGISTER", role="FIELD")
                snapshot = receive(a, "REGISTERED")
                self.assertEqual(states(snapshot), {"rescue": "ACCEPTED", "confirm": "CONFIRMED",
                                                    "video": "DECLINED", "location": "DECLINED",
                                                    "timeout": "PENDING"})
                a.send(sos)
                receive(a, "ACK")
                send(b, "B01", "REGISTER", role="COMMAND")
                restored = receive(b, "REGISTERED")
                self.assertEqual(len(restored["events"]), 5)
                self.assertEqual(states(restored), states(snapshot))
                send(b, "B01", "SOS_CLOSE", eventId="rescue")
                self.assertEqual(states(receive(a, "SOS_STATUS"))["rescue"], "CLOSED")

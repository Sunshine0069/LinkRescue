"""Companion for Stage7Test.dispatchAndReconnect on an isolated loopback server."""
import time

from websockets.sync.client import connect

from server.test_stage7 import receive, send, states


def run():
    with connect("ws://127.0.0.1:18007/ws", proxy=None) as ws:
        send(ws, "FIELD7", "REGISTER", role="FIELD")
        assert not receive(ws, "REGISTERED")["events"], "Use a fresh test database"
        send(ws, "FIELD7", "SOS", "COMMAND", eventId="stage7-sos")
        assert states(receive(ws, "SOS_STATUS"))["stage7-sos"] == "ACCEPTED"
        for n, result in enumerate(("CONFIRMED", "DECLINED")):
            event = f"stage7-{n}"
            assert states(receive(ws, "COMMAND"))[event] == "PENDING"
            send(ws, "FIELD7", "COMMAND_RESULT", eventId=event, result=result)
        for n in (1, 2):
            send(ws, "FIELD7", "LOCATION_REPORT", "COMMAND", latitude=31 + n / 1000,
                 longitude=121, accuracyMeters=n * 10, coordinateSystem="GCJ02",
                 locationTime=int(time.time() * 1000))
            time.sleep(1)
        send(ws, "FIELD7", "PTT_JOIN")
        assert receive(ws, "PTT_STATE")["members"] == 2
        send(ws, "FIELD7", "PTT_REQUEST")
        assert receive(ws, "PTT_STATE")["speaker"] == "FIELD7"
        time.sleep(1)
    print("Field client disconnected while holding the floor")


if __name__ == "__main__":
    run()

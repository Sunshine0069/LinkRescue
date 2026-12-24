"""Single-worker LAN demo. All database mutations run on the event loop."""
import asyncio
import json
import os
import re
import sqlite3
import time
import uuid

from starlette.websockets import WebSocket, WebSocketDisconnect

from .radio import Radio

radio = Radio()
db = sqlite3.connect(os.getenv("LINK_DB", "linkrescue.sqlite3"), check_same_thread=False)
db.row_factory = sqlite3.Row
db.executescript("""
CREATE TABLE IF NOT EXISTS devices(id TEXT PRIMARY KEY, role TEXT);
CREATE TABLE IF NOT EXISTS events(
    id TEXT PRIMARY KEY, device TEXT, kind TEXT, state TEXT, created INTEGER,
    command TEXT, expires INTEGER, operator TEXT, location TEXT
);
CREATE TABLE IF NOT EXISTS receipts(sender TEXT, mid TEXT, PRIMARY KEY(sender, mid));
""")
sessions = {}
locations = {}
streams = {}
presets = ("上报当前位置", "请确认现场情况", "请返回集合点", "请求现场视频")


def now():
    return time.time_ns() // 1_000_000


def require(condition):
    if not condition:
        raise ValueError("invalid request")


async def health():
    return {"ok": True}


async def devices():
    return [dict(row, online=row["id"] in sessions, stream=streams.get(row["id"], "UNKNOWN") if row["id"] in sessions else "UNKNOWN", location=locations.get(row["id"]))
            for row in db.execute("SELECT * FROM devices ORDER BY id")]


async def events():
    return [dict(row, location=json.loads(row["location"] or "null")) for row in db.execute("SELECT * FROM events ORDER BY created DESC")]


def apply(sender, role, msg):
    kind, mid, data = msg["type"], msg["messageId"], msg["payload"]
    field = role == "FIELD"
    if kind == "STREAM_STATUS":
        require(field and msg["to"] == "COMMAND")
        require(data["state"] in ("STOPPED", "CONNECTING", "LIVE"))
        streams[sender] = data["state"]
        return "DEVICE_STATUS"
    if kind == "LOCATION_REPORT":
        require(field and msg["to"] == "COMMAND")
        require(-90 <= data["latitude"] <= 90 and -180 <= data["longitude"] <= 180)
        require(data["accuracyMeters"] >= 0 and data["locationTime"] > 0)
        locations[sender] = data
        with db:
            db.execute("UPDATE events SET location=? WHERE device=? AND kind='SOS' "
                       "AND state!='CLOSED' AND location IS NULL", (json.dumps(data), sender))
        return "DEVICE_STATUS"

    eid = data["eventId"]
    require(isinstance(eid, str) and 0 < len(eid) <= 80)
    with db:
        if not db.execute("INSERT OR IGNORE INTO receipts VALUES(?,?)", (sender, mid)).rowcount:
            return "SYNC"
        event = db.execute("SELECT * FROM events WHERE id=?", (eid,)).fetchone()
        if kind == "SOS":
            require(field and msg["to"] == "COMMAND")
            if event:
                require(event["device"] == sender and event["kind"] == "SOS")
                return "SYNC"
            db.execute("INSERT INTO events VALUES(?,?,?,'RECEIVED',?,'',0,'',?)",
                       (eid, sender, kind, now(), json.dumps(data) if data.get("locationAvailable") else None))
            return "SOS_ALERT"
        if kind == "COMMAND":
            target = msg["to"]
            require(not field and data["command"] in presets and not event)
            require(db.execute("SELECT 1 FROM devices WHERE id=? AND role='FIELD'", (target,)).fetchone())
            require(now() < data["expires"] <= now() + 360_000)
            db.execute("INSERT INTO events VALUES(?,?,?,'PENDING',?,?,?,?,NULL)",
                       (eid, target, kind, now(), data["command"], data["expires"], sender))
            return kind
        require(event and msg["to"] == "SERVER")
        if kind == "COMMAND_RESULT":
            require(field and event["device"] == sender and event["kind"] == "COMMAND")
            require(event["expires"] > now() and data["result"] in ("CONFIRMED", "DECLINED"))
            db.execute("UPDATE events SET state=? WHERE id=? AND state='PENDING'", (data["result"], eid))
            return kind
        require(not field and event["kind"] == "SOS")
        require((kind == "SOS_ACCEPT" and event["state"] == "RECEIVED") or
                (kind == "SOS_CLOSE" and event["state"] == "ACCEPTED"))
        state = "ACCEPTED" if kind == "SOS_ACCEPT" else "CLOSED"
        db.execute("UPDATE events SET state=?, operator=? WHERE id=?", (state, sender, eid))
        return "SOS_STATUS"


async def send(device, kind, payload, ref=None):
    socket, _ = sessions[device]
    await asyncio.wait_for(socket.send_json(dict(
        version=1, messageId=str(uuid.uuid4()), type=kind, to=device, timestamp=now(),
        needAck=kind == "SOS_ALERT", refId=ref, payload=payload, **{"from": "SERVER"}
    )), 4)


async def sync(device, kind):
    _, role = sessions[device]
    command = role == "COMMAND"
    rows = [e for e in await events() if command or e["device"] == device]
    await send(device, kind, {"events": rows, "devices": await devices() if command else []})


async def broadcast(kind):
    for device, (socket, role) in list(sessions.items()):
        if kind == "DEVICE_STATUS" and role != "COMMAND":
            continue
        try:
            await sync(device, kind)
        except (TimeoutError, OSError, RuntimeError, WebSocketDisconnect, KeyError):
            if sessions.get(device, (None,))[0] is socket:
                sessions.pop(device)
                try:
                    await socket.close()
                except RuntimeError:
                    pass


async def control(socket: WebSocket):
    await socket.accept()
    device = None
    try:
        first = await asyncio.wait_for(socket.receive_json(), 8)
        device, role = first["from"], first["payload"]["role"]
        require(isinstance(device, str))
        require(first["type"] == "REGISTER" and first["version"] == 1)
        require(role in ("FIELD", "COMMAND") and re.fullmatch("[A-Za-z0-9_-]{1,32}", device))
        require(device not in ("COMMAND", "SERVER"))
        with db:
            db.execute("INSERT OR IGNORE INTO devices VALUES(?,?)", (device, role))
            require(db.execute("SELECT role FROM devices WHERE id=?", (device,)).fetchone()[0] == role)
        previous = sessions.get(device)
        streams.pop(device, None)
        sessions[device] = (socket, role)
        if previous:
            radio.leave(previous[0])
            try:
                await previous[0].close(code=4001)
            except (RuntimeError, OSError, WebSocketDisconnect):
                pass
        await sync(device, "REGISTERED")
        await broadcast("DEVICE_STATUS")
        while True:
            incoming = await socket.receive()
            if incoming["type"] == "websocket.disconnect":
                return
            if sessions.get(device, (None,))[0] is not socket:
                return
            if incoming.get("bytes") is not None:
                radio.audio(socket, incoming["bytes"])
                continue
            msg = json.loads(incoming["text"])
            require(isinstance(msg, dict))
            mid = msg["messageId"]
            require(isinstance(mid, str) and 0 < len(mid) <= 80)
            try:
                require(msg["from"] == device and msg["version"] == 1)
                require(isinstance(msg["payload"], dict))
                if msg["type"] in ("PTT_JOIN", "PTT_REQUEST", "PTT_RELEASE", "PTT_LEAVE"):
                    require(msg["to"] == "SERVER")
                    radio.control(socket, device, msg["type"], mid)
                    continue
                if msg["type"] == "ACK":
                    continue
                if msg["type"] == "PROBE":
                    await send(device, "PROBE_REPLY", {}, mid)
                    continue
                update = apply(device, role, msg)
            except (ValueError, KeyError, TypeError, OverflowError, sqlite3.IntegrityError):
                await send(device, "ERROR", {"reason": "INVALID_OR_EXPIRED"}, mid)
                continue
            if update != "DEVICE_STATUS":
                await send(device, "ACK", {}, mid)
            await broadcast(update)
    except (WebSocketDisconnect, RuntimeError, OSError, TimeoutError):
        pass
    except (KeyError, TypeError, ValueError):
        await socket.close(code=4003)
    finally:
        radio.leave(socket)
        if isinstance(device, str) and sessions.get(device, (None,))[0] is socket:
            sessions.pop(device)
            await broadcast("DEVICE_STATUS")

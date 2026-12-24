"""One foreground group. Binary packets are 40 ms of 8 kHz mono PCM16."""
import asyncio
import time
import uuid


class Radio:
    def __init__(self, limit=30):
        self.limit = limit
        self.members = {}
        self.holder = None
        self.request = None
        self.timer = None

    async def pump(self, socket, queue):
        try:
            while True:
                packet = await queue.get()
                send = socket.send_bytes if isinstance(packet, bytes) else socket.send_json
                await asyncio.wait_for(send(packet), 1)
        except (RuntimeError, OSError, TimeoutError):
            self.leave(socket)
            try:
                await socket.close(code=1013)
            except (RuntimeError, OSError):
                pass

    def notify(self):
        speaker = self.members[self.holder][0] if self.holder else ""
        for socket, (device, queue, _) in self.members.items():
            if queue.full():
                queue.get_nowait()
            queue.put_nowait({
                "type": "PTT_STATE", "version": 1, "from": "SERVER", "to": device,
                "messageId": str(uuid.uuid4()), "timestamp": time.time_ns() // 1_000_000,
                "needAck": False, "refId": self.request if socket is self.holder else None,
                "payload": {"speaker": speaker, "members": len(self.members)}
            })

    def leave(self, socket):
        member = self.members.pop(socket, None)
        if not member:
            return
        if member[2] is not asyncio.current_task():
            member[2].cancel()
        if self.holder is socket:
            self.release()
        else:
            self.notify()

    def release(self):
        self.timer.cancel()
        self.holder = self.request = self.timer = None
        self.notify()

    def control(self, socket, device, kind, mid):
        if kind == "PTT_JOIN":
            if socket not in self.members:
                queue = asyncio.Queue(maxsize=6)
                self.members[socket] = (device, queue, asyncio.create_task(self.pump(socket, queue)))
            self.notify()
        elif kind == "PTT_LEAVE":
            self.leave(socket)
        elif socket in self.members:
            if kind == "PTT_REQUEST":
                if self.holder is None:
                    self.holder, self.request = socket, mid
                    self.timer = asyncio.get_running_loop().call_later(self.limit, self.release)
                self.notify()
            elif kind == "PTT_RELEASE" and self.holder is socket:
                self.release()

    def audio(self, socket, packet):
        if socket is not self.holder or len(packet) != 640:
            return
        for peer, (_, queue, _) in self.members.items():
            if peer is not socket and not queue.full():
                queue.put_nowait(packet)

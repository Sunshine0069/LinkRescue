"""Termux entry point without native Pydantic dependencies."""
import asyncio
from contextlib import asynccontextmanager
import logging
import os
import re

from starlette.applications import Starlette
from starlette.responses import JSONResponse
from starlette.routing import Route, WebSocketRoute

from .dispatch import control, devices, events, health


def json_route(path, handler):
    async def respond(request):
        return JSONResponse(await handler())

    return Route(path, respond, name=handler.__name__)


class Discovery(asyncio.DatagramProtocol):
    def __init__(self, api, media):
        self.ports = f"{api} {media}".encode("ascii")

    def connection_made(self, transport):
        self.transport = transport

    def datagram_received(self, data, peer):
        match = re.fullmatch(rb"LINKRESCUE/1 FIND ([0-9a-f]{32})", data)
        if match:
            reply = b"LINKRESCUE/1 HERE " + match[1] + b" " + self.ports
            self.transport.sendto(reply, peer)


@asynccontextmanager
async def lifespan(app):
    transport = None
    if "LINK_DISCOVERY_HOST" in os.environ:
        host = os.environ["LINK_DISCOVERY_HOST"]
        try:
            transport, _ = await asyncio.get_running_loop().create_datagram_endpoint(
                lambda: Discovery(os.environ["LINK_API"], os.environ["LINK_MEDIA"]),
                local_addr=(host, 38554),
            )
        except OSError as error:
            logging.warning("Discovery unavailable, use manual setup: %s", error)
    try:
        yield
    finally:
        if transport:
            transport.close()


app = Starlette(lifespan=lifespan, routes=[
    json_route("/health", health),
    json_route("/devices", devices),
    json_route("/events", events),
    WebSocketRoute("/ws", control),
])

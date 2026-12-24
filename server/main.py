"""FastAPI entry point for the desktop server."""
from fastapi import FastAPI

from .dispatch import control, devices, events, health, now, radio

app = FastAPI()
app.get("/health")(health)
app.get("/devices")(devices)
app.get("/events")(events)
app.websocket("/ws")(control)

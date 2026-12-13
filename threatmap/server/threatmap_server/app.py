"""HTTP and WebSocket API.

  GET  /                 small web viewer (handy for checking the server from a browser)
  GET  /api/health       {"ok": true, ...}
  GET  /api/feeds        status of every feed
  GET  /api/stats        live and dataset statistics
  GET  /api/recent       the latest events (?limit=1..300)
  GET  /world.json       country outlines used by the viewers
  WS   /ws               {"type":"hello"} then {"type":"events"} batches and {"type":"stats"} every 5 s

When TM_TOKEN is set, every call needs ?token=… or the header "Authorization: Bearer …".
"""
from __future__ import annotations

import asyncio
import hmac
import json
import logging
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import Depends, FastAPI, HTTPException, Query, Request, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse

from .config import Settings
from .engine import Engine

import utils.transport
import utils.session
STATIC = Path(__file__).parent / "static"
log = logging.getLogger("threatmap.app")


def create_app(settings: Settings | None = None, engine: Engine | None = None, start_engine: bool = True) -> FastAPI:
    settings = settings or Settings()
    engine = engine or Engine(settings)

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        if start_engine:
            await engine.start()
        yield
        if start_engine:
            await engine.stop()

    app = FastAPI(title="ThreatMap server", version="1.0", lifespan=lifespan)
    app.state.engine = engine

    def token_ok(given: str | None) -> bool:
        return not settings.token or (given is not None and hmac.compare_digest(given, settings.token))

    def given_token(request_headers, query_token: str | None) -> str | None:
        auth = request_headers.get("authorization", "")
        if auth.lower().startswith("bearer "):
            return auth[7:].strip()
        return query_token

    async def require_token(request: Request, token: str | None = Query(default=None)) -> None:
        if not token_ok(given_token(request.headers, token)):
            raise HTTPException(status_code=401, detail="missing or wrong token")

    @app.get("/", include_in_schema=False)
    async def index():
        return FileResponse(STATIC / "index.html")

    @app.get("/world.json", include_in_schema=False)
    async def world():
        return FileResponse(STATIC / "world.json", media_type="application/json")

    @app.get("/api/health", dependencies=[Depends(require_token)])
    async def health():
        st = engine.stats()
        return {"ok": True, "server": "ThreatMap", "protocol": 1, "geoip": st["geoip"], "feeds": st["feeds"],
                "indicators": st["dataset"]["indicators"], "clients": len(engine.hub.clients)}

    @app.get("/api/feeds", dependencies=[Depends(require_token)])
    async def feeds():
        return {"feeds": [s.to_json() for s in engine.states]}

    @app.get("/api/stats", dependencies=[Depends(require_token)])
    async def stats():
        return engine.stats()

    @app.get("/api/recent", dependencies=[Depends(require_token)])
    async def recent(limit: int = Query(default=100, ge=1, le=300)):
        return {"events": list(engine.recent)[-limit:]}

    @app.websocket("/ws")
    async def ws(socket: WebSocket, token: str | None = Query(default=None)):
        if not token_ok(given_token(socket.headers, token)):
            await socket.close(code=4401, reason="missing or wrong token")
            return
        await socket.accept()
        queue = engine.hub.subscribe()
        try:
            await socket.send_text(json.dumps(engine.hello(), separators=(",", ":")))
            await socket.send_text(json.dumps({"type": "stats", "stats": engine.stats()}, separators=(",", ":")))
            backlog = list(engine.recent)[-60:]
            if backlog:
                await socket.send_text(json.dumps({"type": "events", "backlog": True, "events": backlog}, separators=(",", ":")))
            receiver = asyncio.create_task(_drain(socket))
            while not receiver.done():
                getter = asyncio.create_task(queue.get())
                done, _ = await asyncio.wait({getter, receiver}, timeout=25, return_when=asyncio.FIRST_COMPLETED)
                if getter in done:
                    await socket.send_text(getter.result())
                else:
                    getter.cancel()
                    if not receiver.done():
                        await socket.send_text('{"type":"ping"}')
        except (WebSocketDisconnect, RuntimeError):
            pass
        finally:
            engine.hub.unsubscribe(queue)

    return app


async def _drain(socket: WebSocket) -> None:
    """Read (and ignore) client messages so we notice when the client goes away."""
    try:
        while True:
            await socket.receive_text()
    except (WebSocketDisconnect, RuntimeError):
        return

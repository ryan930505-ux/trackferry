"""A pretend TrackFerry service. Everything in it is made up."""
import asyncio
import json
from pathlib import Path

from aiohttp import web
import pytest
import pytest_socket


OURS = str(Path(__file__).parents[2] / "custom_components")
TOKEN = "tfha_made_up"
CONTROLS = ["play", "pause", "stop", "volume", "wake", "media", "announce", "say", "mode", "next", "previous", "seek"]


def speaker(key, name, did, **more):
    return {"speaker_id": key, "miot_did": did, "name": name, "model": "LX06", "mode": "takeover", "online": True,
            "controls": CONTROLS, "state": "playing", "activity": None, "source_kind": "trackferry",
            "source": "library", "play_id": 7, "track_id": 3, "title": "渡口", "artist": "青岚", "album": "晚潮",
            "duration_ms": 200000, "position_ms": 1000, "position_updated_at": "2026-01-02T03:04:05.000Z",
            "playback_rate": 1, "volume": 30, "muted": False, "cover": "/api/ha/cover/c1", "cover_version": "c1",
            "cover_colors": [], "lyrics": None, "play_mode": "loop", "queue": {"name": "晨间", "at": 1, "total": 9},
            "last_request": None, "updated_at": "", "stale": False, **more}


class Service:
    def __init__(self):
        self.speakers = [speaker("s1", "客厅", "100001"), speaker("s2", "书房", "100002")]
        self.calls, self.sounds, self.refuse = [], [], None
        self.closing = asyncio.Event()
        self.brand = None
        self.lyrics = {"schema_version": 1, "track_id": 3, "synced": True, "lines": [{"t": 1000, "text": "第一句"}]}

    def snapshot(self):
        return {"schema_version": 1, "server_time": "2026-01-02T03:04:05.000Z", "instance_id": "a", "seq": 1,
                "speakers": self.speakers}

    def app(self):
        app = web.Application(client_max_size=9 << 20, middlewares=[self.guard])
        app.add_routes([
            web.get("/api/ha/state", self.state), web.get("/api/ha/events", self.events),
            web.get("/api/ha/browse", self.browse), web.get("/api/ha/search", self.search),
            web.get("/api/ha/cover/{id}", self.picture),
            web.get("/api/ha/lyrics/3", self.track_lyrics),
            web.get("/api/brand", self.brand_config), web.get("/api/brand/mark", self.brand_mark),
            web.post("/api/ha/speakers/{id}/{what}", self.told), web.post("/api/ha/announce", self.announce),
            web.get("/clip.mp3", self.clip),
        ])
        return app

    @web.middleware
    async def guard(self, request, handler):
        if request.path in ("/api/brand", "/api/brand/mark"):
            assert "Authorization" not in request.headers
            return await handler(request)
        if request.path.startswith("/api/") and request.headers.get("Authorization") != f"Bearer {TOKEN}":
            return web.json_response({"error": "unauthorized"}, status=401)
        return await handler(request)

    async def brand_config(self, request):
        if self.brand is None:
            raise web.HTTPNotFound()
        return web.json_response(self.brand)

    async def brand_mark(self, request):
        return web.Response(body=b"\x89PNG\r\n\x1a\nmark", content_type="image/png")

    async def state(self, request):
        return web.json_response(self.snapshot())

    async def track_lyrics(self, request):
        return web.json_response(self.lyrics)

    async def picture(self, request):
        return web.Response(body=b"picture", content_type="image/png")

    async def clip(self, request):
        return web.Response(body=b"ID3clip", content_type="audio/mpeg")

    async def events(self, request):
        response = web.StreamResponse(headers={"Content-Type": "text/event-stream"})
        await response.prepare(request)
        await response.write(f"event: snapshot\ndata: {json.dumps(self.snapshot())}\n\n".encode())
        await self.closing.wait()
        return response

    async def browse(self, request):
        where = request.query["id"]
        self.calls.append(("browse", where))
        if where == "":
            return web.json_response({"id": "", "kind": "root", "title": "TrackFerry", "can_play": False, "can_open": True,
                                      "children": [{"id": "albums", "kind": "folder", "title": "专辑", "can_play": False, "can_open": True}]})
        if where == "album:a%2F1":
            return web.json_response({"id": where, "kind": "album", "title": "晚潮", "subtitle": "青岚", "cover": "/api/ha/cover/c1",
                                      "can_play": True, "can_open": True, "total": 5, "children": [
                                          {"id": where + "?track=3", "kind": "track", "title": "渡口", "subtitle": "青岚",
                                           "cover": "/api/ha/cover/c1", "can_play": True, "can_open": False}]})
        return web.json_response({"error": "not_found", "message": "没有"}, status=404)

    async def search(self, request):
        self.calls.append(("search", request.query["q"]))
        return web.json_response({"results": [
            {"id": "track?track=3", "kind": "track", "title": "渡口", "subtitle": "青岚", "can_play": True, "can_open": False},
            {"id": "album:a%2F1", "kind": "album", "title": "渡口", "can_play": True, "can_open": True}]})

    async def told(self, request):
        what = request.match_info["what"]
        self.calls.append((request.match_info["id"], what, await request.json()))
        if self.refuse:
            return web.json_response({"error": "x", "message": self.refuse}, status=409)
        if what == "play":
            return web.json_response({"targets": [{"run_id": 7}]}, status=202)
        return web.Response(status=204)

    async def announce(self, request):
        self.sounds.append((request.query.getall("device"), request.query.get("volume"), request.query.get("url") or await request.read()))
        return web.json_response({"id": "j"}, status=202)


@pytest.fixture(autouse=True)
def integrations(enable_custom_integrations):
    """Put the integration of this repository next to those the test package brings."""
    import custom_components  # found only once there is a hass

    if OURS not in custom_components.__path__:
        custom_components.__path__.append(OURS)


@pytest.fixture
async def service(socket_enabled):
    pytest_socket.socket_allow_hosts(["127.0.0.1"])
    it = Service()
    runner = web.AppRunner(it.app())
    await runner.setup()
    site = web.TCPSite(runner, "127.0.0.1", 0)
    await site.start()
    it.url = f"http://127.0.0.1:{site._server.sockets[0].getsockname()[1]}"
    yield it
    it.closing.set()
    await runner.cleanup()

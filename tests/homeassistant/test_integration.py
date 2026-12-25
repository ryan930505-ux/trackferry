"""Tests against a real Home Assistant core and the pretend service of conftest.py."""
from conftest import TOKEN
import pytest
from pytest_homeassistant_custom_component.common import MockConfigEntry

from homeassistant import config_entries
from homeassistant.components.media_player import MediaPlayerEntityFeature as Feature
from homeassistant.data_entry_flow import FlowResultType
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers import device_registry as dr, entity_registry as er
from homeassistant.setup import async_setup_component

DOMAIN = "trackferry"


@pytest.fixture
async def existing(hass):
    """The speaker as another integration knows it."""
    entry = MockConfigEntry(domain="other")
    entry.add_to_hass(hass)
    device = dr.async_get(hass).async_get_or_create(config_entry_id=entry.entry_id, identifiers={("other", "1")}, name="客厅音箱")
    return er.async_get(hass).async_get_or_create("media_player", "other", "xiaomi.100001", device_id=device.id, config_entry=entry)


async def start(hass, service, **options):
    await async_setup_component(hass, "media_source", {})
    entry = MockConfigEntry(domain=DOMAIN, data={"url": service.url, "token": TOKEN}, options=options)
    entry.add_to_hass(hass)
    assert await hass.config_entries.async_setup(entry.entry_id)
    await hass.async_block_till_done()
    return entry


def player(hass, key="s1"):
    return er.async_get(hass).async_get_entity_id("media_player", DOMAIN, f"{key}_player")


async def act(hass, name, key="s1", response=False, **data):
    return await hass.services.async_call("media_player", name, {"entity_id": player(hass, key), **data}, blocking=True, return_response=response)


async def test_unwanted_speaker_gets_nothing(hass, service, existing):
    flow = await hass.config_entries.flow.async_init(DOMAIN, context={"source": config_entries.SOURCE_USER})
    flow = await hass.config_entries.flow.async_configure(flow["flow_id"], {"url": service.url, "token": TOKEN})
    assert flow["step_id"] == "speakers"
    nobody = await hass.config_entries.flow.async_configure(flow["flow_id"], {"speakers": []})
    assert nobody["errors"] == {"base": "none_wanted"}
    flow = await hass.config_entries.flow.async_configure(flow["flow_id"], {"speakers": ["s1"]})
    assert flow["step_id"] == "links"
    fields = list(flow["data_schema"].schema)
    assert len(fields) == 1 and fields[0].description["suggested_value"] == existing.entity_id
    flow = await hass.config_entries.flow.async_configure(flow["flow_id"], {str(fields[0]): existing.entity_id})
    assert flow["type"] is FlowResultType.CREATE_ENTRY
    await hass.async_block_till_done()
    entry = flow["result"]
    rows = er.async_entries_for_config_entry(er.async_get(hass), entry.entry_id)
    assert {row.unique_id for row in rows} == {"s1_player", "s1_wake", "s1_say"}
    assert {row.device_id for row in rows} == {existing.device_id}
    assert not dr.async_entries_for_config_entry(dr.async_get(hass), entry.entry_id)


async def test_options_remove_and_bring_back(hass, service):
    entry = await start(hass, service)
    devices = dr.async_get(hass)
    assert player(hass, "s2") and len(dr.async_entries_for_config_entry(devices, entry.entry_id)) == 2

    async def choose(*keys):
        flow = await hass.config_entries.options.async_init(entry.entry_id)
        flow = await hass.config_entries.options.async_configure(flow["flow_id"], {"speakers": list(keys)})
        flow = await hass.config_entries.options.async_configure(flow["flow_id"], {})
        assert flow["type"] is FlowResultType.CREATE_ENTRY
        await hass.async_block_till_done()

    await choose("s1")
    assert entry.options["excluded"] == ["s2"]
    assert player(hass) and not player(hass, "s2")
    assert len(dr.async_entries_for_config_entry(devices, entry.entry_id)) == 1
    await choose("s1", "s2")
    assert player(hass, "s2") and entry.options["excluded"] == []


async def test_player_shows_and_controls(hass, service):
    await start(hass, service)
    state = hass.states.get(player(hass))
    # Music Assistant only offers players that have these.
    for want in (Feature.PLAY_MEDIA, Feature.PAUSE, Feature.VOLUME_SET, Feature.MEDIA_ANNOUNCE, Feature.BROWSE_MEDIA,
                 Feature.SEARCH_MEDIA, Feature.SEEK, Feature.NEXT_TRACK, Feature.SHUFFLE_SET, Feature.REPEAT_SET):
        assert state.attributes["supported_features"] & want
    assert state.attributes["shuffle"] is False and state.attributes["repeat"] == "all"
    assert state.attributes["media_playlist"] == "晨间"
    for name, data, body in (
        ("media_next_track", {}, {"action": "next"}), ("media_previous_track", {}, {"action": "previous"}),
        ("media_seek", {"seek_position": 12.5}, {"action": "seek", "position": 12500, "run_id": 7}),
        ("shuffle_set", {"shuffle": True}, {"action": "mode", "mode": "shuffle"}),
        ("repeat_set", {"repeat": "one"}, {"action": "mode", "mode": "one"}),
        ("repeat_set", {"repeat": "off"}, {"action": "mode", "mode": "order"}),
        ("volume_up", {}, {"action": "volume", "volume": 35}), ("volume_mute", {"is_volume_muted": True}, {"action": "volume", "volume": 0}),
    ):
        await act(hass, name, **data)
        assert service.calls[-1] == ("s1", "control", body), name
    service.refuse = "没有下一首"
    with pytest.raises(HomeAssistantError, match="没有下一首"):
        await act(hass, "media_next_track")


@pytest.mark.parametrize("offset", [None, 500])
async def test_lyrics_offset_during_same_play(hass, service, hass_ws_client, offset):
    service.speakers[0]["lyrics"] = "/api/ha/lyrics/3"
    if offset is not None:
        service.lyrics["offset_ms"] = offset
    await start(hass, service)
    ws = await hass_ws_client(hass)

    async def lyrics():
        await ws.send_json_auto_id({"type": "trackferry/lyrics", "entity_id": player(hass)})
        return (await ws.receive_json())["result"]

    first = await lyrics()
    assert first["synced"] and first["lines"] == service.lyrics["lines"]
    assert first["offset_ms"] == (offset or 0)
    service.lyrics["offset_ms"] = -300
    assert (await lyrics())["offset_ms"] == -300


async def test_old_service_offers_only_what_it_can(hass, service):
    for row in service.speakers:
        row["controls"] = ["play", "pause", "stop", "volume"]
        del row["play_mode"], row["queue"]
    await start(hass, service)
    state = hass.states.get(player(hass))
    assert not state.attributes["supported_features"] & (Feature.PLAY_MEDIA | Feature.NEXT_TRACK | Feature.SHUFFLE_SET)


async def test_browse_and_search(hass, service, hass_ws_client, hass_client_no_auth):
    await start(hass, service)
    ws = await hass_ws_client(hass)

    async def ask(**message):
        await ws.send_json_auto_id({"entity_id": player(hass), **message})
        return await ws.receive_json()

    top = (await ask(type="media_player/browse_media"))["result"]
    assert top["children"][0]["title"] == "专辑" and top["can_search"]
    assert (await ask(type="media_player/browse_media", media_content_type="folder", media_content_id="trackferry:gone"))["success"] is False
    album = (await ask(type="media_player/browse_media", media_content_type="album", media_content_id="trackferry:album:a%2F1"))["result"]
    assert album["title"] == "晚潮 - 青岚" and album["not_shown"] == 4
    song = album["children"][0]
    assert song["media_content_id"] == "trackferry:album:a%2F1?track=3" and song["can_play"]
    picture = await (await hass_client_no_auth()).get(song["thumbnail"])
    assert picture.status == 200 and await picture.read() == b"picture"
    await ws.send_json_auto_id({"type": "trackferry/set_play_mode", "entity_id": player(hass), "mode": "order"})
    assert (await ws.receive_json())["success"] and service.calls[-1] == ("s1", "control", {"action": "mode", "mode": "order"})
    await ws.send_json_auto_id({"type": "trackferry/speakers"})
    rows = (await ws.receive_json())["result"]
    assert [row["name"] for row in rows] == ["客厅", "书房"]
    assert rows[0]["say_entity_id"] == er.async_get(hass).async_get_entity_id("notify", DOMAIN, "s1_say")
    found = await act(hass, "search_media", response=True, search_query="渡口", media_filter_classes=["album"])
    assert [row.media_class for row in found[player(hass)].result] == ["album"]


async def test_play(hass, service):
    await start(hass, service)

    async def play(kind, what, **more):
        await act(hass, "play_media", media_content_type=kind, media_content_id=what, **more)
        return service.calls[-1][2]

    assert await play("album", "trackferry:album:a%2F1?track=3") == {"id": "album:a%2F1?track=3"}
    assert await play("track", "trackferry:track?track=3", enqueue="next") == {"id": "track?track=3", "next": True}
    assert await play("music", "青岚的渡口") == {"text": "青岚的渡口"}
    assert await play("playlist", "晨间") == {"text": "播放歌单晨间"}
    assert await play("music", "渡口", enqueue="add") == {"id": "track?track=3", "last": True}
    # As Music Assistant does it.
    url = "http://192.0.2.5:8097/flow/a/b.mp3"
    assert await play("music", url, enqueue="replace", extra={"metadata": {
        "title": "夜航", "artist": "松风", "album": "灯塔", "duration": 180}}) == {"url": url, "title": "夜航"}
    state = hass.states.get(player(hass)).attributes
    assert state["media_content_id"] == url and state["media_artist"] == "松风"


async def test_announce_and_say(hass, service):
    await start(hass, service)
    # Somewhere else: TrackFerry fetches it, under its own rules for addresses at home.
    await act(hass, "play_media", media_content_type="music", media_content_id=service.url + "/clip.mp3", announce=True, extra={"volume": 40})
    assert service.sounds == [(["s1"], "40", service.url + "/clip.mp3")]
    # Home Assistant itself (speech, media sources): it reads the sound and hands it over.
    await hass.config.async_update(internal_url=service.url)
    await act(hass, "play_media", media_content_type="music", media_content_id=service.url + "/clip.mp3", announce=True)
    assert service.sounds[-1] == (["s1"], None, b"ID3clip")
    with pytest.raises(HomeAssistantError, match="404"):
        await act(hass, "play_media", media_content_type="music", media_content_id=service.url + "/gone.mp3", announce=True)
    say = er.async_get(hass).async_get_entity_id("notify", DOMAIN, "s1_say")
    await hass.services.async_call("notify", "send_message", {"entity_id": say, "message": "快递到了"}, blocking=True)
    assert service.calls[-1] == ("s1", "say", {"text": "快递到了"})


async def test_card_brand(hass, service, hass_ws_client):
    await start(hass, service)
    ws = await hass_ws_client(hass)

    async def brand():
        await ws.send_json_auto_id({"type": "trackferry/brand", "entity_id": player(hass)})
        return (await ws.receive_json())["result"]

    assert await brand() == {"preset": "koi"}  # older service
    service.brand = {"preset": "ferry", "custom": True, "image_url": "/api/brand/image"}
    assert await brand() == {"preset": "ferry"}
    service.brand = {"preset": "custom", "custom": True, "mark_url": "/api/brand/mark?v=5"}
    assert await brand() == {"preset": "custom", "png": "iVBORw0KGgptYXJr"}


async def test_card_is_served(hass, service, hass_client_no_auth):
    await start(hass, service)
    web = await hass_client_no_auth()
    card = await web.get("/trackferry_static/trackferry-card.js")
    assert card.status == 200 and "customElements.define('trackferry-card'" in await card.text()
    assert (await web.get("/trackferry_static/fish.webp")).status == 200
    for preset in ("ferry", "vinyl", "glass_note", "cassette", "headphones", "soundwave", "kitten"):
        atlas = await web.get(f"/trackferry_static/{preset}-atlas.webp")
        assert atlas.status == 200 and atlas.content_type == "image/webp"

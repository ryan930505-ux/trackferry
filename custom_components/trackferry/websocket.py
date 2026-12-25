"""Commands the card and the 3D home use. The token never reaches the browser."""
from __future__ import annotations

from typing import Any

import voluptuous as vol

from homeassistant.auth.permissions.const import POLICY_CONTROL, POLICY_READ
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback
from homeassistant.helpers import entity_registry as er

from .client import ControlError, TrackFerryError
from .const import DOMAIN


def speakers(hass: HomeAssistant):
    registry = er.async_get(hass)
    for entry in hass.config_entries.async_loaded_entries(DOMAIN):
        hub = entry.runtime_data
        for speaker_id, speaker in hub.speakers.items():
            player = registry.async_get_entity_id("media_player", DOMAIN, f"{speaker_id}_player")
            if player:
                yield hub, speaker_id, speaker, player, registry.async_get_entity_id(
                    "button", DOMAIN, f"{speaker_id}_wake")


def say_entity(hass: HomeAssistant, speaker_id: str) -> str | None:
    return er.async_get(hass).async_get_entity_id("notify", DOMAIN, f"{speaker_id}_say")


@callback
def async_register(hass: HomeAssistant) -> None:
    websocket_api.async_register_command(hass, ws_speakers)
    websocket_api.async_register_command(hass, ws_brand)
    websocket_api.async_register_command(hass, ws_lyrics)
    websocket_api.async_register_command(hass, ws_set_play_mode)


@websocket_api.websocket_command({vol.Required("type"): "trackferry/speakers"})
@callback
def ws_speakers(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    check = connection.user.permissions.check_entity
    connection.send_result(msg["id"], [
        {"entity_id": player, "wake_entity_id": wake, "say_entity_id": say_entity(hass, speaker_id),
         "name": speaker.get("name"), "mode": speaker.get("mode"), "linked_entity": hub.linked_entity(speaker_id),
         "modes": "mode" in (speaker.get("controls") or [])}
        for hub, speaker_id, speaker, player, wake in speakers(hass) if check(player, POLICY_READ)
    ])


@websocket_api.websocket_command({vol.Required("type"): "trackferry/brand", vol.Required("entity_id"): str})
@websocket_api.async_response
async def ws_brand(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not connection.user.permissions.check_entity(msg["entity_id"], POLICY_READ):
        connection.send_error(msg["id"], websocket_api.ERR_UNAUTHORIZED, "Not allowed")
        return
    for hub, _, _, player, _ in speakers(hass):
        if player == msg["entity_id"]:
            try:
                brand = await hub.client.brand()
            except TrackFerryError:
                brand = {"preset": "koi"}
            connection.send_result(msg["id"], brand)
            return
    connection.send_error(msg["id"], websocket_api.ERR_NOT_FOUND, "Unknown speaker")


@websocket_api.websocket_command({vol.Required("type"): "trackferry/lyrics", vol.Required("entity_id"): str})
@websocket_api.async_response
async def ws_lyrics(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not connection.user.permissions.check_entity(msg["entity_id"], POLICY_READ):
        connection.send_error(msg["id"], websocket_api.ERR_UNAUTHORIZED, "Not allowed")
        return
    for hub, speaker_id, _, player, _ in speakers(hass):
        if player == msg["entity_id"]:
            try:
                connection.send_result(msg["id"], await hub.lyrics(speaker_id))
            except TrackFerryError:
                connection.send_error(msg["id"], websocket_api.ERR_HOME_ASSISTANT_ERROR, "Lyrics not available")
            return
    connection.send_error(msg["id"], websocket_api.ERR_NOT_FOUND, "Unknown speaker")


@websocket_api.websocket_command({
    vol.Required("type"): "trackferry/set_play_mode",
    vol.Required("entity_id"): str,
    vol.Required("mode"): vol.In(("loop", "shuffle", "one", "order")),
})
@websocket_api.async_response
async def ws_set_play_mode(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    """How a speaker goes through a list, in the words of the service rather than shuffle and repeat."""
    if not connection.user.permissions.check_entity(msg["entity_id"], POLICY_CONTROL):
        connection.send_error(msg["id"], websocket_api.ERR_UNAUTHORIZED, "没有操作此音箱的权限")
        return
    for hub, speaker_id, speaker, player, _ in speakers(hass):
        if player != msg["entity_id"]:
            continue
        if not hub.connected or speaker.get("online") is not True or speaker.get("mode") == "off":
            connection.send_error(msg["id"], websocket_api.ERR_HOME_ASSISTANT_ERROR, "音箱暂时不可操作")
            return
        if "mode" not in (speaker.get("controls") or []):
            connection.send_error(msg["id"], websocket_api.ERR_NOT_SUPPORTED, "这台音箱不能换播放方式，请更新 TrackFerry")
            return
        try:
            await hub.client.control(speaker_id, "mode", mode=msg["mode"])
        except ControlError as err:
            connection.send_error(msg["id"], websocket_api.ERR_HOME_ASSISTANT_ERROR, str(err))
        except TrackFerryError:
            connection.send_error(msg["id"], websocket_api.ERR_HOME_ASSISTANT_ERROR, "TrackFerry 暂时不可用")
        else:
            connection.send_result(msg["id"])
        return
    connection.send_error(msg["id"], websocket_api.ERR_NOT_FOUND, "没有找到这台音箱")

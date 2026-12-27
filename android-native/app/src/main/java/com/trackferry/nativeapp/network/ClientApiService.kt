package com.trackferry.nativeapp.network

import androidx.compose.ui.graphics.Color
import com.google.gson.stream.JsonReader
import com.trackferry.nativeapp.BuildConfig
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.core.TfCoreBridge
import com.trackferry.nativeapp.player.MvItem
import com.trackferry.nativeapp.model.Album
import com.trackferry.nativeapp.model.Artist
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.AuthResult
import com.trackferry.nativeapp.model.ChartBoard
import com.trackferry.nativeapp.model.ChartItem
import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PairingSession
import com.trackferry.nativeapp.model.Playlist
import com.trackferry.nativeapp.model.PlaylistSource
import com.trackferry.nativeapp.model.SyncedPlaylistSummary
import com.trackferry.nativeapp.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class PairCodeResponse(
    val code: String,
    val expiresInSec: Int,
)

/** 登录前对一个地址的检查结果。 */
sealed interface ServerCheck {
    data class Ready(
        val baseUrl: String,
        val serverId: String,
        val name: String,
        val version: String,
        val setupRequired: Boolean,
        val packaged: Boolean,
        val setupCode: String,
        val multiUser: Boolean = false,
        val supportsUsers: Boolean = false,
    ) : ServerCheck

    data class Failed(val message: String) : ServerCheck
}

data class AuthTokenResponse(
    val token: String,
    val serverId: String,
    val serverName: String,
)

data class LibrarySyncPayload(
    val version: Long,
    val latestVersion: Long,
    val fullSync: Boolean,
    val hasMore: Boolean,
    val nextCursor: Long,
    val tracks: List<Track>,
    val deletedTrackIds: List<String>,
    val albums: List<Album>,
    val artists: List<Artist>,
    val playlists: List<Playlist>,
    val deletedPlaylistIds: List<String>,
    /** 专辑与歌手清单的内容标记；带着标记而清单为空，表示和手里的一样。 */
    val catalogTag: String = "",
    /** 服务端原始 JSON，供 Rust tf-core 原子落盘 SQLite + FTS5 索引。 */
    val rawJson: String = "",
)

data class LyricsPayload(
    val lrc: String,
    val translation: String? = null,
    val offsetMs: Long = 0L,
    val from: String = "",
    val choice: String = "auto",
    val origin: String = "",
)

data class PlaylistDetailPayload(
    val id: String,
    val name: String,
    val description: String,
    val trackIds: List<String>,
    val lastPlayedIndex: Int = 0,
    val lastPlayedPositionMs: Long = 0L,
)

data class FolderNodePayload(
    val id: String,
    val parentId: String = "",
    val name: String,
    val source: String = "",
    val sourceName: String = "",
    val relPath: String = "",
    val coverUrl: String? = null,
    val previewCoverUrls: List<String> = emptyList(),
    val directTracks: Int = 0,
    val totalTracks: Int = 0,
    val childCount: Int = 0,
    val addedMs: Long = 0L,
    val randomExcluded: Boolean = false,
    val inheritedExcluded: Boolean = false,
)

data class FolderBreadcrumbPayload(
    val id: String,
    val name: String,
)

data class FolderTreePayload(
    val enabled: Boolean = true,
    val available: Boolean = false,
    val rootId: String = "",
    val multiSource: Boolean = false,
    val nodes: List<FolderNodePayload> = emptyList(),
    val missingSources: List<String> = emptyList(),
)

data class FolderListeningPayload(
    val ordered: Boolean = false,
    val remember: Boolean = false,
    val byTitle: Boolean = false,
)

data class FolderResumePayload(
    val ref: String = "",
    val trackId: String = "",
    val title: String = "",
    val positionMs: Long = 0L,
    val index: Int = 0,
    val recursive: Boolean = false,
)

data class FolderDetailPayload(
    val folder: FolderNodePayload,
    val breadcrumbs: List<FolderBreadcrumbPayload> = emptyList(),
    val children: List<FolderNodePayload> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val listId: String = "",
    val listening: FolderListeningPayload = FolderListeningPayload(),
    val randomExcluded: Boolean = false,
    val inheritedFrom: FolderBreadcrumbPayload? = null,
    val resume: FolderResumePayload? = null,
    val playbackId: String = "",
    val about: ListAbout? = null,
    val preview: Boolean = false,
) {
    val durationMs = tracks.sumOf { it.durationMs }

    fun indexFor(saved: FolderResumePayload?): Int = when {
        saved == null -> if (tracks.isEmpty()) -1 else 0
        saved.trackId.isBlank() -> -1
        else -> tracks.indexOfFirst { it.id == saved.trackId }
    }
}

data class HandoffRefItem(
    val id: Long = 0L,
    val online: String = "",
    val title: String = "",
    val artist: String = "",
)

data class HandoffPayload(
    val targetType: String,
    val targetId: String,
    val trackIds: List<Long> = emptyList(),
    val items: List<HandoffRefItem> = emptyList(),
    val index: Int = 0,
    val positionMs: Long = 0L,
    val mode: String = "order",
    val listName: String? = null,
    val playlistId: String? = null,
    val sessionMs: Long = 0L,
    val drift: Boolean? = null,
)

/** 携带 HTTP 状态码的接口异常，供上层区分 404 等客户端错误与 5xx/断网重试场景。 */
class HttpStatusException(val statusCode: Int, message: String) : IllegalStateException(message)

data class CommentsPagePayload(
    val on: Boolean = true,
    val matched: String = "",
    val by: String = "",
    val song: String = "",
    val total: Long = 0L,
    val more: Boolean = false,
    val nextOffset: Int = 0,
    val items: List<CommentItem> = emptyList(),
)

/** 对应服务端 `GET /api/tech` 返回的真实音质与来源信息（1:1 对齐 `web/src/components/Quality.tsx`）。 */
data class SongTech(
    val format: String = "",
    val kbps: Int = 0,
    val sampleRate: Int = 0,
    val bits: Int = 0,
    val tier: String = "",       // hires | lossless | high | standard | ""
    val label: String = "",      // "FLAC 24bit 96kHz", "MP3 320k"
    val known: Boolean = false,
    val from: String = "",       // 转码前原文件标签
    val origin: String = "",     // 曲库存放处：folder | feiniu | server
    val originName: String = "", // 曲库存放名称
    val brand: String = "",      // 服务器软件品牌：navidrome / jellyfin / emby...
    val upstream: String = "",   // Subsonic 上游来源分类：qq / qishui / netease...
    val source: String = "",     // 在线歌实际代放音源
) {
    /** 窄屏简写标签（对齐 `Quality.tsx:19`）：FLAC 24bit 96kHz → FLAC 24/96。 */
    fun shortLabel(): String {
        if ((tier == "hires" || tier == "lossless") && bits > 0 && sampleRate > 0 && format.isNotBlank()) {
            val khz = if (sampleRate % 1000 == 0) {
                (sampleRate / 1000).toString()
            } else {
                String.format(java.util.Locale.US, "%.1f", sampleRate / 1000.0).trimEnd('0').trimEnd('.')
            }
            return "${format.uppercase()} $bits/$khz"
        }
        return label
    }
}

/** 对应服务端 `GET /api/devices/{id}/control` 返回的音箱控制状态（音量、播放方式、队列总数）。 */
data class SpeakerControlState(
    val state: String = "idle", // playing | paused | idle
    val volume: Int? = null,    // 0..100
    val mode: String = "",      // order | loop | one | shuffle
    val queueCount: Int = 0,
    val queueListName: String = "",
)

/** 对应服务端 `GET /api/devices/{id}/handoff` 返回的音箱实时接力快照。 */
data class SpeakerHandoffSnapshot(
    val runId: Long,
    val items: List<HandoffRefItem>,
    val tracks: List<Track>,
    val index: Int,
    val positionMs: Long,
    val mode: String,
    val listName: String?,
    val drift: Boolean,
    val playlistId: String?,
    val sessionMs: Long,
)

/** 有 MV 的歌，曲库编号。 */
data class MvList(
    val etag: String,
    val tracks: Set<Long>,
    val rev: String = "",
    val anyVideo: Boolean = tracks.isNotEmpty(),
    val adminSupported: Boolean? = null,
)

/** 按文件名搜索扫到的视频池结果（管理员）。 */
data class MvPoolResult(
    val items: List<MvItem>,
    val total: Int,
    val supported: Boolean = true,
)

/**
 * 对接主端口 18561 的 `/api/client/v1` 通用客户端通道：
 * 局域网明文 HTTP 与公网 HTTPS 反代共用同一套接口路径与 Bearer Token 鉴权。
 */
class ClientApiService(
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
) : PingProbe {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun ping(baseUrl: String, timeoutMs: Long): PingResult = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        val client = baseClient.newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/client/v1/ping")
            .get()
            .build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
                if (!resp.isSuccessful) return@use PingResult(reachable = false, latencyMs = elapsedMs)
                parsePingJson(resp.body?.string().orEmpty(), elapsedMs)
            }
        }.getOrElse {
            PingResult(reachable = false)
        }
    }

    suspend fun loginWithPassword(
        baseUrl: String,
        password: String,
        deviceName: String,
        osVersion: String = "Android",
        appVersion: String = BuildConfig.VERSION_NAME,
        username: String? = null,
    ): AuthResult = withContext(Dispatchers.IO) {
        runCatching {
            val payloadObj = JSONObject()
                .put("password", password)
                .put("device_name", deviceName.take(40))
                .put("platform", "phone")
                .put("os_version", osVersion.take(64))
                .put("app_version", appVersion.take(64))
            val trimmedUser = username?.trim().orEmpty()
            if (trimmedUser.isNotEmpty()) {
                payloadObj.put("username", trimmedUser)
            }
            val payload = payloadObj.toString()
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/client/v1/auth")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use AuthResult(
                        ok = false,
                        error = extractErrorMessage(body, "密码鉴权失败：HTTP ${resp.code}"),
                    )
                }
                parseAuthResponseJson(body)
            }
        }.getOrElse { err ->
            AuthResult(ok = false, error = connectErrorText(err))
        }
    }

    /**
     * 登录前先确认对面是什么：能不能连、是不是 TrackFerry、有没有设过管理密码。
     * 依次尝试 [ServerAddress.candidates]，都不行时返回第一个有内容的原因。
     */
    suspend fun checkServer(input: String, timeoutMs: Long = 4_000L): ServerCheck = withContext(Dispatchers.IO) {
        val candidates = ServerAddress.candidates(input)
        if (candidates.isEmpty()) return@withContext ServerCheck.Failed("地址格式不对，例如 192.168.1.10:18561")
        val client = baseClient.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        var answered: String? = null
        var unreachable: String? = null
        for (base in candidates) {
            val result = runCatching {
                val session = client.newCall(Request.Builder().url("$base/api/session").get().build()).execute().use { resp ->
                    runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()?.takeIf { resp.isSuccessful && it.has("setup_required") }
                }
                if (session == null) {
                    answered = answered ?: "这个地址不是 TrackFerry"
                    return@runCatching null
                }
                val ping = client.newCall(Request.Builder().url("$base/api/client/v1/ping").get().build()).execute().use { resp ->
                    runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()?.takeIf { resp.isSuccessful && it.optString("server_id").isNotBlank() }
                }
                if (ping == null) {
                    answered = "服务端版本太旧，不支持手机客户端，请先更新服务端"
                    return@runCatching null
                }
                val caps = ping.optJSONObject("capabilities")
                ServerCheck.Ready(
                    baseUrl = base,
                    serverId = ping.optString("server_id"),
                    name = ping.optString("name").ifBlank { "TrackFerry" },
                    version = ping.optString("version"),
                    setupRequired = session.optBoolean("setup_required"),
                    packaged = session.optBoolean("packaged"),
                    setupCode = session.optString("setup_code"),
                    multiUser = session.optBoolean("multi_user") || ping.optBoolean("multi_user"),
                    supportsUsers = caps?.optBoolean("users", false) ?: false,
                )
            }.getOrElse { err ->
                unreachable = unreachable ?: connectErrorText(err)
                null
            }
            if (result != null) return@withContext result
        }
        ServerCheck.Failed(answered ?: unreachable ?: "连不上服务端")
    }

    /** 给全新的服务端设置管理密码。成功返回 null，失败返回原因。 */
    suspend fun setupPassword(baseUrl: String, setupCode: String, password: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().put("setup_code", setupCode.trim()).put("password", password).toString()
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/setup")
                .header("X-Requested-With", "trackferry")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) null else extractErrorMessage(resp.body?.string().orEmpty(), "设置失败：HTTP ${resp.code}")
            }
        }.getOrElse { connectErrorText(it) }
    }

    private fun connectErrorText(err: Throwable): String = when (err) {
        is javax.net.ssl.SSLException -> "HTTPS 证书有问题，连不上"
        is java.net.UnknownHostException -> "找不到这个地址，检查有没有写错"
        is java.io.IOException -> "连不上服务端，检查地址、端口，以及手机和它是否在同一个网络"
        else -> err.message ?: "连不上服务端"
    }

    suspend fun startPairing(
        baseUrl: String,
        deviceName: String,
        osVersion: String = "Android",
        appVersion: String = BuildConfig.VERSION_NAME,
    ): PairingSession = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("device_name", deviceName.take(40))
                .put("platform", "phone")
                .put("os_version", osVersion.take(64))
                .put("app_version", appVersion.take(64))
                .toString()
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/client/v1/pair")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use PairingSession(
                        status = "error",
                        error = extractErrorMessage(body, "发起配对失败：HTTP ${resp.code}"),
                    )
                }
                parsePairingJson(body)
            }
        }.getOrElse { err ->
            PairingSession(status = "error", error = err.message ?: "无法连接服务端")
        }
    }

    suspend fun pollPairing(
        baseUrl: String,
        pairId: String,
    ): PairingSession = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/client/v1/pair/${encodePath(pairId)}")
                .get()
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use PairingSession(
                        pairId = pairId,
                        status = if (resp.code == 404) "expired" else "error",
                        error = extractErrorMessage(body, "查询配对状态失败：HTTP ${resp.code}"),
                    )
                }
                parsePairingJson(body)
            }
        }.getOrElse { err ->
            PairingSession(pairId = pairId, status = "error", error = err.message ?: "网络异常")
        }
    }

    /** 哪些歌有 MV。和 [etag] 一样时给 null；旧服务端没有这个接口，当成都没有。 */
    suspend fun mvList(baseUrl: String, token: String, etag: String): Result<MvList?> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/mv", token)
                .apply { if (etag.isNotBlank()) header("If-None-Match", etag) }
                .get().build()
            baseClient.newCall(req).execute().use { resp ->
                when {
                    resp.code == 304 -> null
                    resp.code == 404 -> MvList("", emptySet(), rev = "0", anyVideo = false, adminSupported = false)
                    !resp.isSuccessful -> error("读取 MV 清单失败：HTTP ${resp.code}")
                    else -> parseMvListJson(resp.body?.string().orEmpty(), resp.header("ETag").orEmpty())
                }
            }
        }
    }

    /** 一首歌的 MV，第一个是默认的；没有就是空的。 */
    suspend fun mvOf(baseUrl: String, token: String, track: Long): Result<List<MvItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/mv/$track", token).get().build()
            val resp = try {
                baseClient.newCall(req).execute()
            } catch (_: java.io.IOException) {
                error("连不上 TrackFerry，请检查网络后重试。")
            }
            resp.use {
                val body = resp.body?.string().orEmpty()
                when {
                    resp.code == 404 -> emptyList()
                    !resp.isSuccessful -> error(extractErrorMessage(body, "读取 MV 失败：HTTP ${resp.code}"))
                    else -> parseMvItemsJson(body)
                }
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    /** 按文件名找扫到的视频（管理员）。404 表示旧服务端没有管理接口。 */
    suspend fun mvPool(baseUrl: String, token: String, query: String = ""): Result<MvPoolResult> = withContext(Dispatchers.IO) {
        runCatching {
            val suffix = if (query.isBlank()) "" else "?q=${encodeQuery(query)}"
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/mv/pool$suffix", token).get().build()
            val resp = try {
                baseClient.newCall(req).execute()
            } catch (_: java.io.IOException) {
                error("连不上 TrackFerry，请检查网络后重试。")
            }
            resp.use {
                val body = resp.body?.string().orEmpty()
                when {
                    resp.code == 404 -> MvPoolResult(emptyList(), 0, supported = false)
                    !resp.isSuccessful -> error(extractErrorMessage(body, "读取视频列表失败：HTTP ${resp.code}"))
                    else -> parseMvPoolJson(body)
                }
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    /** 指定、取消或恢复一首歌的 MV（管理员）。[video] 为视频编号；0 表示不要 MV，null 表示恢复自动。 */
    suspend fun setMv(baseUrl: String, token: String, track: Long, video: Long?): Result<List<MvItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().put("video", video ?: JSONObject.NULL).toString()
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/mv/$track", token)
                .put(payload.toRequestBody(jsonMediaType))
                .build()
            val resp = try {
                baseClient.newCall(req).execute()
            } catch (_: java.io.IOException) {
                error("连不上 TrackFerry，请检查网络后重试。")
            }
            resp.use {
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "保存 MV 失败：HTTP ${resp.code}"))
                parseMvItemsJson(body)
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    /** 视频地址。登录放在请求头里，不写进地址。 */
    fun mvStreamUrl(baseUrl: String, track: Long, video: Long): String =
        "${baseUrl.trimEnd('/')}/api/client/v1/mv/$track/stream?v=$video"

    /** 查询当前设备所属用户与权限能力（`GET /api/client/v1/me`）。 */
    suspend fun fetchMe(baseUrl: String, token: String, known: Boolean = false, expectedServer: String = ""): Result<com.trackferry.nativeapp.model.ClientMeInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/me", token)
                .header("X-TrackFerry-Experience", "1")
                .get().build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "获取账号信息失败：HTTP ${resp.code}"))
                val root = JSONObject(body)
                val userObj = root.getJSONObject("user")
                val canObj = root.getJSONObject("can")
                val role = userObj.getString("role")
                val isAdmin = role.equals("admin", ignoreCase = true)
                val server = root.optString("server_id", "")
                val confirmed = userObj.optLong("id") > 0L && role in listOf("admin", "member") &&
                    userObj.optString("name").isNotBlank() && canObj.opt("settings") is Boolean &&
                    (!root.has("experience") || server.isNotBlank()) &&
                    (server.isBlank() || expectedServer.isBlank() || expectedServer == server)
                check(confirmed) { "暂时无法确认播放权限" }
                val experience = TfCoreBridge.clientPolicy("experience") {
                    put("confirmed", confirmed)
                    put("known", known)
                    put("present", root.has("experience"))
                    put("value", root.opt("experience"))
                } as? JSONObject ?: if (!known && !root.has("experience")) JSONObject().put("mode", "legacy").put("can_change_mode", false)
                else error("暂时无法确认播放权限")
                val mode = experience.getString("mode")
                check(mode != "unconfirmed") { "暂时无法确认播放权限" }
                val alarmRaw = canObj.opt("alarm_devices")
                var allAlarms = false
                val alarmSet = mutableSetOf<String>()
                when (alarmRaw) {
                    is String -> allAlarms = isAdmin && alarmRaw == "*"
                    is org.json.JSONArray -> {
                        allAlarms = false
                        for (i in 0 until alarmRaw.length()) {
                            val id = alarmRaw.optString(i)
                            if (id.isNotBlank()) alarmSet.add(id)
                        }
                    }
                }
                val netObj = root.optJSONObject("network")
                com.trackferry.nativeapp.model.ClientMeInfo(
                    userId = userObj.optLong("id"),
                    username = userObj.optString("username"),
                    displayName = userObj.optString("name").ifBlank { "身份待确认" },
                    role = role,
                    canSettings = mode != "local_player" && isAdmin && canObj.optBoolean("settings"),
                    allAlarmDevices = mode != "local_player" && allAlarms,
                    alarmDevices = if (mode == "local_player") emptySet() else alarmSet,
                    manageLists = canObj.optString("manage_lists", "none"),
                    experienceMode = mode,
                    canChangeMode = experience.getBoolean("can_change_mode"),
                    serverId = server.ifBlank { expectedServer },
                    networkHomeUrl = netObj?.optString("home_url", "").orEmpty().trim().trimEnd('/'),
                    networkAwayUrl = netObj?.optString("away_url", "").orEmpty().trim().trimEnd('/'),
                    networkAwayRemoved = netObj.removedAwayUrls(),
                    networkCanTranscode = netObj?.optBoolean("can_transcode", true) ?: true,
                )
            }
        }
    }

    /** 向服务端回报本机已收到并保存的在外地址，供设置完成页实时更新状态。 */
    suspend fun ackNetworkSync(baseUrl: String, token: String, awayUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().put("away_url", awayUrl.trim().trimEnd('/')).toString()
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/network/ack", token)
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("回报同步状态失败：HTTP ${resp.code}")
            }
        }
    }

    suspend fun setExperience(baseUrl: String, token: String, mode: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(mode == "home_control" || mode == "local_player")
            val request = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/me/experience", token)
                .put(JSONObject().put("mode", mode).toString().toRequestBody(jsonMediaType)).build()
            baseClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) error(extractErrorMessage(raw, "无法保存使用模式"))
                check(JSONObject(raw).getJSONObject("experience").getString("mode") == mode) { "暂时无法确认播放权限" }
            }
        }
    }

    suspend fun logout(baseUrl: String, token: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/logout", token)
                .post("{}".toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error(extractErrorMessage(resp.body?.string().orEmpty(), "注销失败：HTTP ${resp.code}"))
                true
            }
        }
    }

    suspend fun requestPairCode(baseUrl: String, deviceName: String): Result<PairCodeResponse> {
        val session = startPairing(baseUrl, deviceName)
        return if (session.error == null && session.code.isNotBlank()) {
            val sec = ((session.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(30)
            Result.success(PairCodeResponse(code = session.code, expiresInSec = sec))
        } else {
            Result.failure(IllegalStateException(session.error ?: "配对请求失败"))
        }
    }

    suspend fun authWithPassword(
        baseUrl: String,
        password: String,
        deviceName: String,
    ): Result<AuthTokenResponse> {
        val auth = loginWithPassword(baseUrl, password, deviceName)
        return if (auth.ok && auth.token.isNotBlank()) {
            Result.success(
                AuthTokenResponse(
                    token = auth.token,
                    serverId = auth.serverId,
                    serverName = auth.serverName.ifBlank { "TrackFerry" },
                )
            )
        } else {
            Result.failure(IllegalStateException(auth.error ?: "密码鉴权失败"))
        }
    }

    suspend fun syncLibrary(
        baseUrl: String,
        token: String,
        since: Long = 0L,
        limit: Int = 200,
        cursor: Long = 0L,
        qualityKey: String = "original",
        catalogTag: String = "",
    ): Result<LibrarySyncPayload> = syncLibraryRaw(baseUrl, token, since, limit, cursor, catalogTag)
        .mapCatching { body -> parseLibrarySyncJson(body, baseUrl, token, qualityKey) }

    internal suspend fun syncLibraryRaw(
        baseUrl: String, token: String, since: Long, limit: Int, cursor: Long, catalogTag: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${baseUrl.trimEnd('/')}/api/client/v1/library/sync?since=$since&limit=$limit&cursor=$cursor&catalog=${encodeQuery(catalogTag)}"
            val req = authorizedBuilder(url, token).get().build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "同步曲库失败：HTTP ${resp.code}"))
                body
            }
        }
    }

    suspend fun search(
        baseUrl: String,
        token: String,
        query: String,
        scope: String = "all",
        qualityKey: String = "original",
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${baseUrl.trimEnd('/')}/api/client/v1/search?q=${encodeQuery(query)}&scope=${encodeQuery(scope)}"
            val req = authorizedBuilder(url, token).get().build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "搜索失败：HTTP ${resp.code}"))
                parseSearchJson(body, baseUrl, token, qualityKey)
            }
        }
    }

    suspend fun getLyrics(
        baseUrl: String,
        token: String,
        trackId: Long? = null,
        onlineKey: String? = null,
    ): Result<LyricsPayload> = withContext(Dispatchers.IO) {
        runCatching {
            val queryPart = when {
                trackId != null -> "track=$trackId"
                !onlineKey.isNullOrBlank() -> "online=${encodeQuery(onlineKey)}"
                else -> error("缺少 track 或 online 参数")
            }
            val url = "${baseUrl.trimEnd('/')}/api/client/v1/lyrics?$queryPart"
            val req = authorizedBuilder(url, token).get().build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "获取歌词失败：HTTP ${resp.code}"))
                parseLyricsJson(body)
            }
        }
    }

    suspend fun updateLyricOffset(
        baseUrl: String,
        token: String,
        trackId: Long,
        offsetMs: Long,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val clamped = offsetMs.coerceIn(-60_000L, 60_000L)
            val payload = JSONObject()
                .put("track_id", trackId)
                .put("offset_ms", clamped)
                .toString()
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/lyrics/offset", token)
                .put(payload.toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error(extractErrorMessage(resp.body?.string().orEmpty(), "保存歌词偏移失败：HTTP ${resp.code}"))
                true
            }
        }
    }

    /** 收藏里的一首：[places] 是它收藏在哪几处的名字，[state] 是 library、online 或 missing，[linked] 表示对上了曲库里的歌。 */
    data class FavoriteRow(
        val track: Track,
        val state: String,
        val places: List<String>,
        val byName: Boolean,
        val why: String,
        val linked: Boolean,
        val ref: String = "",
    )

    /** [rows] 和 [tracks] 一一对应；旧服务端没有这些信息时是空的。[sources] 是（标识，名字）。 */
    data class FavoritePage(
        val tracks: List<Track>,
        val total: Int,
        val rows: List<FavoriteRow> = emptyList(),
        val sources: List<Pair<String, String>> = emptyList(),
        val unavailable: List<String> = emptyList(),
        val about: ListAbout? = null,
        val next: Int = tracks.size,
    ) {
        /** 有几个来源，或有不在曲库里的歌时，每行写明来源和状态（规则同网页收藏页）。 */
        val mixed: Boolean = rows.isNotEmpty() && (sources.size > 1 || rows.any { !it.linked })
    }

    suspend fun getFavorites(
        baseUrl: String,
        token: String,
        from: Int = 0,
        limit: Int = 200,
        source: String? = null,
        qualityKey: String = "original",
    ): Result<FavoritePage> = withContext(Dispatchers.IO) {
        runCatching {
            val sb = StringBuilder("${baseUrl.trimEnd('/')}/api/client/v1/favorites?from=$from&limit=$limit")
            if (!source.isNullOrBlank()) sb.append("&source=").append(encodeQuery(source))
            val req = authorizedBuilder(sb.toString(), token).get().build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "获取收藏失败：HTTP ${resp.code}"))
                parseFavoritePage(body, baseUrl, token, qualityKey, from)
            }
        }
    }

    internal suspend fun favoriteState(baseUrl: String, token: String, trackId: String): FavoriteState =
        withContext(Dispatchers.IO) {
            val path = trackId.toLongOrNull()?.let { "tracks/$it/favorite" }
                ?: "online/favorite?key=${encodeQuery(trackId.removePrefix("online:"))}"
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/library/$path", token).get().build()
            baseClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(text, "无法读取收藏位置，请刷新后重试"))
                val root = JSONObject(text)
                val locations = root.optJSONArray("locations") ?: JSONArray()
                FavoriteState(root.getBoolean("favorite"), List(locations.length()) { i ->
                    val location = locations.getJSONObject(i)
                    val id = location.getString("id")
                    check(id.isNotBlank()) { "无法确认收藏位置" }
                    id to location.optString("name").ifBlank { id }
                })
            }
        }

    private fun checkFavoriteWrite(text: String, enabled: Boolean, targets: List<String>): FavoriteWrite {
        val response = JSONObject(text)
        val favorite = response.opt("favorite") as? Boolean ?: error("服务器未确认收藏状态")
        val results = if (response.has("targets")) WriteResults.parse(response, targets) else {
            check(targets.isEmpty() && favorite == enabled) { "服务器未确认收藏状态" }
            WriteResults(emptyList())
        }
        // 只移除一个位置时，别处仍可能收藏着这首歌。
        return FavoriteWrite(favorite, results)
    }

    internal suspend fun addFavorite(
        baseUrl: String,
        token: String,
        trackId: Long? = null,
        onlineKey: String? = null,
        title: String? = null,
        artist: String? = null,
        targets: List<String> = emptyList(),
    ): Result<FavoriteWrite> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                if (targets.isNotEmpty()) put("targets", JSONArray(targets))
                if (trackId != null) put("track_id", trackId)
                if (!onlineKey.isNullOrBlank()) put("online", onlineKey)
                if (!title.isNullOrBlank()) put("title", title)
                if (!artist.isNullOrBlank()) put("artist", artist)
            }.toString()
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/favorites", token)
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error(extractErrorMessage(resp.body?.string().orEmpty(), "添加收藏失败：HTTP ${resp.code}"))
                checkFavoriteWrite(resp.body?.string().orEmpty(), true, targets)
            }
        }
    }

    internal suspend fun removeFavorite(
        baseUrl: String,
        token: String,
        trackId: Long? = null,
        onlineKey: String? = null,
        targets: List<String> = emptyList(),
    ): Result<FavoriteWrite> = withContext(Dispatchers.IO) {
        runCatching {
            val queryPart = when {
                trackId != null -> "track_id=$trackId"
                !onlineKey.isNullOrBlank() -> "online=${encodeQuery(onlineKey)}"
                else -> error("缺少 track_id 或 online 参数")
            }
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/favorites?$queryPart", token)
                .delete(if (targets.isEmpty()) null else JSONObject().put("targets", JSONArray(targets))
                    .toString().toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error(extractErrorMessage(resp.body?.string().orEmpty(), "取消收藏失败：HTTP ${resp.code}"))
                checkFavoriteWrite(resp.body?.string().orEmpty(), false, targets)
            }
        }
    }

    suspend fun getPlaylists(baseUrl: String, token: String): Result<List<Playlist>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/playlists", token)
                .get()
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "获取歌单列表失败：HTTP ${resp.code}"))
                parsePlaylistsJson(body)
            }
        }
    }

    suspend fun getPlaylistDetail(baseUrl: String, token: String, playlistId: String): Result<PlaylistDetailPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = authorizedBuilder(
                    "${baseUrl.trimEnd('/')}/api/client/v1/playlists/${encodePath(playlistId)}",
                    token,
                ).get().build()
                baseClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error(extractErrorMessage(body, "获取歌单详情失败：HTTP ${resp.code}"))
                    parsePlaylistDetailJson(body, playlistId)
                }
            }
        }

    suspend fun reportPlaylistProgress(
        baseUrl: String,
        token: String,
        playlistId: String,
        trackId: Long?,
        onlineKey: String?,
        positionMs: Long,
        finished: Boolean = false,
        sessionMs: Long = System.currentTimeMillis(),
        sampledMs: Long = System.currentTimeMillis(),
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = TfCoreBridge.clientPolicy("playlist_progress") {
                put("id", trackId?.toString() ?: onlineKey.orEmpty())
                put("position_ms", positionMs.coerceAtLeast(0L))
                put("finished", finished)
                put("session_ms", sessionMs.coerceAtLeast(1L))
                put("sampled_ms", sampledMs.coerceAtLeast(1L))
            }?.toString() ?: error("无法生成歌单进度")
            val req = authorizedBuilder(
                "${baseUrl.trimEnd('/')}/api/client/v1/playlists/${encodePath(playlistId)}/progress",
                token,
            ).put(payload.toRequestBody(jsonMediaType)).build()
            baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error(extractErrorMessage(resp.body?.string().orEmpty(), "上报歌单进度失败：HTTP ${resp.code}"))
                true
            }
        }
    }

    // 调用方已切到 IO。等待响应头和读响应体期间都必须能从取消线程关闭连接。
    private suspend fun <T> readDirectory(request: Request, read: (okhttp3.Response) -> T): T =
        suspendCancellableCoroutine { pending ->
            val call = baseClient.newCall(request)
            pending.invokeOnCancellation { call.cancel() }
            pending.resumeWith(runCatching { call.execute().use(read) })
        }

    suspend fun getFoldersTree(baseUrl: String, token: String, summary: Boolean = false): Result<FolderTreePayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = authorizedBuilder(
                    "${baseUrl.trimEnd('/')}/api/client/v1/folders/tree" + if (summary) "?summary=1" else "",
                    token,
                ).get().build()
                readDirectory(req) { resp ->
                    if (!resp.isSuccessful) throw parseAdminApiException(resp.code, resp.body?.string().orEmpty())
                    checkNotNull(resp.body).charStream().libraryJson { readFolderTree(it, baseUrl) }
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    suspend fun getFolderDetail(
        baseUrl: String,
        token: String,
        folderId: String,
        childSort: String = "name",
        sort: String = "",
        qualityKey: String = "original",
        recursive: Boolean? = null,
        onPreview: ((FolderDetailPayload) -> Unit)? = null,
    ): Result<FolderDetailPayload> = withContext(Dispatchers.IO) {
        runCatching {
            val target = folderId.ifBlank { "root" }
            val query = buildString {
                if (childSort.isNotBlank()) append("child_sort=").append(encodeQuery(childSort))
                if (recursive != null) {
                    if (isNotEmpty()) append('&')
                    append(if (recursive) "only=recursive" else "only=direct")
                }
                if (sort.isNotBlank()) {
                    if (isNotEmpty()) append('&')
                    append("sort=").append(encodeQuery(sort))
                }
            }
            val url = "${baseUrl.trimEnd('/')}/api/client/v1/folders/${encodePath(target)}" +
                if (query.isNotEmpty()) "?$query" else ""
            val req = authorizedBuilder(url, token).get().build()
            readDirectory(req) { resp ->
                if (!resp.isSuccessful) throw parseAdminApiException(resp.code, resp.body?.string().orEmpty())
                checkNotNull(resp.body).charStream().libraryJson {
                    readFolder(it, baseUrl, token, qualityKey, recursive, onPreview)
                }
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun setListListening(
        baseUrl: String,
        token: String,
        listId: String,
        listening: FolderListeningPayload,
    ): Result<FolderListeningPayload> = withContext(Dispatchers.IO) {
        runCatching {
            val bodyJson = JSONObject()
                .put("ordered", listening.ordered)
                .put("remember", listening.remember)
                .put("by_title", listening.byTitle)
                .toString()
            val req = authorizedBuilder(
                "${baseUrl.trimEnd('/')}/api/client/v1/lists/${encodePath(listId)}/listening",
                token,
            ).put(bodyJson.toRequestBody(jsonMediaType)).build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "更新顺序与进度失败：HTTP ${resp.code}"))
                val obj = JSONObject(body)
                FolderListeningPayload(
                    ordered = obj.optBoolean("ordered", listening.ordered),
                    remember = obj.optBoolean("remember", listening.remember),
                    byTitle = obj.optBoolean("by_title", listening.byTitle),
                )
            }
        }
    }

    suspend fun setListRandomExclusion(
        baseUrl: String,
        token: String,
        listId: String,
        exclude: Boolean,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val bodyJson = JSONObject().put("exclude", exclude).toString()
            val req = authorizedBuilder(
                "${baseUrl.trimEnd('/')}/api/client/v1/lists/${encodePath(listId)}/random-exclusion",
                token,
            ).put(bodyJson.toRequestBody(jsonMediaType)).build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "更新随机排除失败：HTTP ${resp.code}"))
                JSONObject(body).optBoolean("random_excluded", exclude)
            }
        }
    }

    internal fun parseFolderNodeJson(obj: JSONObject, baseUrl: String): FolderNodePayload {
        val coverRaw = obj.optString("cover").trim()
        val coverUrl = if (coverRaw.isNotEmpty() && baseUrl.isNotBlank()) coverUrl(baseUrl, coverRaw) else null
        val previewsArr = obj.optJSONArray("preview_covers")
        val previews = buildList<String> {
            if (previewsArr != null && baseUrl.isNotBlank()) {
                for (i in 0 until previewsArr.length()) {
                    val c = previewsArr.optString(i).trim()
                    if (c.isNotEmpty()) add(coverUrl(baseUrl, c))
                }
            }
        }
        return FolderNodePayload(
            id = obj.optString("id"),
            parentId = obj.optString("parent_id"),
            name = obj.optString("name"),
            source = obj.optString("source"),
            sourceName = obj.optString("source_name"),
            relPath = obj.optString("rel_path"),
            coverUrl = coverUrl,
            previewCoverUrls = previews,
            directTracks = obj.optInt("direct_tracks", 0),
            totalTracks = obj.optInt("total_tracks", 0),
            childCount = obj.optInt("child_count", 0),
            addedMs = obj.optLong("added_ms", 0L),
            randomExcluded = obj.optBoolean("random_excluded", false),
            inheritedExcluded = obj.optBoolean("inherited_excluded", false),
        )
    }

    internal fun readFolderTree(input: JsonReader, baseUrl: String): FolderTreePayload {
        val nodes = ArrayList<FolderNodePayload>()
        val obj = input.fields { key, _ ->
            if (key != "nodes") false else {
                nodes.clear()
                input.rows { nodes.add(parseFolderNodeJson(it, baseUrl)) }
                true
            }
        }
        check(obj.has("available")) { "目录树数据不完整" }
        val missingArr = obj.optJSONArray("missing_sources")
        val missing = buildList {
            if (missingArr != null) {
                for (i in 0 until missingArr.length()) {
                    val s = missingArr.optString(i).trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }
        return FolderTreePayload(
            enabled = obj.optBoolean("enabled", true),
            available = obj.optBoolean("available", false),
            rootId = obj.optString("root_id"),
            multiSource = obj.optBoolean("multi_source", false),
            nodes = nodes,
            missingSources = missing,
        )
    }

    internal fun readFolder(
        input: JsonReader, baseUrl: String, token: String, qualityKey: String,
        recursive: Boolean?, onPreview: ((FolderDetailPayload) -> Unit)?,
    ): FolderDetailPayload {
        val tracks = ArrayList<Track>()
        val children = ArrayList<FolderNodePayload>()
        val obj = input.fields { key, header ->
            when (key) {
                "children" -> {
                    children.clear()
                    input.rows { children.add(parseFolderNodeJson(it, baseUrl)) }
                }
                "tracks" -> {
                    tracks.clear()
                    val folder = header.optJSONObject("folder")
                    val count = folder?.optInt("direct_tracks") ?: 0
                    input.rows {
                        tracks.add(parseTrackObject(it, baseUrl, token, qualityKey))
                        // 服务端按键名排序，tracks 在最后。其他字段顺序也能读完，只不提前展示。
                        if (tracks.size == 64 && count > 512 && folder?.isNull("id") == false && recursive == null && onPreview != null) {
                            onPreview(folderDetail(header, baseUrl, children.toList(), tracks.toList()).copy(preview = true))
                        }
                    }
                }
                else -> return@fields false
            }
            true
        }
        val node = obj.optJSONObject("folder")
        val expected = node?.optInt("direct_tracks", -1) ?: -1
        // 递归播放去重后可能少于各子目录之和。
        check(node != null && !node.isNull("id") && node.optString("id").isNotBlank() &&
            (recursive == true || expected < 0 || expected == tracks.size)) { "文件夹数据不完整" }
        return folderDetail(obj, baseUrl, children, tracks)
    }

    private fun folderDetail(
        obj: JSONObject, baseUrl: String, children: List<FolderNodePayload>, tracks: List<Track>,
    ): FolderDetailPayload {
        val folder = parseFolderNodeJson(obj.getJSONObject("folder"), baseUrl)
        val bcArr = obj.optJSONArray("breadcrumbs")
        val breadcrumbs = buildList {
            if (bcArr != null) {
                for (i in 0 until bcArr.length()) {
                    val b = bcArr.optJSONObject(i) ?: continue
                    add(FolderBreadcrumbPayload(b.optString("id"), b.optString("name")))
                }
            }
        }
        val listenObj = obj.optJSONObject("listening")
        val listening = FolderListeningPayload(
            ordered = listenObj?.optBoolean("ordered", false) ?: false,
            remember = listenObj?.optBoolean("remember", false) ?: false,
            byTitle = listenObj?.optBoolean("by_title", false) ?: false,
        )
        val inheritedObj = obj.optJSONObject("inherited_random_excluded_from")
        val inherited = inheritedObj?.let {
            FolderBreadcrumbPayload(it.optString("id"), it.optString("name"))
        }?.takeIf { it.id.isNotBlank() }
        val resumeObj = obj.optJSONObject("resume")
        val resume = resumeObj?.let {
            FolderResumePayload(
                ref = it.optString("ref"),
                trackId = it.opt("track_id")?.toString()?.takeIf { v -> v != "0" && v != "null" }.orEmpty(),
                title = it.optString("title"),
                positionMs = it.optLong("position_ms", 0L),
                index = it.optInt("index", 0),
                recursive = it.optBoolean("recursive"),
            )
        }?.takeIf { it.title.isNotBlank() || it.trackId.isNotBlank() }
        return FolderDetailPayload(
            folder = folder,
            breadcrumbs = breadcrumbs,
            children = children,
            tracks = tracks,
            listId = obj.optString("list_id").ifBlank { "libfolder:${folder.id}" },
            playbackId = obj.optString("playback_id"),
            listening = listening,
            randomExcluded = obj.optBoolean("random_excluded", false),
            inheritedFrom = inherited,
            resume = resume,
            about = ListAbout.from(obj),
        )
    }

    suspend fun getCharts(
        baseUrl: String,
        token: String,
        platform: String? = null,
        chartKey: String? = null,
        qualityKey: String = "original",
    ): Result<List<ChartBoard>> = withContext(Dispatchers.IO) {
        runCatching {
            val path = buildString {
                append(baseUrl.trimEnd('/')).append("/api/client/v1/charts")
                if (!platform.isNullOrBlank()) {
                    append('/').append(encodePath(platform))
                    if (!chartKey.isNullOrBlank()) {
                        append('/').append(encodePath(chartKey))
                    }
                }
            }
            val req = authorizedBuilder(path, token).get().build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "获取榜单失败：HTTP ${resp.code}"))
                parseChartsJson(body, platform.orEmpty(), baseUrl, token, qualityKey)
            }
        }
    }

    suspend fun getCommentsPage(
        baseUrl: String,
        token: String,
        title: String = "",
        artist: String = "",
        onlineKey: String? = null,
        tab: String = "hot",
        offset: Int = 0,
    ): Result<CommentsPagePayload> = withContext(Dispatchers.IO) {
        runCatching {
            val sb = StringBuilder("${baseUrl.trimEnd('/')}/api/client/v1/comments?tab=${encodeQuery(tab)}&offset=$offset")
            if (title.isNotBlank()) sb.append("&title=").append(encodeQuery(title))
            if (artist.isNotBlank()) sb.append("&artist=").append(encodeQuery(artist))
            if (!onlineKey.isNullOrBlank()) sb.append("&online=").append(encodeQuery(onlineKey))
            val req = authorizedBuilder(sb.toString(), token).get().build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw HttpStatusException(resp.code, extractErrorMessage(body, "获取热评失败：HTTP ${resp.code}"))
                }
                parseCommentsPageJson(body)
            }
        }
    }

    suspend fun getComments(
        baseUrl: String,
        token: String,
        title: String = "",
        artist: String = "",
        onlineKey: String? = null,
        tab: String = "hot",
        offset: Int = 0,
    ): Result<List<CommentItem>> = getCommentsPage(baseUrl, token, title, artist, onlineKey, tab, offset).map {
        if (it.on) it.items else emptyList()
    }

    suspend fun getOutputs(baseUrl: String, token: String): Result<List<OutputTarget>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/outputs", token)
                .get()
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "获取输出设备失败：HTTP ${resp.code}"))
                parseOutputsJson(body)
            }
        }
    }

    suspend fun getSongTech(
        baseUrl: String,
        token: String,
        trackId: Long? = null,
        onlineKey: String? = null,
        kbps: Int? = null,
        codec: String? = null,
    ): Result<SongTech> = withContext(Dispatchers.IO) {
        runCatching {
            val query = when {
                trackId != null && trackId > 0L -> buildString {
                    append("track=").append(trackId)
                    if (kbps != null && kbps > 0) {
                        append("&kbps=").append(kbps)
                        if (codec == "aac") append("&codec=aac")
                    }
                }
                !onlineKey.isNullOrBlank() -> "online=${encodeQuery(onlineKey.removePrefix("online:"))}"
                else -> error("缺少 track 或 online 参数")
            }
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/tech?$query", token)
                .get()
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "读取音质失败：HTTP ${resp.code}"))
                parseSongTechJson(body)
            }
        }
    }

    suspend fun getSpeakerControlState(
        baseUrl: String,
        token: String,
        deviceId: String,
    ): Result<SpeakerControlState> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/devices/${encodePath(deviceId)}/control", token)
                .header("X-Requested-With", "trackferry")
                .get()
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "读取音箱状态失败：HTTP ${resp.code}"))
                parseSpeakerControlStateJson(body)
            }
        }
    }

    /** 向服务端请求本机单曲续接列表（1:1 对齐 `web/src/here.ts:385` `GET /api/here?source=random`）。 */
    suspend fun getHereRandomList(
        baseUrl: String,
        token: String,
        qualityKey: String = "original",
        libraryRandom: Boolean = false,
    ): Result<Pair<String, List<Track>>> = withContext(Dispatchers.IO) {
        runCatching {
            val source = if (libraryRandom) "library_random" else "random"
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/here?source=$source", token)
                .get()
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "读取续接列表失败：HTTP ${resp.code}"))
                val root = JSONObject(body)
                val listName = root.optString("list")
                val arr = root.optJSONArray("songs") ?: JSONArray()
                val songs = buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        add(parseTrackObject(obj, baseUrl, token, qualityKey))
                    }
                }
                listName to songs
            }
        }
    }

    /** 把在线歌曲加入转存到曲库队列（1:1 对齐 `POST /api/acquire/tasks`）。 */
    suspend fun enqueueAcquire(
        baseUrl: String,
        token: String,
        key: String,
        title: String,
        artist: String,
        album: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val songObj = JSONObject().apply {
                put("key", key.removePrefix("online:"))
                put("title", title)
                put("artist", artist)
                if (album.isNotBlank()) put("album", album)
            }
            val payload = JSONObject().put("songs", JSONArray().put(songObj)).toString()
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/acquire/tasks", token)
                .header("X-Requested-With", "trackferry")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "加入转存失败：HTTP ${resp.code}"))
                val root = runCatching { JSONObject(body) }.getOrNull()
                val firstStatus = root?.optJSONArray("tasks")?.optJSONObject(0)?.optString("status").orEmpty()
                if (firstStatus == "existed") "existed" else "queued"
            }
        }
    }

    suspend fun getSpeakerHandoffSnapshot(
        baseUrl: String,
        token: String,
        deviceId: String,
        qualityKey: String = "original",
    ): Result<SpeakerHandoffSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/devices/${encodePath(deviceId)}/handoff", token)
                .header("X-Requested-With", "trackferry")
                .get()
                .build()
            baseClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "读取音箱进度失败：HTTP ${resp.code}"))
                parseSpeakerHandoffSnapshotJson(body, baseUrl, token, qualityKey)
            }
        }
    }

    suspend fun pauseSpeakerHandoff(
        baseUrl: String,
        token: String,
        deviceId: String,
        runId: Long,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val bodyJson = JSONObject().put("run_id", runId).toString()
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/devices/${encodePath(deviceId)}/handoff/pause", token)
                .header("X-Requested-With", "trackferry")
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()
            baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error(extractErrorMessage(resp.body?.string().orEmpty(), "暂停源音箱失败：HTTP ${resp.code}"))
                true
            }
        }
    }

    /** 向小爱音箱推送并等待服务端确认音箱真正响起来（最长等 18s，对齐网页 `POST /api/devices/{id}/handoff`）。 */
    suspend fun speakerHandoffReceive(
        baseUrl: String,
        token: String,
        deviceId: String,
        payload: HandoffPayload,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val json = buildHandoffBodyJson(payload, includeTarget = false)
            val handoffClient = baseClient.newBuilder()
                .readTimeout(25, TimeUnit.SECONDS)
                .callTimeout(28, TimeUnit.SECONDS)
                .build()
            val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/devices/${encodePath(deviceId)}/handoff", token)
                .header("X-Requested-With", "trackferry")
                .post(json.toRequestBody(jsonMediaType))
                .build()
            handoffClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(extractErrorMessage(body, "音箱接力失败：HTTP ${resp.code}"))
                true
            }
        }
    }

    suspend fun handoff(baseUrl: String, token: String, payload: HandoffPayload): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = buildHandoffBodyJson(payload, includeTarget = true)
                val handoffClient = baseClient.newBuilder()
                    .readTimeout(30, TimeUnit.SECONDS)
                    .callTimeout(35, TimeUnit.SECONDS)
                    .build()
                val req = authorizedBuilder("${baseUrl.trimEnd('/')}/api/client/v1/handoff", token)
                    .post(json.toRequestBody(jsonMediaType))
                    .build()
                handoffClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error(extractErrorMessage(body, "接力失败：HTTP ${resp.code}"))
                    if (resp.code != 200 || JSONObject(body).optBoolean("confirmed") != true) {
                        error("目标未确认接力，原设备继续播放")
                    }
                    true
                }
            }
        }

    private fun buildHandoffBodyJson(payload: HandoffPayload, includeTarget: Boolean): String {
        return JSONObject().apply {
            if (includeTarget) {
                put("wait_for_confirmation", true)
                put("target_type", payload.targetType)
                put("target_id", payload.targetId)
            }
            if (payload.items.isNotEmpty()) {
                put("items", JSONArray().apply {
                    payload.items.forEach { ref ->
                        put(JSONObject().apply {
                            if (ref.id > 0L) put("id", ref.id)
                            if (ref.online.isNotBlank()) put("online", ref.online)
                            if (ref.title.isNotBlank()) put("title", ref.title)
                            if (ref.artist.isNotBlank()) put("artist", ref.artist)
                        })
                    }
                })
            } else if (payload.trackIds.isNotEmpty()) {
                put("track_ids", JSONArray(payload.trackIds))
            }
            put("index", payload.index.coerceAtLeast(0))
            put("position_ms", payload.positionMs.coerceAtLeast(0L))
            put("mode", payload.mode)
            if (!payload.listName.isNullOrBlank()) {
                put("list", payload.listName)
            }
            if (!payload.playlistId.isNullOrBlank()) {
                put("playlist_id", payload.playlistId)
            }
            if (payload.sessionMs > 0L) {
                put("session_ms", payload.sessionMs)
            }
            if (payload.drift != null) {
                put("drift", payload.drift)
            }
        }.toString()
    }

    fun authHeaders(token: String): Map<String, String> {
        return if (token.isNotBlank()) mapOf("Authorization" to "Bearer $token") else emptyMap()
    }

    fun streamUrl(baseUrl: String, trackRef: String, qualityKey: String, title: String = "", artist: String = ""): String {
        val cleanBase = baseUrl.trimEnd('/')
        val quality = qualityKey.ifBlank { "original" }
        // 后端 /api/client/v1/stream 仅认 Authorization: Bearer 请求头，不拼接明文 ?token= 防止日志与 URL 泄露
        return "$cleanBase/api/client/v1/stream/${encodePath(trackRef)}?quality=${encodeQuery(quality)}${onlineHint(trackRef, title, artist)}"
    }

    fun coverUrl(baseUrl: String, coverId: String, size: Int = 600, @Suppress("UNUSED_PARAMETER") token: String = ""): String {
        // 服务端没有封面时字段是 JSON null，optString 会读成字符串 "null"
        if (coverId.isBlank() || coverId == "null") return ""
        if (coverId.startsWith("http://") || coverId.startsWith("https://")) return coverId
        val cleanBase = baseUrl.trimEnd('/')
        val validSize = when {
            size <= 160 -> 160
            size <= 600 -> 600
            else -> 1024
        }
        return if (coverId.startsWith("/")) {
            "$cleanBase$coverId"
        } else {
            "$cleanBase/api/client/v1/cover/${encodePath(coverId)}?size=$validSize"
        }
    }

    fun downloadUrl(baseUrl: String, trackRef: String, qualityKey: String, title: String = "", artist: String = ""): String {
        val cleanBase = baseUrl.trimEnd('/')
        val quality = qualityKey.ifBlank { "original" }
        return "$cleanBase/api/client/v1/download/${encodePath(trackRef)}?quality=${encodeQuery(quality)}${onlineHint(trackRef, title, artist)}"
    }

    /**
     * 在线歌附上歌名和歌手：同步来的歌单里的歌服务端没搜过，原平台那份放不了时，
     * 要靠歌名去别家找一份，没有就只能回 404。
     */
    private fun onlineHint(trackRef: String, title: String, artist: String): String =
        if (!trackRef.startsWith("online:") || title.isBlank()) "" else
            "&title=${encodeQuery(title)}" + if (artist.isBlank()) "" else "&artist=${encodeQuery(artist)}"

    fun liveEventsUrl(baseUrl: String, token: String = ""): String {
        val base = "${baseUrl.trimEnd('/')}/api/client/v1/live"
        return if (token.isNotBlank()) "$base?token=${encodeQuery(token)}" else base
    }

    fun okHttpClient(): OkHttpClient = baseClient

    private fun authorizedBuilder(url: String, token: String): Request.Builder {
        return Request.Builder().url(url).apply {
            if (token.isNotBlank()) {
                header("Authorization", "Bearer $token")
            }
        }
    }

    private fun encodePath(segment: String): String {
        return URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
    }

    private fun encodeQuery(value: String): String {
        return URLEncoder.encode(value, "UTF-8")
    }

    companion object {
        internal fun parseMvListJson(body: String, etag: String): MvList {
            val root = JSONObject(body)
            val tracks = root.optJSONArray("tracks") ?: JSONArray()
            val set = (0 until tracks.length()).mapNotNullTo(HashSet()) { i -> tracks.optLong(i).takeIf { it > 0 } }
            return MvList(etag = etag, tracks = set, rev = root.optString("rev", ""), anyVideo = set.isNotEmpty())
        }

        internal fun parseMvPoolJson(body: String): MvPoolResult {
            val root = JSONObject(body)
            val items = parseMvItemsJson(body)
            return MvPoolResult(items = items, total = root.optInt("total", items.size), supported = true)
        }

        internal fun parseMvItemsJson(body: String): List<MvItem> {
            val items = JSONObject(body).optJSONArray("items") ?: JSONArray()
            return (0 until items.length()).mapNotNull { items.optJSONObject(it) }.map { v ->
                MvItem(
                    id = v.optLong("id"),
                    name = v.optString("name"),
                    container = v.optString("container"),
                    video = v.optString("video"),
                    audio = v.optString("audio"),
                    width = v.optInt("width"),
                    height = v.optInt("height"),
                    durationMs = v.optLong("duration_ms"),
                    size = v.optLong("size"),
                    auto = v.optBoolean("auto", false),
                )
            }
        }

        private val fallbackPalettes = listOf(
            ArtworkPalette(Color(0xFF1F4D53), Color(0xFF0E252B), Color(0xFF9AD9D8), styleId = 0),
            ArtworkPalette(Color(0xFF2E6E6C), Color(0xFF163B3D), Color(0xFFE6C5B2), styleId = 1),
            ArtworkPalette(Color(0xFF2A5B6B), Color(0xFF122B36), Color(0xFF8FD3D6), styleId = 2),
            ArtworkPalette(Color(0xFF1C3B66), Color(0xFF0D1D38), Color(0xFF7CB9E8), styleId = 3),
            ArtworkPalette(Color(0xFF473568), Color(0xFF1E1633), Color(0xFFCBB6F2), styleId = 4),
            ArtworkPalette(Color(0xFF6B3E52), Color(0xFF2B1722), Color(0xFFF3B7C3), styleId = 5),
            ArtworkPalette(Color(0xFF265C4E), Color(0xFF0F2B24), Color(0xFF9FE0B4), styleId = 6),
            ArtworkPalette(Color(0xFF224259), Color(0xFF0A1A26), Color(0xFFA7D8F0), styleId = 7),
        )

        fun paletteForSeed(seed: String): ArtworkPalette {
            val idx = abs(seed.hashCode()) % fallbackPalettes.size
            return fallbackPalettes[idx]
        }

        fun extractErrorMessage(body: String, fallback: String): String {
            val json = runCatching { JSONObject(body) }.getOrNull() ?: return fallback
            return json.optString("message").ifBlank {
                json.optString("error").ifBlank { fallback }
            }
        }

        fun parsePingJson(body: String, latencyMs: Int): PingResult {
            val json = runCatching { JSONObject(body) }.getOrNull()
                ?: return PingResult(reachable = false, latencyMs = latencyMs)
            val serverId = json.optString("server_id").trim()
            if (serverId.isBlank()) {
                return PingResult(reachable = false, latencyMs = latencyMs)
            }
            return PingResult(
                reachable = true,
                serverId = serverId,
                version = json.optString("version").orEmpty(),
                protocolVersion = json.optString("protocol_version", "1").orEmpty(),
                latencyMs = latencyMs,
                minClientProtocol = json.optInt("min_client_protocol", 1),
            )
        }

        fun parseAuthResponseJson(body: String): AuthResult {
            val json = JSONObject(body)
            val token = json.optString("token")
            val deviceObj = json.optJSONObject("device")
            val deviceId = deviceObj?.optString("id").orEmpty().ifBlank { json.optString("device_id") }
            val serverId = json.optString("server_id")
            val serverName = json.optString("server_name").ifBlank { json.optString("name") }
            return if (token.isNotBlank()) {
                AuthResult(
                    ok = true,
                    deviceId = deviceId,
                    token = token,
                    error = null,
                    serverId = serverId,
                    serverName = serverName,
                )
            } else {
                AuthResult(ok = false, error = extractErrorMessage(body, "服务端未返回设备令牌"))
            }
        }

        fun parsePairingJson(body: String, nowMs: Long = System.currentTimeMillis()): PairingSession {
            val json = JSONObject(body)
            val pairId = json.optString("id")
            val code = json.optString("code")
            val status = json.optString("status", "pending")
            val expiresAtStr = json.optString("expires_at")
            val expiresIn = json.optInt("expires_in", 0)
            val expiresAtMs = parseIsoTimeMs(expiresAtStr)
                ?: if (expiresIn > 0) nowMs + expiresIn * 1000L else nowMs + 180_000L
            val deviceObj = json.optJSONObject("device")
            return PairingSession(
                pairId = pairId,
                code = code,
                status = status,
                expiresAtMs = expiresAtMs,
                error = null,
                token = json.optString("token"),
                deviceId = deviceObj?.optString("id").orEmpty().ifBlank { json.optString("device_id") },
                serverId = json.optString("server_id"),
            )
        }

        fun parseLibrarySyncJson(
            body: String,
            baseUrl: String = "",
            token: String = "",
            qualityKey: String = "original",
        ): LibrarySyncPayload {
            val json = JSONObject(body)
            val tracksArr = json.optJSONArray("tracks") ?: JSONArray()
            val tracks = buildList(tracksArr.length()) {
                for (i in 0 until tracksArr.length()) {
                    val obj = tracksArr.optJSONObject(i) ?: continue
                    add(parseTrackObject(obj, baseUrl, token, qualityKey))
                }
            }

            val deletedTrackArr = json.optJSONArray("deleted_track_ids") ?: JSONArray()
            val deletedTrackIds = buildList(deletedTrackArr.length()) {
                for (i in 0 until deletedTrackArr.length()) {
                    val v = deletedTrackArr.opt(i)?.toString().orEmpty()
                    if (v.isNotBlank()) add(v)
                }
            }

            val albumsArr = json.optJSONArray("albums") ?: JSONArray()
            val idsByAlbumId = tracks.groupBy({ it.albumId }, { it.id })
            val albums = buildList(albumsArr.length()) {
                for (i in 0 until albumsArr.length()) {
                    val obj = albumsArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { "alb-$i" }
                    val name = obj.optString("name", "未知专辑")
                    val artist = obj.optString("artist", "未知歌手")
                    val coverRaw = obj.optString("cover")
                    val resolvedCover = resolveCoverUrl(baseUrl, coverRaw)
                    add(
                        Album(
                            id = id,
                            title = name,
                            artist = artist,
                            artistId = "art-${abs(artist.hashCode())}",
                            year = obj.optInt("year", 0),
                            trackIds = idsByAlbumId[id].orEmpty(),
                            artwork = paletteForSeed(id + name),
                            description = "",
                            coverUrl = resolvedCover,
                            addedMs = obj.optLong("added_ms", 0L),
                        )
                    )
                }
            }

            val artistsArr = json.optJSONArray("artists") ?: JSONArray()
            val artists = buildList(artistsArr.length()) {
                for (i in 0 until artistsArr.length()) {
                    val obj = artistsArr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "未知歌手")
                    val resolvedCover = resolveCoverUrl(baseUrl, obj.optString("cover"))
                    add(
                        Artist(
                            id = "art-${abs(name.hashCode())}",
                            name = name,
                            bio = "",
                            trackCount = obj.optInt("tracks", 0),
                            albumCount = obj.optInt("albums", 0),
                            artwork = paletteForSeed(name),
                            coverUrl = resolvedCover,
                        )
                    )
                }
            }

            val playlistsArr = json.optJSONArray("playlists") ?: JSONArray()
            val playlists = buildList(playlistsArr.length()) {
                for (i in 0 until playlistsArr.length()) {
                    val obj = playlistsArr.optJSONObject(i) ?: continue
                    add(parsePlaylistObject(obj, baseUrl))
                }
            }

            val deletedPlArr = json.optJSONArray("deleted_playlist_ids") ?: JSONArray()
            val deletedPlaylistIds = buildList(deletedPlArr.length()) {
                for (i in 0 until deletedPlArr.length()) {
                    val v = deletedPlArr.optString(i)
                    if (v.isNotBlank()) add(v)
                }
            }

            return LibrarySyncPayload(
                version = json.optLong("version", 0L),
                latestVersion = json.optLong("latest_version", 0L),
                fullSync = json.optBoolean("full_sync", false),
                hasMore = json.optBoolean("has_more", false),
                nextCursor = json.optLong("next_cursor", 0L),
                tracks = tracks,
                deletedTrackIds = deletedTrackIds,
                albums = albums,
                artists = artists,
                playlists = playlists,
                deletedPlaylistIds = deletedPlaylistIds,
                catalogTag = json.optString("catalog_tag"),
                rawJson = body,
            )
        }

        fun parseSearchJson(
            body: String,
            baseUrl: String = "",
            token: String = "",
            qualityKey: String = "original",
        ): List<Track> {
            val trimmed = body.trim()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                return List(arr.length()) { i ->
                    arr.optJSONObject(i)?.let { parseTrackObject(it, baseUrl, token, qualityKey) }
                }.filterNotNull()
            }
            val json = JSONObject(trimmed)
            val result = mutableListOf<Track>()
            val keys = listOf("tracks", "items", "library", "online", "songs", "results")
            for (k in keys) {
                val arr = json.optJSONArray(k) ?: continue
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    result.add(parseTrackObject(obj, baseUrl, token, qualityKey))
                }
            }
            return result.distinctBy { it.id }
        }

        fun parseLyricsJson(body: String): LyricsPayload {
            val json = JSONObject(body)
            val lrc = json.optString("lrc")
                .ifBlank { json.optString("lyrics") }
                .ifBlank { json.optString("text") }
            val trans = json.optString("translation")
                .ifBlank { json.optString("tlyric") }
                .ifBlank { null }
            val offsetMs = json.optLong("offset_ms", 0L)
            return LyricsPayload(lrc, trans, offsetMs, json.optString("from"),
                json.optString("choice").ifBlank { "auto" }, json.optString("origin"))
        }

        fun parsePlaylistsJson(body: String, baseUrl: String = ""): List<Playlist> {
            val trimmed = body.trim()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val json = JSONObject(trimmed)
                json.optJSONArray("playlists") ?: json.optJSONArray("items") ?: JSONArray()
            }
            return buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(parsePlaylistObject(obj, baseUrl))
                }
            }
        }

        fun parsePlaylistDetailJson(body: String, fallbackId: String): PlaylistDetailPayload {
            val json = JSONObject(body)
            val items = json.optJSONArray("entries")
                ?: json.optJSONArray("tracks")
                ?: json.optJSONArray("items")
                ?: JSONArray()
            val trackIds = buildList(items.length()) {
                for (i in 0 until items.length()) {
                    val el = items.opt(i)
                    when (el) {
                        is JSONObject -> {
                            val inner = el.optJSONObject("track")
                            val id = inner?.opt("id")?.toString().orEmpty()
                                .ifBlank { el.opt("id")?.toString().orEmpty() }
                                .ifBlank { el.optString("key") }
                                .ifBlank { el.optString("online") }
                                .ifBlank { el.optString("ref") }
                            if (id.isNotBlank()) add(id)
                        }
                        else -> {
                            val id = el?.toString().orEmpty()
                            if (id.isNotBlank()) add(id)
                        }
                    }
                }
            }
            val listObj = json.optJSONObject("list")
            val progress = json.optJSONObject("resume") ?: json.optJSONObject("progress")
            return PlaylistDetailPayload(
                id = listObj?.optString("guid").orEmpty()
                    .ifBlank { json.optString("guid") }
                    .ifBlank { json.optString("id", fallbackId) },
                name = listObj?.optString("name").orEmpty()
                    .ifBlank { json.optString("name", "未命名歌单") },
                description = listObj?.optString("description").orEmpty().ifBlank { json.optString("description") },
                trackIds = trackIds,
                lastPlayedIndex = progress?.optInt("index", 0) ?: json.optInt("last_played_index", 0),
                lastPlayedPositionMs = progress?.optLong("position_ms", 0L) ?: json.optLong("position_ms", 0L),
            )
        }

        internal fun entryRow(e: JSONObject, track: Track, ref: String = e.optString("ref")) =
                FavoriteRow(
                    track = track,
                    state = e.optString("state"),
                    places = e.optJSONArray("locations").objects().map { it.optString("name") }.filter { it.isNotBlank() },
                    byName = e.optBoolean("by_name"),
                    why = e.optString("why"),
                    linked = e.optJSONObject("track") != null,
                    ref = ref,
                )

        internal fun parseFavoritePage(
            body: String,
            baseUrl: String = "",
            token: String = "",
            qualityKey: String = "original",
            from: Int = 0,
        ): FavoritePage {
            val root = JSONObject(body)
            val entries = root.optJSONArray("entries")
            check(entries != null || root.optJSONArray("tracks") != null) { "收藏清单无效" }
            val tracks = parsePlaylistEntries(root, baseUrl, token, qualityKey).map { it.first.copy(isFavorite = true) }
            fun named(key: String) = root.optJSONArray(key).objects().map { it.optString("id") to it.optString("name") }
            val rows = entries.objects().zip(tracks) { e, track -> entryRow(e, track) }
            return FavoritePage(
                tracks = tracks,
                total = root.optInt("total", from + tracks.size),
                next = from + tracks.size,
                rows = rows,
                sources = named("sources"),
                unavailable = named("unavailable").map { it.second },
                about = ListAbout.from(root),
            )
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

        /** 解析 `/api/library/playlists/{guid}` 的 `entries`（保留曲库曲、在线曲与失效曲及真实 `entry.ref`）。 */
        fun parsePlaylistEntriesJson(
            body: String,
            baseUrl: String = "",
            token: String = "",
            qualityKey: String = "original",
        ): List<Pair<Track, String>> = parsePlaylistEntries(JSONObject(body), baseUrl, token, qualityKey)

        internal fun parsePlaylistEntries(
            json: JSONObject,
            baseUrl: String = "",
            token: String = "",
            qualityKey: String = "original",
        ): List<Pair<Track, String>> {
            val arr = json.optJSONArray("entries")
                ?: json.optJSONArray("tracks")
                ?: json.optJSONArray("items")
                ?: JSONArray()
            return buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val el = arr.optJSONObject(i) ?: continue
                    val ref = el.optString("ref")
                    val state = el.optString("state")
                    val innerTrack = el.optJSONObject("track")
                    if (innerTrack != null) {
                        val t = parseTrackObject(innerTrack, baseUrl, token, qualityKey)
                        add(t to ref.ifBlank { "lib:${t.id}" })
                    } else {
                        val parsed = parseTrackObject(el, baseUrl, token, qualityKey)
                        val adjusted = if (state == "missing") {
                            parsed.copy(
                                sourceKey = "missing",
                                sourcePlatform = "暂不可播",
                                streamUrl = null,
                                dead = el.optString("why").ifBlank { "暂不可播" },
                            )
                        } else parsed
                        add(adjusted to ref)
                    }
                }
            }
        }

        fun parseChartsJson(
            body: String,
            defaultPlatform: String = "",
            baseUrl: String = "",
            token: String = "",
            qualityKey: String = "original",
        ): List<ChartBoard> {
            val trimmed = body.trim()
            val boards = mutableListOf<ChartBoard>()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let {
                        boards.add(parseChartBoardObject(it, defaultPlatform, baseUrl, token, qualityKey))
                    }
                }
                return boards
            }
            val json = JSONObject(trimmed)
            val arr = json.optJSONArray("charts") ?: json.optJSONArray("boards") ?: json.optJSONArray("lists")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let {
                        boards.add(parseChartBoardObject(it, defaultPlatform, baseUrl, token, qualityKey))
                    }
                }
            } else if (json.has("entries") || json.has("items") || json.has("tracks")) {
                boards.add(parseChartBoardObject(json, defaultPlatform, baseUrl, token, qualityKey))
            }
            return boards
        }

        fun parseCommentsPageJson(body: String): CommentsPagePayload {
            val trimmed = body.trim()
            if (trimmed.startsWith("[")) {
                return CommentsPagePayload(items = parseCommentArray(JSONArray(trimmed)))
            }
            val json = JSONObject(trimmed)
            val arr = json.optJSONArray("items")
                ?: json.optJSONArray("comments")
                ?: json.optJSONArray("hot_comments")
                ?: JSONArray()
            val items = parseCommentArray(arr)
            return CommentsPagePayload(
                on = json.optBoolean("on", true),
                matched = json.optString("matched"),
                by = json.optString("by"),
                song = json.optString("song"),
                total = json.optLong("total", items.size.toLong()),
                more = json.optBoolean("more", false),
                nextOffset = json.optInt("next", 0),
                items = items,
            )
        }

        private fun parseCommentArray(arr: JSONArray): List<CommentItem> {
            return buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.opt("id")?.toString()?.ifBlank { "cmt-$i" } ?: "cmt-$i"
                    val author = obj.optString("user").ifBlank { obj.optString("author", "听众") }
                    // 后端 comments.Item 真实字段名为 text（兼容旧样例 content）
                    val content = obj.optString("text").ifBlank { obj.optString("content") }
                    if (content.isBlank()) continue
                    val atMs = obj.optLong("at", 0L)
                    val timeLabel = obj.optString("time_label").ifBlank {
                        obj.optString("time").ifBlank {
                            if (atMs > 0L) formatCommentTime(atMs) else ""
                        }
                    }
                    add(
                        CommentItem(
                            id = id,
                            author = author,
                            content = content,
                            likeCount = obj.optInt("likes", obj.optInt("like_count", 0)),
                            timeLabel = timeLabel,
                            liked = false,
                            tag = obj.optString("tag").ifBlank { null },
                            timestampMs = atMs,
                        )
                    )
                }
            }
        }

        private fun formatCommentTime(atMs: Long): String {
            val zdt = runCatching {
                Instant.ofEpochMilli(atMs).atZone(java.time.ZoneId.systemDefault())
            }.getOrNull() ?: return ""
            return "%04d-%02d-%02d".format(zdt.year, zdt.monthValue, zdt.dayOfMonth)
        }

        fun parseCommentsJson(body: String): List<CommentItem> = parseCommentsPageJson(body).items

        fun parseSpeakerControlStateJson(body: String): SpeakerControlState {
            val obj = JSONObject(body)
            val vol = if (obj.has("volume") && !obj.isNull("volume")) obj.optInt("volume", -1).takeIf { it >= 0 } else null
            val q = obj.optJSONObject("queue")
            val total = q?.optInt("total", 0) ?: 0
            val nextLen = q?.optJSONArray("next")?.length() ?: 0
            return SpeakerControlState(
                state = obj.optString("state", "idle"),
                volume = vol,
                mode = obj.optString("mode"),
                queueCount = (total + nextLen).coerceAtLeast(0),
                queueListName = q?.optString("list").orEmpty(),
            )
        }

        fun parseOutputsJson(body: String): List<OutputTarget> {
            val json = JSONObject(body)
            val result = mutableListOf(
                OutputTarget(
                    id = "local",
                    name = "本机",
                    subtitle = "",
                    kind = OutputKind.Local,
                    isOnline = true,
                    volume = 1f,
                )
            )
            val speakers = json.optJSONArray("speakers") ?: JSONArray()
            for (i in 0 until speakers.length()) {
                val obj = speakers.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { continue }
                val name = obj.optString("name", "小爱音箱")
                val playingTitle = obj.optString("current_title")
                val online = obj.optBoolean("online", false)
                val subtitle = when {
                    !online -> "离线"
                    playingTitle.isNotBlank() -> playingTitle
                    else -> "没有在听"
                }
                result.add(
                    OutputTarget(
                        id = id,
                        name = name,
                        subtitle = subtitle,
                        kind = OutputKind.XiaoAi,
                        isOnline = online,
                        volume = 0.65f,
                    )
                )
            }
            val tvs = json.optJSONArray("tvs") ?: JSONArray()
            for (i in 0 until tvs.length()) {
                val obj = tvs.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { continue }
                val name = obj.optString("name", "电视")
                val playingTitle = obj.optString("current_title")
                val online = obj.optBoolean("online", false)
                val rawKind = obj.optString("kind").trim().lowercase()
                val isCast = rawKind.isNotBlank() && rawKind != "tv"
                val subtitle = when {
                    !online -> "离线"
                    playingTitle.isNotBlank() -> playingTitle
                    else -> "待播"
                }
                result.add(
                    OutputTarget(
                        id = id,
                        name = name,
                        subtitle = subtitle,
                        kind = if (isCast) OutputKind.Cast else OutputKind.Tv,
                        isOnline = online,
                        volume = 0.60f,
                    )
                )
            }
            val castArr = json.optJSONArray("cast") ?: JSONArray()
            for (i in 0 until castArr.length()) {
                val c = castArr.optJSONObject(i) ?: continue
                val id = c.optString("id")
                if (id.isBlank() || result.any { it.id == id }) continue
                val name = c.optString("name", id)
                val online = c.optBoolean("online", false)
                result.add(
                    OutputTarget(
                        id = id,
                        name = name,
                        subtitle = if (online) "待播" else "离线",
                        kind = OutputKind.Cast,
                        isOnline = online,
                        volume = 0.60f,
                    )
                )
            }
            return result
        }

        private fun resolveCoverUrl(baseUrl: String, coverRaw: String): String? {
            val cleanBase = baseUrl.trimEnd('/')
            return when {
                coverRaw.isBlank() || coverRaw == "null" -> null
                coverRaw.startsWith("http://") || coverRaw.startsWith("https://") -> coverRaw
                cleanBase.isBlank() -> coverRaw
                coverRaw.startsWith("/") -> "$cleanBase$coverRaw"
                else -> "$cleanBase/api/client/v1/cover/${URLEncoder.encode(coverRaw, "UTF-8").replace("+", "%20")}?size=600"
            }
        }

        fun parseSongTechJson(body: String): SongTech {
            val obj = JSONObject(body)
            return SongTech(
                format = obj.optString("format").trim(),
                kbps = obj.optInt("kbps", 0),
                sampleRate = obj.optInt("sample_rate", 0),
                bits = obj.optInt("bits", 0),
                tier = obj.optString("tier").trim(),
                label = obj.optString("label").trim(),
                known = obj.optBoolean("known", false),
                from = obj.optString("from").trim(),
                origin = obj.optString("origin").trim(),
                originName = obj.optString("origin_name").trim(),
                brand = obj.optString("brand").trim(),
                upstream = obj.optString("upstream").trim(),
                source = obj.optString("source").trim(),
            )
        }

        fun parseSpeakerHandoffSnapshotJson(
            body: String,
            baseUrl: String = "",
            token: String = "",
            qualityKey: String = "original",
        ): SpeakerHandoffSnapshot {
            val obj = JSONObject(body)
            // 列表太长时服务端不给整份：说清楚，不能只接过来一首
            if (!obj.optBoolean("whole", true)) error("列表超过 20,000 首，不能从这里接力，音箱继续播放")
            val itemsArr = obj.optJSONArray("items") ?: JSONArray()
            val items = buildList(itemsArr.length()) {
                for (i in 0 until itemsArr.length()) {
                    val it = itemsArr.optJSONObject(i) ?: continue
                    add(
                        HandoffRefItem(
                            id = it.optLong("id", 0L),
                            online = it.optString("online").trim(),
                            title = it.optString("title").trim(),
                            artist = it.optString("artist").trim(),
                        ),
                    )
                }
            }
            val tracksArr = obj.optJSONArray("tracks") ?: JSONArray()
            val tracks = buildList(tracksArr.length()) {
                for (i in 0 until tracksArr.length()) {
                    val t = tracksArr.optJSONObject(i) ?: continue
                    add(parseTrackObject(t, baseUrl, token, qualityKey))
                }
            }
            return SpeakerHandoffSnapshot(
                runId = obj.optLong("run_id", 0L),
                items = items,
                tracks = tracks,
                index = obj.optInt("index", 0),
                positionMs = obj.optLong("position_ms", 0L).coerceAtLeast(0L),
                mode = obj.optString("mode", "order").ifBlank { "order" },
                listName = obj.optString("list").ifBlank { null },
                drift = obj.optBoolean("drift", false),
                playlistId = obj.optString("playlist_id").ifBlank { null },
                sessionMs = obj.optLong("session_ms", 0L),
            )
        }

        internal fun parseTrackObject(
            obj: JSONObject,
            baseUrl: String,
            @Suppress("UNUSED_PARAMETER") token: String,
            qualityKey: String,
        ): Track {
            val rawId = obj.opt("id")?.toString()?.takeIf { it != "0" && it != "null" }.orEmpty()
                .ifBlank { obj.optLong("track_id", 0L).takeIf { it > 0L }?.toString().orEmpty() }
            // 在线候选曲目（online.Candidate）真实主键是 key，部分接口用 online；带冒号的在线键优先级高于数字 id，避免误判为曲库 track_id
            val onlineRef = obj.optString("online").ifBlank { obj.optString("key") }.trim()
            val hasExplicitOnlineKey = onlineRef.contains(':')
            val id = if (hasExplicitOnlineKey) {
                onlineRef
            } else {
                rawId.ifBlank { onlineRef.ifBlank { "track-${abs(obj.toString().hashCode())}" } }
            }
            val title = obj.optString("title", obj.optString("name", "未命名曲目"))
            val artist = obj.optString("artist", "未知歌手")
            val album = obj.optString("album", "")
            val albumId = obj.optString("album_id").ifBlank {
                if (album.isNotBlank()) "alb-${abs((album + artist).hashCode())}" else ""
            }
            val durationMs = obj.optLong("duration_ms", 0L).let {
                if (it > 0L) it else obj.optLong("duration", 0L) * 1000L
            }.coerceAtLeast(0L)
            val rawFormat = obj.optString("format").ifBlank { obj.optString("codec") }.trim().uppercase()
            val sampleRate = obj.optInt("sample_rate", 0)
            val bits = obj.optInt("bits", obj.optInt("bit_depth", 0))
            val qualityLabel = when {
                rawFormat.isNotBlank() && bits > 0 && sampleRate > 0 -> buildQualityLabel(rawFormat, bits, sampleRate)
                rawFormat.isNotBlank() -> rawFormat
                else -> ""
            }
            val sourceKey = normalizeSourceKey(
                obj.optString("source_key")
                    .ifBlank { obj.optString("source") }
                    .ifBlank { obj.optString("platform") }
                    .ifBlank { if (onlineRef.contains(':')) onlineRef.substringBefore(':') else "library" }
            )
            val origin = obj.optString("origin").trim()
            val sourceLabel = sourceDisplayName(sourceKey, origin)
            val resolvedCover = resolveCoverUrl(baseUrl, obj.optString("cover").ifBlank { obj.optString("cover_url") })
            val cleanBase = baseUrl.trimEnd('/')
            val streamRef = when {
                hasExplicitOnlineKey -> if (onlineRef.startsWith("online:")) onlineRef else "online:$onlineRef"
                rawId.isNotBlank() -> rawId
                onlineRef.isNotBlank() -> if (onlineRef.startsWith("online:")) onlineRef else "online:$onlineRef"
                else -> ""
            }
            val resolvedStream = if (cleanBase.isNotBlank() && streamRef.isNotBlank()) {
                "$cleanBase/api/client/v1/stream/${URLEncoder.encode(streamRef, "UTF-8").replace("+", "%20")}?quality=${qualityKey.ifBlank { "original" }}" +
                    if (streamRef.startsWith("online:") && title.isNotBlank()) "&title=${URLEncoder.encode(title, "UTF-8").replace("+", "%20")}&artist=${URLEncoder.encode(artist, "UTF-8").replace("+", "%20")}" else ""
            } else {
                obj.optString("stream_url").ifBlank { null }
            }

            return Track(
                id = id,
                title = title,
                artist = artist,
                artistId = "art-${abs(artist.hashCode())}",
                album = album,
                albumId = albumId,
                durationMs = durationMs,
                qualityLabel = qualityLabel,
                sampleRateHz = sampleRate,
                bitDepth = bits,
                coverUrl = resolvedCover,
                artwork = paletteForSeed("$id-$album-$title"),
                isFavorite = obj.optBoolean("favorite", obj.optBoolean("is_favorite", false)),
                isOfflineCached = false,
                isInstrumental = obj.optBoolean("is_instrumental", false),
                streamUrl = resolvedStream,
                sourcePlatform = sourceLabel,
                sourceKey = sourceKey,
                chordProfile = abs(id.hashCode()) % 8,
                addedMs = obj.optLong("added_ms", 0L),
                trackNo = obj.optInt("track_no", obj.optInt("track_number", 0)),
                discNo = obj.optInt("disc_no", obj.optInt("disc_number", 0)),
                origin = origin,
                restricted = obj.optBoolean("restricted", false),
                dead = obj.optString("dead"),
                note = obj.optString("note"),
                also = obj.optString("also"),
            )
        }

        internal fun parseMirrorAlbum(obj: JSONObject, baseUrl: String): Album {
            val artist = obj.optString("artist")
            val id = obj.optString("id")
            val title = obj.optString("title")
            return Album(
                id = id, title = title, artist = artist,
                artistId = "art-${abs(artist.hashCode())}", year = obj.optInt("year"),
                trackIds = emptyList(), artwork = paletteForSeed(id + title),
                coverUrl = resolveCoverUrl(baseUrl, obj.optString("cover_url")),
                addedMs = obj.optLong("added_ms"),
                songCount = obj.optInt("track_count"),
            )
        }

        internal fun parseMirrorArtist(obj: JSONObject, baseUrl: String): Artist {
            val name = obj.optString("name")
            return Artist(
                id = "art-${abs(name.hashCode())}", name = name, bio = obj.optString("bio", ""),
                trackCount = obj.optInt("track_count"), albumCount = obj.optInt("album_count"),
                artwork = paletteForSeed(name), coverUrl = resolveCoverUrl(baseUrl, obj.optString("avatar_url")),
            )
        }

        /** `/api/library/shelf` 里服务端挑出的常见歌手。 */
        internal fun parseShelfArtists(obj: JSONObject, baseUrl: String): List<Artist> {
            val arr = obj.optJSONArray("artists") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val name = a.optString("name").ifBlank { continue }
                    add(
                        Artist(
                            id = "art-${abs(name.hashCode())}", name = name, bio = "",
                            trackCount = a.optInt("tracks"), albumCount = a.optInt("albums"),
                            artwork = paletteForSeed(name), coverUrl = resolveCoverUrl(baseUrl, a.optString("cover")),
                        ),
                    )
                }
            }
        }

        internal fun playlistSources(root: JSONObject): List<PlaylistSource> = root.optJSONArray("sources").objects()
            .mapNotNull { item ->
                val id = item.optString("id").ifBlank { return@mapNotNull null }
                PlaylistSource(id, item.optString("name").ifBlank { id }, item.optBoolean("can_create", id == "local"))
            }.distinctBy { it.id }.ifEmpty { listOf(PlaylistSource.Local) }

        internal fun parsePlaylistObject(obj: JSONObject, baseUrl: String = ""): Playlist {
            val id = obj.optString("id").ifBlank { obj.optString("guid").ifBlank { "pl-${abs(obj.toString().hashCode())}" } }
            val guid = obj.optString("guid").ifBlank { id }
            val name = obj.optString("name", "未命名歌单")
            val from = obj.optString("from").ifBlank { obj.optString("source") }
            val count = obj.optInt("trackCount", obj.optInt("count", obj.optInt("tracks", 0)))
            val isLocal = if (obj.has("local")) obj.optBoolean("local", true) else from.isBlank() || from == "local"
            val readOnly = obj.optBoolean("read_only", false)
            val canManage = TfCoreBridge.clientPolicy("playlist") {
                put("can_manage", obj.opt("can_manage") as? Boolean)
            } as? Boolean ?: (!TfCoreBridge.isNativeAvailable && obj.optBoolean("can_manage", true))
            val managersLabel = managersLabelOf(obj)
            val coverUrl = resolveCoverUrl(baseUrl, obj.optString("coverId").ifBlank { obj.optString("cover") })
            val trackIdsArr = obj.optJSONArray("track_ids")
            val trackIds = if (trackIdsArr != null) {
                buildList(trackIdsArr.length()) {
                    for (i in 0 until trackIdsArr.length()) {
                        val v = trackIdsArr.opt(i)?.toString().orEmpty()
                        if (v.isNotBlank()) add(v)
                    }
                }
            } else {
                emptyList()
            }
            val desc = obj.optString("description").ifBlank {
                if (from.isNotBlank()) "$from · $count 首曲目" else "$count 首曲目"
            }
            return Playlist(
                id = id,
                name = name,
                description = desc,
                trackIds = trackIds,
                artwork = paletteForSeed(id + name),
                lastPlayedIndex = obj.optInt("last_played_index", 0),
                lastPlayedPositionMs = obj.optLong("last_played_position_ms", 0L),
                updatedLabel = obj.optString("updated_label", "云端同步"),
                isLocal = isLocal,
                fromLabel = from,
                guid = guid,
                trackCount = count.coerceAtLeast(trackIds.size),
                readOnly = readOnly,
                coverUrl = coverUrl,
                canManage = canManage,
                managersLabel = managersLabel,
                deletable = obj.optBoolean("deletable", false),
            )
        }

        /** 歌单管理者的显示名，用顿号连起来。没有管理者时为空。 */
        internal fun managersLabelOf(obj: JSONObject): String {
            val arr = obj.optJSONArray("managers") ?: return ""
            return buildList {
                for (i in 0 until arr.length()) {
                    val name = arr.optJSONObject(i)?.optString("name").orEmpty().trim()
                    if (name.isNotEmpty()) add(name)
                }
            }.joinToString("、")
        }

        private fun parseChartBoardObject(
            obj: JSONObject,
            defaultPlatform: String,
            baseUrl: String,
            token: String,
            qualityKey: String,
        ): ChartBoard {
            val platform = obj.optString("platform", defaultPlatform).ifBlank { "netease" }
            val key = obj.optString("key").ifBlank { obj.optString("id") }
            val boardName = obj.optString("name")
                .ifBlank { obj.optString("title") }
                .ifBlank { obj.optString("board_name", "榜单") }
            val updated = obj.optString("updated_label")
                .ifBlank { obj.optString("updated_at") }
                .ifBlank {
                    val ms = obj.optLong("synced_ms", obj.optLong("synced_at_ms", obj.optJSONObject("list")?.optLong("synced_ms") ?: 0L))
                    if (ms > 0L) "${com.trackferry.nativeapp.core.agoText(ms, days = false)}更新" else ""
                }
            val arr = obj.optJSONArray("entries")
                ?: obj.optJSONArray("items")
                ?: obj.optJSONArray("tracks")
                ?: JSONArray()
            val items = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val itemObj = arr.optJSONObject(i) ?: continue
                    val rawState = itemObj.optString("state")
                    val trackObj = itemObj.optJSONObject("track") ?: itemObj
                    val parsedTrack = parseTrackObject(trackObj, baseUrl, token, qualityKey)
                    val rank = itemObj.optInt("rank", i + 1)
                    val state = rawState.ifBlank {
                        if (parsedTrack.sourceKey == "library") "library" else "online"
                    }
                    val why = itemObj.optString("why").ifBlank { null }
                    val track = if (state == "missing") {
                        parsedTrack.copy(
                            sourceKey = "missing",
                            sourcePlatform = "暂不可播",
                            streamUrl = null,
                            dead = why ?: "暂不可播",
                        )
                    } else parsedTrack
                    add(ChartItem(rank = rank, delta = 0, track = track, state = state, why = why))
                }
            }
            val summaryObj = obj.optJSONObject("summary")
            val summary = summaryObj?.let {
                SyncedPlaylistSummary(
                    total = it.optInt("total", items.size),
                    library = it.optInt("library", 0),
                    online = it.optInt("online", 0),
                    byName = it.optInt("by_name", 0),
                    missing = it.optInt("missing", 0),
                )
            }
            return ChartBoard(
                platform = platform,
                boardName = boardName,
                updatedLabel = updated,
                items = items,
                key = key,
                summary = summary,
                about = ListAbout.from(obj),
            )
        }

        private fun buildQualityLabel(format: String, bits: Int, sampleRateHz: Int): String {
            val khz = if (sampleRateHz % 1000 == 0) {
                "${sampleRateHz / 1000}kHz"
            } else {
                String.format("%.1fkHz", sampleRateHz / 1000.0)
            }
            return "$format · ${bits}bit/$khz"
        }

        /** 来源键的统一写法。只有真是曲库的才写 library：认不出的保留原样，不能说成曲库。 */
        fun normalizeSourceKey(raw: String): String {
            val clean = raw.trim().lowercase()
            if (clean.startsWith("subsonic-")) return clean
            return when (clean) {
                "netease", "wy", "163", "网易云", "网易云音乐" -> "netease"
                "kuwo", "kw", "酷我", "酷我音乐" -> "kuwo"
                "kugou", "kg", "酷狗", "酷狗音乐" -> "kugou"
                "migu", "mg", "咪咕", "咪咕音乐" -> "migu"
                "qq", "qqmusic", "qq 音乐", "qq音乐" -> "qq"
                "feiniu", "fn", "fnos", "飞牛", "飞牛音乐" -> "feiniu"
                "navidrome" -> "navidrome"
                "jellyfin" -> "jellyfin"
                "emby" -> "emby"
                "folder", "files" -> "folder"
                "xiaomi", "xiaoai" -> "xiaomi"
                "", "library", "曲库" -> "library"
                "name" -> "online" // 只知道歌名的键（name:歌名），放的时候才知道是哪家
                else -> clean
            }
        }

        fun sourceDisplayName(sourceKey: String, origin: String? = null): String {
            return SourceCatalog.sourceDisplayName(sourceKey, origin).ifBlank { "曲库" }
        }

        fun sourcePlatformLabel(raw: String): String {
            val clean = raw.trim().lowercase()
            if (clean == "xiaomi" || clean == "小爱") return "小爱"
            return sourceDisplayName(normalizeSourceKey(raw))
        }

        private fun parseIsoTimeMs(iso: String): Long? {
            if (iso.isBlank()) return null
            return runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()
        }
    }
}

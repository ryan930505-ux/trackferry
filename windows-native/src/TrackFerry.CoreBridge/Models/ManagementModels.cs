namespace TrackFerry.CoreBridge.Models;

/// <summary>
/// 管理员会话状态（对应 GET /api/session）。
/// </summary>
public sealed record ServerSessionInfo(
    bool Authenticated,
    bool SetupRequired,
    string BuildVersion,
    string ServerUrl);

/// <summary>
/// 小米账号联动状态（对应 GET /api/xiaomi）。
/// </summary>
public sealed record XiaomiAccountStatus(
    bool Linked,
    bool RelinkRequired,
    string UserId,
    string Nickname,
    string LastSyncTime,
    string LastSyncOutcome,
    int DeviceCount,
    string? ErrorMessage = null,
    string? LinkedAt = null,
    string? TokenObtainedAt = null);

/// <summary>
/// 扫码登录会话（对应小米 /api/xiaomi/qr 或网易云 /api/sources/netease/qr）。
/// </summary>
public sealed record QrLoginSession(
    string Id,
    string State,
    string ImageUrl,
    string? ExpiresAt = null,
    string? Error = null);

/// <summary>
/// 小米账号密码登录状态（对应 /api/xiaomi/password）。
/// </summary>
public sealed record XiaomiPasswordLoginStatus(
    string Id,
    string State,
    string Account,
    string? Message = null,
    string? CaptchaImageUrl = null,
    string? VerifyType = null,
    string? VerifyUrl = null);

/// <summary>
/// 小爱音箱设备模型（对应 GET /api/devices）。
/// </summary>
public sealed record SpeakerDevice(
    string DeviceId,
    string Name,
    string Alias,
    string Model,
    string Hardware,
    string Presence,
    string Mode,
    bool InAccount,
    bool TakeoverAllowed,
    bool CanWake,
    bool CanHush,
    string HushMode,
    bool LosslessToMp3,
    bool CanMp3,
    string? CurrentTrackTitle = null,
    string? CurrentTrackArtist = null,
    bool IsPlaying = false,
    int Volume = 45,
    bool ServerMp3 = false,
    string? CoverAudioId = null,
    bool UsesMusicApi = false,
    IReadOnlyList<string>? Notes = null,
    string? WatchState = null,
    int WatchRecorded = 0,
    bool Deletable = false);

/// <summary>
/// 立体声组合模型（对应 GET /api/stereo）。
/// </summary>
public sealed record StereoPairModel(
    string Id,
    string Name,
    string LeadDeviceId,
    string PeerDeviceId,
    string PlayApi,
    string PlayApiMethod,
    bool Verified,
    string LeadName,
    string PeerName,
    string LeadHardware,
    string PeerHardware,
    string LeadMode,
    string PeerMode,
    bool LeadOnline,
    bool PeerOnline);

/// <summary>
/// 立体声组合列表返回（含取歌地址是否就绪）。
/// </summary>
public sealed record StereoPairsOverview(
    IReadOnlyList<StereoPairModel> Pairs,
    bool StreamReady);

/// <summary>
/// 保存立体声组合的草稿（对应 POST /api/stereo）。
/// </summary>
public sealed record StereoPairDraftModel(
    string? Id,
    string Name,
    string LeadDeviceId,
    string PeerDeviceId,
    string PlayApi,
    bool Verified);

/// <summary>
/// 立体声专项测试记录（对应 POST /api/stereo/test 与 GET /api/takeover/runs）。
/// </summary>
public sealed record StereoTestRunModel(
    long Id,
    string DeviceId,
    string DeviceName,
    string Outcome,
    string Detail,
    IReadOnlyList<string> Steps);

/// <summary>
/// 音乐闹钟模型（对应 GET /api/alarms）。
/// </summary>
public sealed record SpeakerAlarm(
    long Id,
    string Name,
    bool Enabled,
    string DeviceId,
    string DeviceName,
    int Hour,
    int Minute,
    string RepeatKind,
    string SourceKind,
    string SourceLabel,
    int Volume,
    bool RestoreVolume,
    bool Shuffle,
    string? NextRunSummary = null,
    string? ActiveStatus = null,
    int WeekdaysMask = 0b0111110,
    string EndMode = "duration",
    int EndValue = 30,
    string ConflictMode = "interrupt",
    bool FallbackTone = true,
    string SourceRef = "",
    bool CanEdit = true,
    string CreatedByName = "")
{
    public bool IsRinging => ActiveStatus == "ringing";
    public bool IsSnoozed => ActiveStatus == "snoozed";
}

/// <summary>
/// 音乐闹钟创建/更新草稿（1:1 对齐 Go AlarmDraft）。
/// </summary>
public sealed record AlarmDraftModel(
    string Name,
    bool Enabled,
    string DeviceId,
    int Hour,
    int Minute,
    string RepeatKind,
    int WeekdaysMask,
    string SourceKind,
    string SourceRef,
    string SourceLabel,
    bool Shuffle,
    string EndMode,
    int EndValue,
    int Volume,
    bool RestoreVolume,
    string ConflictMode,
    bool FallbackTone);

/// <summary>
/// AI 问答启用的目标音箱条目（对应 config.devices[]）。
/// </summary>
public sealed record AiTargetDevice(
    string Id,
    bool Continuous);

/// <summary>
/// AI 问答完整配置与状态（1:1 对齐 GET/PUT /api/ai-mode 的 { config, stream_ready }）。
/// </summary>
public sealed record AiModeConfig(
    bool Enabled,
    string Provider,
    string BaseUrl,
    string Model,
    string TriggerPhrase,
    string SystemPrompt,
    bool HasApiKey,
    string Identity = "你是 TrackFerry 的家庭语音助手。",
    bool WaitCue = true,
    bool MusicSkill = true,
    string SpeechKind = "xiaoai",
    string SpeechUrl = "",
    string SpeechModel = "",
    string SpeechVoice = "",
    string SpeechStyle = "",
    bool SpeechHasKey = false,
    string Fallback = "",
    IReadOnlyList<AiTargetDevice>? Devices = null,
    bool StreamReady = false,
    // 一句话提问的开头；null 是旧服务端没有这一项
    IReadOnlyList<string>? Triggers = null)
{
    // 表单每次都会重建列表，按内容比较。重新输入密钥也算修改。
    public bool HasChangesFrom(AiModeConfig original, bool newKey, bool newSpeechKey)
        => newKey || newSpeechKey ||
           (this with { Devices = original.Devices, Triggers = original.Triggers }) != original ||
           !(Devices ?? []).SequenceEqual(original.Devices ?? []) ||
           !(Triggers ?? []).SequenceEqual(original.Triggers ?? []);
}

/// <summary>
/// AI 问答历史记录条目（对应 GET /api/ai-mode/history）。
/// </summary>
public sealed record AiHistoryItem(
    long Id,
    string DeviceName,
    string Question,
    string Answer,
    string Model,
    int LatencyMs,
    DateTimeOffset CreatedAt);

/// <summary>
/// 实时流转节点（对应流转页每一步：听到 → 查曲库 → 查线上 → 静音接管 → 音箱取流 → 确认出声）。
/// </summary>
public sealed record FlowStageNode(
    string Key,
    string Label,
    string State,
    int DurationMs,
    string Detail,
    bool Asked = false,    // 真的去问过这一家
    bool Trouble = false); // 问了但出错、超时或要会员

/// <summary>
/// 一条完整的点歌流转记录（对应 /api/commands + /api/takeover/runs + SSE /api/live）。
/// </summary>
public sealed record CommandFlowRecord(
    string Id,
    string DeviceId,
    string DeviceName,
    string SpokenText,
    string IntentSummary,
    string Decision,
    string MatchedSource,
    string MatchedTitle,
    string MatchedArtist,
    string Outcome,
    int TotalMs,
    DateTimeOffset Timestamp,
    IReadOnlyList<FlowStageNode> Stages,
    string MatchedOrigin = "",
    string Replaces = "", // 同一次点播先前用的编号，合并时换掉那条
    FlowProgress? Progress = null,
    bool Auto = false, // 音箱自己接着放的，没有人点
    string ListName = "", // 从哪个列表放的，如 歌单“夜航”
    bool Cut = false, // 只用来断开连播，不显示
    bool Trial = false, // 试一句，不出声
    long AtMs = 0) // 说的是到这时为止的情况，用服务端的钟；0 是说不准，MaxValue 是不会再变
{
    /// <summary>列表里写在来源前面的那一句，和网页一致。</summary>
    public string From => Progress is not { Pushed: true } || Auto ? DeviceName
        : ListName.Length > 0 ? $"连播{ListName} {DeviceName}" : $"推送到{DeviceName}";
}

/// <summary>读一次历史的结果。接管记录和口令分两次读，Runs、Said 是各自读到了没有。</summary>
public sealed record FlowReading(IReadOnlyList<CommandFlowRecord> Items, bool Runs, bool Said);

/// <summary>流转列表里的一行。Chain 是收起来的一段连播的名字，InChain 是展开后的每一首，More 表示这段读满了还没到开头。</summary>
public sealed record FlowRow(string Key, CommandFlowRecord Flow, bool Selected = false, string Chain = "", bool Open = false, bool InChain = false, bool More = false)
{
    private const int Most = 100;

    /// <summary>点开一段连播时读这台音箱多少条。</summary>
    public const int Older = 500;

    private sealed class Group(string key, CommandFlowRecord first)
    {
        public string Key = key, List = first.ListName;
        public readonly List<CommandFlowRecord> Songs = [first];
        public bool Has(string? id) => Songs.Any(song => song.Id == id);
    }

    /// <summary>同一台音箱接连自动放的歌收成一组，中间有口令、手动点歌或换了来源就断开（对应网页 chain.ts）。</summary>
    private static List<Group> Groups(IReadOnlyList<CommandFlowRecord> flows)
    {
        // 接管可能晚于下一首连播。已有口令时，只按听到口令的时间断开
        var shown = flows.Where(flow => !flow.Cut).Select(flow => flow.Id).ToHashSet();
        var groups = new List<Group>();
        var chains = new Dictionary<string, Group>();
        foreach (var flow in flows)
        {
            if (flow.Cut && shown.Contains(flow.Id)) continue;
            // 刚开始的歌还没有来源，跟着相邻的走
            if (chains.TryGetValue(flow.DeviceId, out var chain) && flow.Auto && (flow.ListName.Length == 0 || chain.List.Length == 0 || flow.ListName == chain.List))
            {
                chain.Songs.Add(flow);
                if (chain.List.Length == 0) chain.List = flow.ListName;
                continue;
            }
            if (chains.Remove(flow.DeviceId)) chain!.Key = $"+{flow.Id}"; // 用这段之前的那条当名字，连播再往下走也不变
            if (flow.Cut) continue;
            var group = new Group(flow.Auto ? $"+{flow.DeviceId}" : flow.Id, flow);
            if (flow.Auto) chains[flow.DeviceId] = group;
            groups.Add(group);
        }
        return groups;
    }

    /// <summary>flows 从新到旧，opened 是展开的那段里的一首，older 是点开后读到的这台音箱更早的记录，只补进展开的那段。</summary>
    public static IReadOnlyList<FlowRow> Gather(IReadOnlyList<CommandFlowRecord> flows, string? opened = null, string? selected = null, IReadOnlyList<CommandFlowRecord>? older = null)
    {
        var rows = new List<FlowRow>();
        foreach (var group in Groups(flows).Take(Most))
        {
            var newest = group.Songs[0];
            var open = newest.Auto && group.Has(opened);
            var whole = group;
            if (open && older is { Count: > 0 })
            {
                var have = flows.Select(flow => flow.Id).ToHashSet();
                whole = Groups(flows.Concat(older.Where(flow => !have.Contains(flow.Id))).OrderByDescending(flow => flow.Timestamp).ToList()).FirstOrDefault(one => one.Has(opened)) ?? group;
            }
            rows.Add(new FlowRow(group.Key, newest, !open && group.Has(selected), newest.Auto ? "连播" + whole.List : "", open));
            if (!open) continue;
            rows.AddRange(whole.Songs.Select(song => new FlowRow(song.Id, song, song.Id == selected, InChain: true)));
            if (older?.Count >= Older && whole.Key == $"+{newest.DeviceId}") rows[^1] = rows[^1] with { More = true };
        }
        return rows;
    }

    /// <summary>把 rows 按 next 的 Key 增、删、移动成一样的顺序。本来就按顺序的不动，移走的还是原来那个对象。</summary>
    public static void Arrange<T>(IList<T> rows, IReadOnlyList<FlowRow> next, Func<T, string> key, Func<FlowRow, T> add)
    {
        var place = new Dictionary<string, int>();
        for (var i = 0; i < next.Count; i++) place.TryAdd(next[i].Key, i);
        int PlaceOf(int row) => place.GetValueOrDefault(key(rows[row]), -1);

        // 找出最长的一串已经按顺序的，其他的才移动
        var ends = new List<int>();
        var before = new int[rows.Count];
        for (var i = 0; i < rows.Count; i++)
        {
            if (PlaceOf(i) is < 0) continue;
            int low = 0, high = ends.Count;
            while (low < high)
            {
                var middle = (low + high) / 2;
                if (PlaceOf(ends[middle]) < PlaceOf(i)) low = middle + 1;
                else high = middle;
            }
            before[i] = low > 0 ? ends[low - 1] : -1;
            if (low == ends.Count) ends.Add(i);
            else ends[low] = i;
        }
        var stay = new HashSet<int>();
        for (var i = ends.Count > 0 ? ends[^1] : -1; i >= 0; i = before[i]) stay.Add(i);

        var moving = new Dictionary<string, T>();
        for (var i = rows.Count - 1; i >= 0; i--)
        {
            if (stay.Contains(i)) continue;
            moving[key(rows[i])] = rows[i];
            rows.RemoveAt(i);
        }
        for (var i = 0; i < next.Count; i++)
        {
            if (i < rows.Count && key(rows[i]) == next[i].Key) continue;
            rows.Insert(i, moving.Remove(next[i].Key, out var row) ? row : add(next[i]));
        }
    }
}

public sealed class FlowHistory
{
    private readonly List<CommandFlowRecord> _items = new();
    private readonly HashSet<string> _stale = new(); // 断线前还没走完的，等重连后补上结果
    public IReadOnlyList<CommandFlowRecord> Items => _items;

    /// <summary>实时连接断过：没走完的那些不再可信，先记下来。</summary>
    public void Interrupt() => _stale.UnionWith(_items.Where(item => item.Progress is { Open: true }).Select(item => item.Id));

    /// <summary>并入重新读到的历史。断线前没走完的换成历史里的结果，历史里已经找不到的去掉。</summary>
    public void Reload(FlowReading read)
    {
        foreach (var record in read.Items) Merge(record, historical: true);
        // 口令和接管记录分两次读，各自读到了才能说找不到
        bool Run(CommandFlowRecord item) => item.Cut || item.Progress is { Pushed: true } || item.Id.StartsWith("live-", StringComparison.Ordinal);
        _items.RemoveAll(item => _stale.Contains(item.Id) && (Run(item) ? read.Runs : read.Said) && _stale.Remove(item.Id));
    }

    /// <summary>实时来的这条是不是新的一次，要不要提示“有新的”。先问再 Merge。device 是正在看的音箱，空的表示全部。</summary>
    public bool IsNews(CommandFlowRecord record, string device = "")
    {
        if (record.Cut || device.Length > 0 && record.DeviceId.Length > 0 && record.DeviceId != device) return false;
        if (_items.Any(item => item.Id == record.Id || item.Id == record.Replaces)) return false;
        // 几台音箱的时间略有先后，不要求排在最上面；早就放完的不算
        return _items.Count == 0 || record.Timestamp > _items[0].Timestamp.AddSeconds(-30);
    }

    /// <summary>本机试一句的结果。连着服务器时实时消息会送来同一条，只有沙盒或没送到才由本机记下。</summary>
    public bool MergeTry(CommandFlowRecord flow, bool sandbox) => sandbox || Failed(flow) && !_items.Any(item => Arrived(item, flow)) ? Merge(flow) : false;

    private static bool Failed(CommandFlowRecord flow) => flow.Trial && flow.MatchedSource == "error";

    /// <summary>failed 这次其实送到了，只是没等到回答。</summary>
    private static bool Arrived(CommandFlowRecord flow, CommandFlowRecord failed) =>
        flow.Trial && !Failed(flow) && Failed(failed) && flow.SpokenText == failed.SpokenText && flow.Timestamp >= failed.Timestamp;

    /// <summary>口令已经排到读取范围之外时，从它的接管记录补上结果，原话和时间不变。</summary>
    private static CommandFlowRecord WithResult(CommandFlowRecord said, CommandFlowRecord run)
    {
        var ends = run.TotalMs > 0 ? (int)Math.Clamp((run.Timestamp - said.Timestamp).TotalMilliseconds + run.TotalMs, 0, int.MaxValue) : said.TotalMs;
        var before = said.Progress ?? new FlowProgress();
        var done = said with
        {
            Outcome = run.Outcome, TotalMs = ends, AtMs = run.AtMs,
            Progress = (run.Progress ?? new FlowProgress()) with { Pushed = false, HeardMs = before.HeardMs, LookupMs = before.LookupMs, CoverUrl = run.Progress?.CoverUrl ?? before.CoverUrl },
        };
        return run.MatchedTitle.Length == 0 ? done : done with { MatchedSource = run.MatchedSource, MatchedTitle = run.MatchedTitle, MatchedArtist = run.MatchedArtist, MatchedOrigin = run.MatchedOrigin };
    }

    public bool Merge(CommandFlowRecord record, bool historical = false)
    {
        if (record.Replaces.Length > 0) _items.RemoveAll(item => item.Id == record.Replaces);
        _stale.Remove(record.Replaces);
        _items.RemoveAll(item => Arrived(record, item));
        var stale = _stale.Remove(record.Id);
        var index = _items.FindIndex(item => item.Id == record.Id);
        if (index >= 0)
        {
            var previous = _items[index];
            if (record.Cut && !previous.Cut) record = WithResult(previous, record); // 同一条口令只留一条
            var spoken = previous.Cut && !record.Cut;
            if (!historical && !spoken)
            {
                _items[index] = record;
                return (previous with { Stages = record.Stages, AtMs = record.AtMs }) != record || !previous.Stages.SequenceEqual(record.Stages);
            }
            // 接管成功时服务端就写了结束时间，歌还在放，所以历史说结束了也要比实时消息新才算
            var ended = previous.Progress is { Open: true } && record.Progress is not { Open: true } && record.AtMs > previous.AtMs;
            if (!spoken && !stale && !ended) return false;
            _items.RemoveAt(index);
        }
        var before = _items.FindIndex(item => item.Timestamp <= record.Timestamp);
        _items.Insert(before < 0 ? _items.Count : before, record);
        // 每台音箱的连播和其他各留 500 条，和展开时读取的一样多，互不挤掉
        bool Alike(CommandFlowRecord item) => item.Auto == record.Auto && item.DeviceId == record.DeviceId;
        if (_items.Count(Alike) > 500) _items.RemoveAt(_items.FindLastIndex(Alike));
        return true;
    }
}

/// <summary>
/// 已配对的 Android TV 设备（合并 GET /api/tv/devices 与 GET /api/tv/outputs）。
/// </summary>
public sealed record TvPairedDevice(
    string Id,
    string Name,
    bool Online,
    string PairedAt,
    string Phase,
    string? CurrentTitle,
    string? CurrentArtist,
    int Volume,
    string PlayMode);

/// <summary>
/// 局域网 DLNA / Chromecast 投放设备（对应 GET /api/cast）。
/// </summary>
public sealed record CastOutputDevice(
    string Id,
    string Name,
    string Kind,
    string Model,
    bool Enabled,
    bool Present,
    bool Online);

/// <summary>
/// 缺歌清单条目（对应 GET /api/library/missing 的 songs[]）。
/// </summary>
public sealed record MissingTrackItem(
    string Id,
    string Title,
    string Artist,
    string RequestedBy,
    int RequestCount,
    DateTimeOffset LastRequestedAt,
    string Reason);

/// <summary>
/// 曲库来源配置项（飞牛 / Navidrome / Jellyfin / Emby / 音乐文件夹）。
/// </summary>
public sealed record LibrarySourceItem(
    string Id,
    string Kind,
    string Name,
    string Endpoint,
    bool Enabled,
    int Order,
    int TrackCount,
    string StatusText);

/// <summary>
/// 线上找歌源配置项（酷我 / 酷狗 / 咪咕 / 网易云 / Subsonic）。
/// </summary>
public sealed record OnlineSourceItem(
    string Id,
    string Name,
    bool Enabled,
    int Order,
    bool AccountLinked,
    string StatusText,
    int OkCount = 0,
    int FailedCount = 0,
    int LastMs = 0,
    string? LastError = null);

/// <summary>
/// 事件推送目标（Webhook / 钉钉 / 飞书 / 企业微信 / Slack / Discord / Telegram）。
/// </summary>
public sealed record WebhookTargetItem(
    string Id,
    string Name,
    string Provider,
    string TargetUrl,
    bool Enabled,
    IReadOnlyList<string> Events,
    string? LastResult = null,
    string? Keyword = null,
    bool HasSigningSecret = false,
    string? ChatId = null,
    int? ThreadId = null,
    string? Secret = null,
    IReadOnlyList<string>? RecentHistory = null,
    string? RawUrl = null,
    IReadOnlyDictionary<string, string>? Templates = null);

/// <summary>
/// 听歌识别设置（1:1 对齐 GET/PUT /api/listening）。
/// </summary>
public sealed record ListeningSettings(
    bool Listen,
    int IntervalMs,
    bool Idle,
    int IdleMs,
    int QuietMin,
    bool Sleep,
    string SleepFrom,
    string SleepTo,
    bool Together,
    string? ClockZone = null,
    int? ClockOffsetMin = null);

/// <summary>
/// 连续播放设置（1:1 对齐 GET/PUT /api/playing）。
/// </summary>
public sealed record PlayingSettings(
    bool Single,
    string Pool,
    int Hours);

/// <summary>
/// 转存设置（1:1 对齐 GET/PUT /api/acquire/settings 的 13 字段）。
/// </summary>
public sealed record AcquireSettingsModel(
    bool AutoFavorite,
    bool AutoPlaylist,
    bool AutoScan,
    string Place,
    string Subdir,
    string Layout,
    string PreferQuality,
    string DuplicatePolicy,
    bool EmbedTags,
    bool EmbedCover,
    bool EmbedLyrics,
    bool Lrc,
    bool SaveAlbumCover);

public sealed record AcquirePlaceItem(
    string Id,
    string Label,
    string Root,
    string Says,
    bool Mounted,
    bool Writable,
    long? FreeBytes);

public sealed record AcquireOverviewModel(
    AcquireSettingsModel Settings,
    bool Ready,
    bool Mounted,
    bool Writable,
    string EffectiveDir,
    string CurrentPlace,
    IReadOnlyList<AcquirePlaceItem> Places,
    int DownloadedFiles,
    long DownloadedBytes,
    bool Scanning,
    string? Error);

/// <summary>
/// 歌曲热评设置（1:1 对齐 GET/PUT /api/comments/settings）。
/// </summary>
public sealed record CommentsSettingsModel(
    bool On,
    bool Covers);

/// <summary>
/// 存储占用分项（1:1 对齐 GET /api/storage）。
/// </summary>
public sealed record StoragePartItem(
    string Kind,
    string Path,
    long Bytes,
    int Files,
    bool Clearable,
    string Place,
    bool Movable);

public sealed record StorageOverviewModel(
    string DataDir,
    long? DataFreeBytes,
    string? CacheDir,
    string? CacheBy,
    long? CacheFreeBytes,
    bool Packaged,
    int LimitMb,
    long UsedBytes,
    bool SongsOn,
    long SongsBytes,
    int SongsCount,
    string TranscodePlace,
    bool TranscodeCanCache,
    string SongsPlace,
    bool SongsCanCache,
    IReadOnlyList<StoragePartItem> Parts,
    long? DataDiskBytes = null,
    long? CacheDiskBytes = null,
    IReadOnlyDictionary<string, (int Songs, long Bytes)>? SongsBySource = null,
    string? SongsLastPruneSummary = null);

/// <summary>
/// 飞牛音乐连接状态（对应 GET /api/feiniu）。
/// </summary>
public sealed record FeiniuServerStatus(
    bool Linked,
    bool NeedsCode,
    string BaseUrl,
    string User,
    string ServerName,
    string Version,
    bool Expired,
    string? Error,
    string SuggestedUrl);

/// <summary>
/// 局域网发现到的飞牛服务器（对应 GET /api/feiniu/discover）。
/// </summary>
public sealed record FeiniuDiscoveredServer(
    string BaseUrl,
    string Name,
    string Version,
    bool Gate);

/// <summary>
/// 媒体曲库服务器状态（Navidrome / Jellyfin / Emby，对应 GET /api/library/servers）。
/// </summary>
public sealed record MediaServerStatus(
    string Kind,
    string Name,
    bool Linked,
    bool Ready,
    string Url,
    string User,
    bool UsesKey,
    string ServerName,
    string ServerVersion,
    string? Error,
    bool Enabled = false);

/// <summary>
/// 外接 Subsonic 音乐服务器（对应 GET /api/sources/subsonic）。
/// </summary>
public sealed record SubsonicServerItem(
    string Id,
    string Source,
    string Name,
    string Url,
    string User,
    string Type,
    bool Keep,
    bool KeepMp3,
    bool CastMp3,
    bool Enabled,
    string StatusText,
    string? BadgeDataUrl = null,
    int SongCount = 0);

public sealed record SubsonicProbeStep(
    string Step,
    bool Ok,
    string Detail);

public sealed record SubsonicProbeReport(
    bool Ok,
    string? Error,
    IReadOnlyList<SubsonicProbeStep> Steps);

public sealed record ConfigBackupSubUrlRef(
    string Id,
    string Name,
    string Url);

public sealed record UpdatePollStatusModel(
    string CurrentVersion,
    string LatestVersion,
    bool Newer,
    bool Installing,
    string? Phase,
    long DoneBytes,
    long TotalBytes,
    string? InstallError,
    string? FailedVersion);

/// <summary>
/// 服务端运行日志条目（对应 GET /api/logs 与 SSE /api/logs/stream）。
/// </summary>
public sealed record LogEntryItem(
    long Seq,
    string Time,
    string Level,
    string Topic,
    string Message,
    string? AttrsSummary = null);

public sealed record LogQueryResultModel(
    IReadOnlyList<LogEntryItem> Items,
    IReadOnlyList<string> Topics);

public sealed record ConfigExportOptionsModel(
    bool Settings = true,
    bool Devices = true,
    bool Subsonic = true,
    bool Alarms = true,
    bool Credentials = false);

/// <summary>
/// 远端设备（小爱音箱 / Android TV / DLNA）实时播放快照与队列。
/// </summary>
public sealed record RemotePlaybackSnapshotModel(
    bool Active,
    string? Title,
    string? Artist,
    bool IsPlaying,
    long PositionMs,
    long DurationMs,
    int Volume,
    IReadOnlyList<TrackItem> Queue,
    /// <summary>Queue 里正在放的那首；-1 表示不知道，按歌名找。</summary>
    int CurrentIndex = -1,
    /// <summary>与 Queue 一一对应：音箱队列里那一格（点它就让音箱跳过去）；正在放的那首为 null。</summary>
    IReadOnlyList<RemoteQueuePick?>? Picks = null,
    string? Revision = null,
    string? Entry = null,
    long RunId = 0,
    string? PlaylistId = null,
    /// <summary>音箱整个列表多少首（/queue 的 total）；-1 表示就是 Queue 的长度。</summary>
    int Total = -1,
    /// <summary>音箱「接下来」里还没读回来的首数（/queue 的 left）。</summary>
    int Left = 0,
    /// <summary>这串歌怎么来的（/queue 的 about）：谁在哪放起来的、为什么这个顺序。</summary>
    ListAboutModel? About = null,
    /// <summary>false：音箱的列表太长，这里只有其中一段，不能拿它当整份接到别处。</summary>
    bool Whole = true);

/// <summary>音箱队列里的一格（GET /api/devices/{id}/queue 的 wish / at / id）。</summary>
public sealed record RemoteQueuePick(long Wish, int At, long Id);

/// <summary>
/// 转存任务队列条目（对应 GET /api/acquire/tasks）。
/// </summary>
public sealed record AcquireTaskItemModel(
    string Id,
    string Title,
    string Artist,
    string State,
    string? Error = null);

/// <summary>
/// 音箱取歌地址回连测试结果（对应 POST /api/public-url/check）。
/// </summary>
public sealed record PublicUrlCheckResult(
    bool Ok,
    string Url,
    string? Why,
    int? Status,
    string? Detail,
    int Ms);

/// <summary>
/// 配置备份导入预览/结果（对应 POST /api/config/import）。
/// </summary>
public sealed record ConfigImportReportModel(
    bool DryRun,
    int AppliedSettings,
    IReadOnlyList<string> AppliedDevices,
    IReadOnlyList<string> SkippedDevices,
    IReadOnlyList<string> ImportedAlarms,
    bool HasCredentials,
    IReadOnlyList<string> CredentialItems,
    bool RestartRecommended,
    IReadOnlyList<string>? AppliedSubsonic = null,
    IReadOnlyList<string>? PendingSubsonic = null,
    IReadOnlyList<string>? SkippedSettings = null,
    IReadOnlyList<string>? SkippedAlarms = null,
    IReadOnlyList<string>? RestoredCreds = null,
    IReadOnlyDictionary<string, string>? SubsonicUrls = null,
    IReadOnlyList<ConfigBackupSubUrlRef>? SubsonicUrlRefs = null);

/// <summary>
/// 服务端全量管理概览快照（用于设置页统一呈现与保存，所有字段均来自服务端真实端点）。
/// </summary>
public sealed record ServerSettingsSnapshot(
    XiaomiAccountStatus Xiaomi,
    IReadOnlyList<LibrarySourceItem> LibrarySources,
    IReadOnlyList<OnlineSourceItem> OnlineSources,
    IReadOnlyList<WebhookTargetItem> Webhooks,
    string PublicBaseUrl,
    int CacheLimitGb,
    double CacheUsedGb,
    bool AutoCacheOnline,
    bool HomeAssistantEnabled,
    int HomeAssistantConnected,
    string CurrentVersion,
    string LatestVersion,
    bool HasUpdate,
    int CacheLimitMb = 4096,
    bool HomeAssistantHasToken = false,
    string ListsHome = "local",
    bool ListsHasServer = false,
    string OnlineQuality = "high",
    bool CastMp3 = false,
    bool FfmpegAvailable = true,
    bool FillMetaOn = false,
    int EveryMinutes = 360,
    bool FolderEnabled = false,
    bool FolderAllowed = true,
    string? FolderWhy = null,
    string? FolderPath = null,
    bool FolderReadOnly = false,
    bool FeiniuEnabled = false,
    FeiniuServerStatus? Feiniu = null,
    IReadOnlyList<MediaServerStatus>? MediaServers = null,
    IReadOnlyList<SubsonicServerItem>? SubsonicServers = null,
    ListeningSettings? Listening = null,
    PlayingSettings? Playing = null,
    AcquireOverviewModel? Acquire = null,
    CommentsSettingsModel? Comments = null,
    StorageOverviewModel? Storage = null,
    string DeviceName = "",
    string UpdateProxy = "",
    string? UpdateNotes = null,
    bool NeteaseLinked = false,
    string? NeteaseName = null,
    bool NeteaseVip = false,
    bool NeteasePreferVip = true,
    bool UpdatePackaged = false,
    bool UpdateEarly = false,
    bool UpdateInstallable = false,
    string UpdateImage = "",
    string? UpdatePublishedAt = null,
    string? UpdateReleaseUrl = null,
    string? UpdateFailedVersion = null,
    string? UpdateInstallStage = null,
    int UpdateInstallPercent = 0,
    string? UpdateInstallError = null,
    bool FolderEmpty = false,
    string? FolderEmptySince = null,
    int LibrarySkippedCount = 0,
    IReadOnlyList<string>? WebhookAllResults = null,
    IReadOnlyList<string>? WebhookAvailableEvents = null,
    /// <summary>取歌地址从哪来：page 在设置里填的、config 安装时写的、空串还没有。</summary>
    string PublicUrlFrom = "",
    /// <summary>安装时写的地址（TRACKFERRY_URL），「恢复安装地址」会回到它。</summary>
    string PublicUrlConfig = "",
    bool LibraryReported = false,
    MusicFolderState? MusicFolders = null);

/// <summary>曲库读的一个文件夹。Error：missing 找不到、denied 没权限、empty 是空的。</summary>
public sealed record MusicFolder(string Name, string Path, string Error = "")
{
    public string Trouble => Error switch
    {
        "missing" => "现在找不到，歌先留着",
        "denied" => "没有读取权限",
        "empty" => "是空的",
        _ => Error
    };
}

/// <summary>曲库读的全部文件夹；旧服务端没有这一项时是 null。Main 为空表示没有主文件夹。</summary>
public sealed record MusicFolderState(string Main, IReadOnlyList<MusicFolder> Extras, bool Packaged);

/// <summary>选文件夹时某一层的内容。Dir 为空是最上层。</summary>
public sealed record MusicFolderBrowse(
    string Dir, string Parent, IReadOnlyList<MusicFolder> Dirs, IReadOnlyList<MusicFolder> Authorized);

/// <summary>
/// 语音口令百科分类条目（「怎么说」页面）。
/// </summary>
public sealed record VoiceCommandGuide(
    string Category,
    string Description,
    IReadOnlyList<string> Examples);

/// <summary>
/// 同路人赞赏条目（1:1 对齐 Go GET /api/about/funding 的 Partner 结构，金额单位：分）。
/// </summary>
public sealed record PartnerRecord(
    int Id,
    string Name,
    string? AvatarUrl,
    string? Message,
    int AmountFen,
    int Count,
    string FirstAt,
    string LastAt)
{
    public static bool IsFounder(int boarded) => boarded is >= 1 and <= 50;
}

/// <summary>
/// 赞赏进度与同路人清单（1:1 对齐 Go GET /api/about/funding）。
/// </summary>
public sealed record FundingInfo(
    int RaisedFen,
    int Backers,
    string Updated,
    string? Note,
    string From,
    IReadOnlyList<PartnerRecord> Partners,
    IReadOnlyList<FundingGoal>? Goals = null);

/// <summary>
/// 赞赏的一档目标（金额单位：元）。改过的目标带 Was（原定金额，划掉显示）和 Why（为什么改）。
/// </summary>
public sealed record FundingGoal(
    double At,
    string Title,
    string? Detail,
    double Was = 0,
    string? Why = null);

/// <summary>和 funding/funding.go 的 Builtin() 一致：服务端从没读到过进度时显示的档位。</summary>
public static class FundingGoals
{
    public static readonly IReadOnlyList<FundingGoal> Builtin = new[]
    {
        new FundingGoal(500, "安卓 + Windows 原生端", "原生播放、通知栏和锁屏控制、后台不掉线；Windows 桌面端同步开工"),
        new FundingGoal(3000, "iOS + Mac 原生端", "原生播放、锁屏与灵动岛；Mac 桌面端同步开工", 1000,
            "原定 ¥1,000 是做安卓前拍脑袋定的。真做起来：苹果年费、测试真机、四端一起维护，咖啡和头发都在超支。只好厚着脸皮改一改，见谅～"),
    };
}

/// <summary>
/// 统一操作结果反馈。
/// </summary>
public sealed record ApiActionResult(bool Ok, string Message);

public sealed record TvPairResult(bool Ok, string Message, bool PasswordRequired = false, bool RenameFailed = false);

/// <summary>
/// 榜单平台摘要（对应 GET /api/charts）。
/// </summary>
public sealed record ChartPlatformInfo(
    string Key,
    string Name,
    bool Plays,
    IReadOnlyList<ChartMetaInfo> Charts);

public sealed record ChartMetaInfo(
    string Platform,
    string Key,
    string Title);

public sealed record ChartDetailInfo(
    string Platform,
    string Key,
    string Title,
    string? CoverId,
    int TotalCount,
    int LibraryCount,
    int OnlineCount,
    string? Error);

/// <summary>
/// 服务端统一界面形象配置（对应 GET/PUT /api/brand）。
/// </summary>
public sealed record BrandConfigModel(
    string Preset,
    bool Custom,
    long Version,
    string? ImageUrl,
    string? MarkUrl);

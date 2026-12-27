using System.Text.Json;

namespace TrackFerry.CoreBridge.Models;

public sealed record AlarmSourceOption(string Kind, string RefJson, string Label, string? Display = null)
{
    public string Category => Kind == "online" ? "track" : Kind;

    public static AlarmSourceOption FromSong(TrackItem track, bool online)
    {
        var title = track.Title;
        var artist = track.ArtistName;
        var label = string.IsNullOrWhiteSpace(artist) ? title : $"{title} - {artist}";
        var album = string.IsNullOrWhiteSpace(track.AlbumTitle) ? "" : $" · {track.AlbumTitle}";
        if (!online && long.TryParse(track.Id, out var id) && id > 0)
        {
            var json = JsonSerializer.Serialize(new { track_id = id, title, artist });
            return new("track", json, label, $"曲库 · {label}{album}");
        }
        var key = track.Id.StartsWith("online:", StringComparison.OrdinalIgnoreCase) ? track.Id[7..] : track.Id;
        var reference = JsonSerializer.Serialize(new { source = track.EffectiveSourceKey, key, title, artist });
        return new("online", reference, $"{label}（{track.SourceTag}）", $"{track.SourceTag} · {label}{album}");
    }

    // 只用标识匹配候选。保存时仍用完整的原引用，包括在线单曲的额外字段。
    internal (string? Platform, string? Id) Identity()
    {
        try
        {
            using var doc = JsonDocument.Parse(RefJson);
            var root = doc.RootElement;
            string? Field(string name) => root.ValueKind == JsonValueKind.Object &&
                root.TryGetProperty(name, out var value) && value.ValueKind is JsonValueKind.String or JsonValueKind.Number
                ? value.ToString() : null;
            return Kind switch
            {
                "list" => (null, Field("list_id")),
                "chart" => (Field("platform"), Field("chart_key")),
                "track" => (null, Field("track_id")),
                "online" => (Field("source"), Field("key")),
                _ => default
            };
        }
        catch (JsonException) { return default; }
    }
}

public sealed class AlarmSourceOptions
{
    private int _version;
    public bool Loading { get; private set; }
    public IReadOnlyList<AlarmSourceOption> Items { get; private set; } = [];
    public int SelectedIndex { get; private set; } = -1;

    public int BeginLoad()
    {
        Loading = true;
        Items = [];
        SelectedIndex = -1;
        return ++_version;
    }

    public bool Complete(int version, List<AlarmSourceOption> choices, AlarmSourceOption? original)
    {
        if (version != _version) return false;
        if (original is not null)
        {
            var key = original.Identity();
            var index = string.IsNullOrEmpty(key.Id) ? -1 : choices.FindIndex(c => c.Kind == original.Kind && c.Identity() == key);
            if (index < 0)
            {
                index = choices.Count;
                choices.Add(original);
            }
            else choices[index] = original;
            SelectedIndex = index;
        }
        else SelectedIndex = choices.Count == 0 ? -1 : 0;
        Items = choices;
        Loading = false;
        return true;
    }
}

/// <summary>搜索与核验共用一轮选择，换词、换歌或重置表单均使旧回调失效。</summary>
public sealed class AlarmSongSelection
{
    private int _version;
    public AlarmSourceOption? Ready { get; private set; }

    public void Reset(AlarmSourceOption? original)
    {
        ++_version;
        Ready = original?.Category == "track" ? original : null;
    }

    public int BeginSearch() => ++_version;
    public bool IsCurrent(int version) => version == _version;

    public async Task<ApiActionResult?> SelectAsync(AlarmSourceOption song, Func<string, Task<ApiActionResult>> prepare)
    {
        var version = ++_version;
        Ready = null;
        ApiActionResult result;
        try
        {
            result = song.Kind == "track" ? new(true, "曲库曲目已就绪") : await prepare(song.RefJson);
        }
        catch (Exception ex) { result = new(false, ex.Message); }
        if (!IsCurrent(version)) return null;
        if (result.Ok) Ready = song;
        return result;
    }
}

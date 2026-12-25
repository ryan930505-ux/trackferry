using System.Text.Json;

namespace TrackFerry.CoreBridge.Models;

public sealed record AlarmSourceOption(string Kind, string RefJson, string Label, string? Display = null)
{
    public string Category => Kind == "online" ? "track" : Kind;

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

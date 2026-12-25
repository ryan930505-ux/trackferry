using System.Globalization;
using System.Text.Json;
using System.Text.RegularExpressions;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Native;

namespace TrackFerry.CoreBridge.Lyrics;

/// <summary>
/// LRC 与增强逐字卡拉 OK (`<mm:ss.xx>`) 双语歌词解析器。
/// </summary>
public static partial class LrcParser
{
    private static bool _native = TfCoreNative.IsAvailable;

    [GeneratedRegex(@"\[(\d{1,4}):(\d{2})(?:[\.:](\d{1,3}))?\]", RegexOptions.Compiled)]
    private static partial Regex LineTimeRegex();

    [GeneratedRegex(@"<(\d{1,4}):(\d{2})(?:[\.:](\d{1,3}))?>([^<]*)", RegexOptions.Compiled)]
    private static partial Regex WordTimeRegex();

    [GeneratedRegex(@"^\[offset:([+-]?\d+)\]$", RegexOptions.IgnoreCase | RegexOptions.Compiled)]
    private static partial Regex OffsetTagRegex();

    [GeneratedRegex(@"^\[\s*[a-zA-Z]+\s*:.*\]$", RegexOptions.Compiled)]
    private static partial Regex MetaTagRegex();

    /// <summary>
    /// 解析原始主歌词 LRC 与可选双语翻译 LRC，合并同时间戳译文并补齐结束时间。
    /// </summary>
    public static LyricDocument Parse(
        string trackId,
        string? rawLrc,
        string? translationLrc = null,
        int userOffsetMs = 0,
        bool isInstrumental = false)
    {
        if (isInstrumental || string.IsNullOrWhiteSpace(rawLrc))
        {
            return new LyricDocument(trackId, true, false, userOffsetMs, Array.Empty<LyricLine>());
        }

        if (_native)
        {
            try { return ParseNative(trackId, rawLrc, translationLrc, userOffsetMs); }
            catch (Exception error) when (error is EntryPointNotFoundException or DllNotFoundException or JsonException or InvalidOperationException or KeyNotFoundException or OverflowException)
            {
                System.Diagnostics.Trace.TraceWarning("tf-core lyrics bridge failed: {0}", error.GetType().Name);
                return new LyricDocument(trackId, true, false, userOffsetMs, Array.Empty<LyricLine>());
            }
        }

        var embeddedOffsetMs = 0;
        var parsedEntries = new List<(TimeSpan Time, string Text, List<(TimeSpan Start, string Word)> Words)>();
        var anyWordTiming = false;
        var markedEnds = new List<TimeSpan>(); // 只有时间、没有字的行：上一句唱到这里为止

        foreach (var rawLine in rawLrc.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries))
        {
            var trimmed = rawLine.Trim();
            var offsetMatch = OffsetTagRegex().Match(trimmed);
            if (offsetMatch.Success && int.TryParse(offsetMatch.Groups[1].Value, out var parsedOffset))
            {
                embeddedOffsetMs = parsedOffset;
                continue;
            }

            var timeMatches = LineTimeRegex().Matches(trimmed);
            if (timeMatches.Count == 0)
            {
                continue;
            }

            var lastMatch = timeMatches[^1];
            var body = trimmed[(lastMatch.Index + lastMatch.Length)..].Trim();
            if (string.IsNullOrEmpty(body))
            {
                markedEnds.AddRange(timeMatches.Select(match =>
                    ParseTimestamp(match.Groups[1].Value, match.Groups[2].Value, match.Groups[3].Value)));
                continue;
            }

            // 检测增强逐字标记 <mm:ss.xx>
            var wordMatches = WordTimeRegex().Matches(body);
            var wordList = new List<(TimeSpan Start, string Word)>();
            string plainText;
            if (wordMatches.Count > 0)
            {
                anyWordTiming = true;
                var prefix = body[..wordMatches[0].Index];
                var pieces = new List<(TimeSpan Start, string Text)>();
                if (prefix.Length > 0)
                    pieces.Add((ParseTimestamp(lastMatch.Groups[1].Value, lastMatch.Groups[2].Value, lastMatch.Groups[3].Value), prefix));
                foreach (Match wm in wordMatches)
                {
                    var wt = ParseTimestamp(wm.Groups[1].Value, wm.Groups[2].Value, wm.Groups[3].Value);
                    // 空标记也留着：它是前一个字的结束时间
                    pieces.Add((wt, wm.Groups[4].Value));
                }
                for (var p = 0; p < pieces.Count; p++)
                {
                    var trimmedStart = pieces[p].Text.TrimStart();
                    pieces[p] = (pieces[p].Start, trimmedStart);
                    if (trimmedStart.Length > 0) break;
                }
                for (var p = pieces.Count - 1; p >= 0; p--)
                {
                    var trimmedEnd = pieces[p].Text.TrimEnd();
                    pieces[p] = (pieces[p].Start, trimmedEnd);
                    if (trimmedEnd.Length > 0) break;
                }
                wordList = pieces;
                plainText = string.Concat(pieces.Select(piece => piece.Text));
            }
            else
            {
                plainText = body;
            }

            // 字的时间是绝对时间，一行重复几次时只对得上其中一次
            if (timeMatches.Count > 1) wordList.Clear();
            foreach (Match tm in timeMatches)
            {
                var lineTime = ParseTimestamp(tm.Groups[1].Value, tm.Groups[2].Value, tm.Groups[3].Value);
                parsedEntries.Add((lineTime, plainText, wordList));
            }
        }

        if (parsedEntries.Count == 0)
        {
            var plainLines = new List<LyricLine>();
            foreach (var rawLine in rawLrc.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries))
            {
                var trimmed = rawLine.Trim();
                if (trimmed.Length == 0 || MetaTagRegex().IsMatch(trimmed)) continue;
                plainLines.Add(new LyricLine(
                    TimeSpan.FromMilliseconds(-1),
                    TimeSpan.FromMilliseconds(-1),
                    trimmed,
                    null,
                    Array.Empty<LyricWord>()));
            }
            return new LyricDocument(trackId, plainLines.Count == 0, false, userOffsetMs, plainLines);
        }

        // 合并同一时间戳的多行（第二行及以后放入译文，用换行分隔并去重）
        var grouped = new SortedDictionary<TimeSpan, (string Text, List<(TimeSpan Start, string Word)> Words, List<string> Extras)>();
        foreach (var entry in parsedEntries)
        {
            if (grouped.TryGetValue(entry.Time, out var existing))
            {
                if (!string.IsNullOrEmpty(entry.Text) &&
                    existing.Text != entry.Text &&
                    !existing.Extras.Contains(entry.Text))
                {
                    existing.Extras.Add(entry.Text);
                }
            }
            else
            {
                grouped[entry.Time] = (entry.Text, entry.Words, new List<string>());
            }
        }

        var ordered = grouped.ToList();
        // 解析译文映射表（容差 150ms 内视为同句译文）
        var translations = ParseSimpleMap(translationLrc);
        var finalLines = new List<LyricLine>(ordered.Count);

        for (var i = 0; i < ordered.Count; i++)
        {
            var time = ordered[i].Key;
            var entry = ordered[i].Value;
            var inlineTrans = entry.Extras.Count > 0 ? string.Join("\n", entry.Extras) : null;
            var translation = FindClosestTranslation(translations, time) ?? inlineTrans;
            var endTime = SungEnd(time, i + 1 < ordered.Count ? ordered[i + 1].Key : null,
                entry.Text.Length + (translation is null ? 0 : 1 + translation.Length), markedEnds);

            var words = new List<LyricWord>(entry.Words.Count);
            var previous = time;
            for (var w = 0; w < entry.Words.Count; w++)
            {
                var wStart = entry.Words[w].Start > previous ? entry.Words[w].Start : previous;
                previous = wStart;
                if (entry.Words[w].Word.Length == 0) continue;
                var wEnd = w + 1 < entry.Words.Count ? entry.Words[w + 1].Start : endTime;
                words.Add(new LyricWord(wStart, wEnd, entry.Words[w].Word));
            }
            finalLines.Add(new LyricLine(time, endTime, entry.Text, translation, words));
        }

        if (embeddedOffsetMs != 0)
        {
            TimeSpan Shift(TimeSpan value)
            {
                var shifted = value - TimeSpan.FromMilliseconds(embeddedOffsetMs);
                return shifted < TimeSpan.Zero ? TimeSpan.Zero : shifted;
            }
            finalLines = finalLines.Select(line => line with
            {
                StartTime = Shift(line.StartTime),
                EndTime = Shift(line.EndTime),
                Words = line.Words.Select(word => word with
                {
                    StartTime = Shift(word.StartTime),
                    EndTime = Shift(word.EndTime),
                }).ToArray(),
            }).ToList();
        }

        return new LyricDocument(trackId, false, anyWordTiming, userOffsetMs, finalLines);
    }

    /// <summary>一行唱到什么时候：有标记用标记，否则到下一行，长间奏里不会一直拖着（与核心和网页一致）。</summary>
    private static TimeSpan SungEnd(TimeSpan start, TimeSpan? next, int units, List<TimeSpan> markedEnds)
    {
        var marked = markedEnds.Where(end => end > start && (next is null || end < next)).DefaultIfEmpty().Min();
        var span = marked > start
            ? Math.Max(400, (marked - start).TotalMilliseconds)
            : Math.Clamp(next is { } following ? (following - start).TotalMilliseconds : 4000, 400, 600 + Math.Max(1, units) * 420);
        return start + TimeSpan.FromMilliseconds(span);
    }

    /// <summary>
    /// 桌面歌词等固定单行副标题位置，只取多行译文的最后一行（通常为中文译文）。
    /// </summary>
    public static string? LastTranslationLine(string? translation)
    {
        if (string.IsNullOrWhiteSpace(translation)) return null;
        var parts = translation.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
        return parts.Length > 0 ? parts[^1] : null;
    }

    private static LyricDocument ParseNative(string trackId, string rawLrc, string? translation, int userOffset)
    {
        var request = new { id = trackId, lrc = rawLrc, translation, bake_offset = true, user_offset = userOffset };
        var pointer = TfCoreNative.tf_lyrics_parse(JsonSerializer.Serialize(request));
        using var result = JsonDocument.Parse(TfCoreNative.ConsumeJsonString(pointer));
        var data = result.RootElement.GetProperty("data");
        var lines = data.GetProperty("lines").EnumerateArray().Select(line =>
        {
            var words = line.GetProperty("words").EnumerateArray().Select(word => new LyricWord(
                TimeSpan.FromMilliseconds(word.GetProperty("start_ms").GetInt64()),
                TimeSpan.FromMilliseconds(word.GetProperty("end_ms").GetInt64()),
                word.GetProperty("text").GetString() ?? "")).ToArray();
            return new LyricLine(
                TimeSpan.FromMilliseconds(line.GetProperty("start_ms").GetInt64()),
                TimeSpan.FromMilliseconds(line.GetProperty("end_ms").GetInt64()),
                line.GetProperty("text").GetString() ?? "",
                line.GetProperty("translation").GetString(),
                words);
        }).ToList();
        foreach (var line in data.GetProperty("plain_lines").EnumerateArray())
            lines.Add(new LyricLine(TimeSpan.FromMilliseconds(-1), TimeSpan.FromMilliseconds(-1),
                line.GetString() ?? "", null, Array.Empty<LyricWord>()));
        return new LyricDocument(trackId, data.GetProperty("is_instrumental").GetBoolean(),
            data.GetProperty("is_word_timed").GetBoolean(),
            (int)Math.Clamp(data.GetProperty("offset_ms").GetInt64(), int.MinValue, int.MaxValue), lines);
    }

    /// <summary>
    /// 根据当前播放时刻与偏移量二分查找当前激活的歌词行索引（-1 表示尚未开始）。
    /// </summary>
    public static int FindActiveLineIndex(LyricDocument doc, TimeSpan position)
    {
        if (doc.Lines.Count == 0 || doc.Lines[0].StartTime < TimeSpan.Zero) return -1;

        var adjusted = position + TimeSpan.FromMilliseconds(doc.OffsetMs);
        if (adjusted < doc.Lines[0].StartTime) return -1;

        var lo = 0;
        var hi = doc.Lines.Count - 1;
        var result = 0;

        while (lo <= hi)
        {
            var mid = lo + ((hi - lo) / 2);
            if (doc.Lines[mid].StartTime <= adjusted)
            {
                result = mid;
                lo = mid + 1;
            }
            else
            {
                hi = mid - 1;
            }
        }
        return result;
    }

    /// <summary>
    /// 这一行唱到了哪里（0.0 ~ 1.0，按显示宽度算）：有逐字时间就跟着字走，停顿时停住；没有就整句匀速。
    /// </summary>
    public static double ComputeLineProgress(LyricLine line, TimeSpan position, int offsetMs)
    {
        var adjusted = position + TimeSpan.FromMilliseconds(offsetMs);
        if (line.Words.Count == 0)
        {
            var lineSpan = Math.Max(0.1, (line.EndTime - line.StartTime).TotalSeconds);
            return Math.Clamp((adjusted - line.StartTime).TotalSeconds / lineSpan, 0.0, 1.0);
        }

        double total = 0, sung = 0;
        for (var i = 0; i < line.Words.Count; i++)
        {
            var word = line.Words[i];
            var width = TextWidth(word.Text);
            total += width;
            if (adjusted < word.StartTime) continue;
            if (i + 1 < line.Words.Count && adjusted >= line.Words[i + 1].StartTime || adjusted >= word.EndTime)
                sung += width;
            else if (!string.IsNullOrWhiteSpace(word.Text))
                sung += width * ((adjusted - word.StartTime) / (word.EndTime - word.StartTime));
        }
        return total > 0 ? Math.Clamp(sung / total, 0.0, 1.0) : 0.0;
    }

    /// <summary>文字的大致显示宽度：全角和表情算 1，拉丁字母算 0.55，空格算 0.3，与网页、电视相同。</summary>
    public static double TextWidth(ReadOnlySpan<char> text)
    {
        var width = 0.0;
        foreach (var rune in text.EnumerateRunes())
            width += rune.Value switch
            {
                0x20 or 0x09 or 0xA0 => 0.3,
                (>= 0x1100 and <= 0x115F) or (>= 0x2E80 and <= 0xA4CF) or (>= 0xAC00 and <= 0xD7A3)
                    or (>= 0xF900 and <= 0xFAFF) or (>= 0xFE10 and <= 0xFE6F) or (>= 0xFF01 and <= 0xFF60)
                    or (>= 0xFFE0 and <= 0xFFE6) or (>= 0x1F000 and <= 0x3FFFF) => 1.0,
                _ => 0.55,
            };
        return width;
    }

    private static List<(TimeSpan Time, string Text)> ParseSimpleMap(string? lrc)
    {
        var result = new List<(TimeSpan, string)>();
        if (string.IsNullOrWhiteSpace(lrc)) return result;

        foreach (var rawLine in lrc.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries))
        {
            var trimmed = rawLine.Trim();
            var matches = LineTimeRegex().Matches(trimmed);
            if (matches.Count == 0) continue;
            var last = matches[^1];
            var text = trimmed[(last.Index + last.Length)..].Trim();
            if (string.IsNullOrEmpty(text)) continue;

            foreach (Match m in matches)
            {
                result.Add((ParseTimestamp(m.Groups[1].Value, m.Groups[2].Value, m.Groups[3].Value), text));
            }
        }
        return result;
    }

    private static string? FindClosestTranslation(List<(TimeSpan Time, string Text)> map, TimeSpan target)
    {
        string? best = null;
        var bestDiff = 150.0;
        foreach (var item in map)
        {
            var diff = Math.Abs((item.Time - target).TotalMilliseconds);
            if (diff <= bestDiff)
            {
                bestDiff = diff;
                best = item.Text;
            }
        }
        return best;
    }

    private static TimeSpan ParseTimestamp(string minStr, string secStr, string fracStr)
    {
        var min = int.Parse(minStr, CultureInfo.InvariantCulture);
        var sec = int.Parse(secStr, CultureInfo.InvariantCulture);
        var ms = 0;
        if (!string.IsNullOrEmpty(fracStr))
        {
            ms = fracStr.Length switch
            {
                1 => int.Parse(fracStr, CultureInfo.InvariantCulture) * 100,
                2 => int.Parse(fracStr, CultureInfo.InvariantCulture) * 10,
                _ => int.Parse(fracStr[..3], CultureInfo.InvariantCulture),
            };
        }
        return new TimeSpan(0, 0, min, sec, ms);
    }
}

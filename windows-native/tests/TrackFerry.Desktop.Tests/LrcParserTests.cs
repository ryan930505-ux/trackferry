using TrackFerry.CoreBridge.Lyrics;
using Xunit;

namespace TrackFerry.Desktop.Tests;

public sealed class LrcParserTests
{
    [Fact]
    public void Parse_WordTimedBilingualLrc_ExtractsWordsAndTranslation()
    {
        const string raw = """
            [offset:100]
            [00:01.00]<00:01.00>潮<00:01.50>水<00:02.00>声
            [00:04.00]<00:04.00>渡<00:04.50>口<00:05.00>灯
            """;
        const string trans = """
            [00:01.00]Sound of the tide
            [00:04.00]Pier lantern
            """;

        var doc = LrcParser.Parse("trk-1", raw, trans, userOffsetMs: 50);

        Assert.False(doc.IsInstrumental);
        Assert.True(doc.HasWordTiming);
        Assert.Equal(50, doc.OffsetMs);
        Assert.Equal(TimeSpan.FromMilliseconds(900), doc.Lines[0].StartTime);
        Assert.Equal(2, doc.Lines.Count);
        Assert.Equal("潮水声", doc.Lines[0].Text);
        Assert.Equal("Sound of the tide", doc.Lines[0].Translation);
        Assert.Equal(3, doc.Lines[0].Words.Count);

        // 二分查找与逐字进度测试
        Assert.Equal(-1, LrcParser.FindActiveLineIndex(doc, TimeSpan.FromMilliseconds(500)));
        Assert.Equal(0, LrcParser.FindActiveLineIndex(doc, TimeSpan.FromSeconds(1.2)));
        Assert.Equal(1, LrcParser.FindActiveLineIndex(doc, TimeSpan.FromSeconds(4.2)));

        var progress = LrcParser.ComputeLineProgress(doc.Lines[0], TimeSpan.FromSeconds(1.5), offsetMs: 0);
        Assert.InRange(progress, 0.30, 0.45);
    }

    [Fact]
    public void Parse_FallbackKeepsThirdLineDeduplicatesAndSupportsLongMinutes()
    {
        const string raw = """
            [00:01.00]原文
            [00:01.00]原文
            [00:01.00]音译
            [00:01.00]音译
            [00:01.00]译文
            [123:04.50]<123:04.50>长<123:05.00>曲
            """;

        var doc = LrcParser.Parse("trk-3", raw);

        Assert.False(doc.IsInstrumental);
        Assert.Equal(2, doc.Lines.Count);
        Assert.Equal("原文", doc.Lines[0].Text);
        Assert.Equal("音译\n译文", doc.Lines[0].Translation);
        Assert.Equal("译文", LrcParser.LastTranslationLine(doc.Lines[0].Translation));
        Assert.Equal("单行译文", LrcParser.LastTranslationLine("单行译文"));
        Assert.Null(LrcParser.LastTranslationLine("  \n "));
        Assert.Equal(TimeSpan.FromMilliseconds(7_384_500), doc.Lines[1].StartTime);
        Assert.Equal("长曲", doc.Lines[1].Text);
        Assert.Equal(2, doc.Lines[1].Words.Count);
        Assert.Equal(TimeSpan.FromMilliseconds(7_384_500), doc.Lines[1].Words[0].StartTime);
    }

    [Fact]
    public void Parse_FallbackShowsPlainTextLyricsLineByLine()
    {
        const string raw = """
            [ti:晴天]
            [ar:示例]
            第一句

            第二句
            """;

        var doc = LrcParser.Parse("trk-plain", raw);

        Assert.False(doc.IsInstrumental);
        Assert.Equal(2, doc.Lines.Count);
        Assert.Equal("第一句", doc.Lines[0].Text);
        Assert.Equal("第二句", doc.Lines[1].Text);
        Assert.True(doc.Lines[0].StartTime < TimeSpan.Zero);
        Assert.Equal(-1, LrcParser.FindActiveLineIndex(doc, TimeSpan.FromSeconds(10)));
    }

    public static TheoryData<string, string, int, string> SharedProgress()
    {
        var root = new DirectoryInfo(AppContext.BaseDirectory);
        while (!Directory.Exists(Path.Combine(root.FullName, "native-core"))) root = root.Parent!;
        var data = new TheoryData<string, string, int, string>();
        foreach (var row in File.ReadLines(Path.Combine(root.FullName, "native-core", "testdata", "lyrics_progress.tsv")))
        {
            var fields = row.Split('\t');
            data.Add(fields[0], fields[1].Replace("\\n", "\n"), int.Parse(fields[2]), fields[3]);
        }
        return data;
    }

    [Theory]
    [MemberData(nameof(SharedProgress))]
    public void ProgressFollowsSharedCases(string name, string raw, int index, string probes)
    {
        var doc = LrcParser.Parse(name, raw);
        foreach (var probe in probes.Split('|').Select(value => value.Split('=')))
        {
            var actual = LrcParser.ComputeLineProgress(
                doc.Lines[index], TimeSpan.FromMilliseconds(int.Parse(probe[0])), doc.OffsetMs);
            var expected = double.Parse(probe[1], System.Globalization.CultureInfo.InvariantCulture);
            Assert.True(Math.Abs(actual - expected) < 0.001, $"{name}@{probe[0]}：{actual:F4}，应为 {expected}");
        }
    }

    [Fact]
    public void EmbeddedOffsetIsBakedIntoLinesAndNotAddedToUserOffset()
    {
        const string raw = "[offset:+500]\n[00:02.000]第一句\n[00:05.000]第二句";
        var first = LrcParser.Parse("trk", raw, null, userOffsetMs: 0);
        Assert.Equal(0, first.OffsetMs);
        Assert.Equal(TimeSpan.FromMilliseconds(1500), first.Lines[0].StartTime);

        var second = LrcParser.Parse("trk", raw, null, userOffsetMs: 500);
        Assert.Equal(500, second.OffsetMs);
        Assert.Equal(TimeSpan.FromMilliseconds(1500), second.Lines[0].StartTime);
    }
}

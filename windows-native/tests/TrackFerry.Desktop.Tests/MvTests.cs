using TrackFerry.CoreBridge.Audio;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;
using TrackFerry.CoreBridge.State;
using Xunit;

namespace TrackFerry.Desktop.Tests;

/// <summary>看 MV 的规则，对着 web/tests/mv.test.ts 和网页复查后定的几条来测。</summary>
public sealed class MvTests
{
    private static MvItem Item(long id = 1, string container = "mp4", string video = "h264", string audio = "aac", int width = 1920, int height = 1080) =>
        new(id, $"视频 {id}", container, video, audio, width, height, 90_000, 1000, true);

    /// <summary>这台电脑能放 H.264、AAC 和常见封装；HEVC、AC3 放不了；其余说不准。</summary>
    private static readonly MvAbility Can = (part, key) => (part, key) switch
    {
        (MvPart.Picture, "h264" or "vp9") => true,
        (MvPart.Picture, "hevc") => false,
        (MvPart.Sound, "aac" or "mp3") => true,
        (MvPart.Sound, "ac3") => false,
        (MvPart.Box, "mp4" or "mkv") => true,
        (MvPart.Box, "flv") => false,
        _ => null,
    };

    // ---- 能不能放、选哪个

    [Fact]
    public void PictureAndSoundMustBothBeKnown()
    {
        Assert.Equal(MvFit.Yes, MvRules.Verdict(Item(), Can).Fit);
        Assert.Equal(MvFit.Yes, MvRules.Verdict(Item(audio: ""), Can).Fit);
        Assert.Equal(new MvVerdict(MvFit.No, MvPart.Sound, "AC3"), MvRules.Verdict(Item(audio: "ac3"), Can));
        Assert.Equal(MvPart.Picture, MvRules.Verdict(Item(video: "hevc", audio: "ac3"), Can).Part);
        Assert.Equal(new MvVerdict(MvFit.No, MvPart.Box, "FLV"), MvRules.Verdict(Item(container: "flv"), Can));
    }

    [Theory]
    [InlineData("mp4", "", "")]
    [InlineData("ts", "h264", "aac")]
    [InlineData("mp4", "wmv3", "aac")]
    [InlineData("mp4", "h264", "dts")]
    public void UnsureIsTried(string container, string video, string audio) =>
        Assert.Equal(MvFit.Try, MvRules.Verdict(Item(container: container, video: video, audio: audio), Can).Fit);

    [Fact]
    public void ReasonNamesThePartAndTheFormat()
    {
        string Why(MvItem item) => MvRules.WhyNot(MvRules.Verdict(item, Can));
        Assert.Contains("声音", Why(Item(audio: "ac3")));
        Assert.Contains("AC3", Why(Item(audio: "ac3")));
        Assert.Contains("画面", Why(Item(video: "hevc")));
        Assert.Contains("HEVC", Why(Item(video: "hevc")));
        Assert.Contains("FLV", Why(Item(container: "flv")));
    }

    [Fact]
    public void PlayableComesFirstThenTheSharpestThenTheServersOrder()
    {
        var small = Item(1, width: 1280, height: 720);
        var big = Item(2);
        var huge = Item(3, video: "hevc", width: 3840, height: 2160);
        var unsure = Item(4, container: "ts", width: 3840, height: 2160);
        Assert.Equal(2, MvRules.Choose([huge, small, unsure, big], Can)!.Id);
        Assert.Equal(4, MvRules.Choose([huge, unsure], Can)!.Id);
        Assert.Equal(8, MvRules.Choose([Item(8), Item(9)], Can)!.Id);
        Assert.Null(MvRules.Choose([huge], Can));
    }

    [Theory]
    [InlineData(3840, 1600, "4K")]
    [InlineData(1920, 800, "1080p")]
    [InlineData(1080, 1920, "1080p")]
    [InlineData(1280, 720, "720p")]
    [InlineData(256, 192, "192p")]
    [InlineData(0, 0, "")]
    public void SharpnessFollowsTheLongEdge(int width, int height, string name) => Assert.Equal(name, MvRules.Sharpness(width, height));

    // ---- 停和接

    private sealed class Deck(string? track, bool on = true, int count = 3) : IMvDeck
    {
        public readonly List<string> Calls = [];
        public string Key = "a";
        public string? Track = track;
        public bool On = on;
        public int Count = count;
        public MvSong? Song() => Track is null ? null : new(Key, Track, On, Count);
        public void Pause() { Calls.Add("停"); On = false; }
        public void Resume() { Calls.Add("放"); On = true; }
        public void Next() { Calls.Add("下一首"); Key += "+"; Track = "下一首"; On = true; }
    }

    private sealed class Far : IMvFar
    {
        public readonly List<string> Calls = [];
        public string Name => "客厅小爱";
        public MvFarState State = MvFarState.Held;
        public string? Refuses;
        public Task Stopping = Task.CompletedTask;
        public async Task StopAsync()
        {
            Calls.Add("停");
            await Stopping;
            if (Refuses is not null) throw new MvFarException(Refuses);
        }
        public Task<MvFarState> StateAsync() => Task.FromResult(State);
        public Task ResumeAsync() { Calls.Add("放"); return Task.CompletedTask; }
        public Task NextAsync() { Calls.Add("下一首"); return Task.CompletedTask; }
    }

    /// <summary>测试框架会把等待后的步骤丢到别的线程，这里要它接着就做，和界面线程上一样有先后。</summary>
    private static void OneThread() => SynchronizationContext.SetSynchronizationContext(null);

    /// <summary>有几处在等同一件事时，后面的步骤可能换线程做，等它做完。</summary>
    private static void Until(Func<bool> done) => Assert.True(SpinWait.SpinUntil(done, TimeSpan.FromSeconds(5)));

    private static MvLeave Leave(Deck deck, Far? far = null, List<string>? said = null)
    {
        OneThread();
        return new("1", deck, far, x => said?.Add(x));
    }

    [Fact]
    public void ClosingGoesBackAndFinishingGoesOnOnce()
    {
        var a = new Deck("1");
        Leave(a).Back();
        Assert.Equal(["停", "放"], a.Calls);
        var b = new Deck("1");
        var leave = Leave(b);
        leave.Done();
        leave.Back();
        Assert.Equal(["停", "下一首"], b.Calls);
    }

    [Fact]
    public void FinishingAnotherSongsMvGoesBack()
    {
        var deck = new Deck("2");
        Leave(deck).Done();
        Assert.Equal(["停", "放"], deck.Calls);
    }

    [Fact]
    public void PausedBeforeStaysPausedEvenWhenFinished()
    {
        var a = new Deck("1", on: false);
        Leave(a).Back();
        var b = new Deck("1", on: false);
        Leave(b).Done();
        var c = new Deck("2", on: false);
        Leave(c).Done();
        Assert.Empty(a.Calls.Concat(b.Calls).Concat(c.Calls));
    }

    [Fact]
    public void WhetherItIsTheOnlySongIsDecidedAtTheEnd()
    {
        var a = new Deck("1", count: 1);
        Leave(a).Done();
        Assert.Equal(["停"], a.Calls);
        var b = new Deck("1", count: 1);
        var leave = Leave(b);
        b.Count = 2;
        leave.Done();
        Assert.Equal(["停", "下一首"], b.Calls);
    }

    [Fact]
    public void AnotherSongOrOneThatSoundsAgainIsLeftAlone()
    {
        var a = new Deck("1");
        var x = Leave(a);
        a.Key = "z";
        x.Back();
        Assert.Equal(["停"], a.Calls);
        var b = new Deck("1");
        var y = Leave(b);
        b.On = true;
        y.Done();
        Assert.Equal(["停"], b.Calls);
        var c = new Deck("1");
        var z = Leave(c);
        z.Drop();
        z.Back();
        Assert.Equal(["停"], c.Calls);
    }

    [Fact]
    public async Task SpeakerStopsThenResumesOrGoesOn()
    {
        var a = new Far();
        var x = Leave(new Deck(null), a);
        await x.HushAsync();
        x.Back();
        Assert.Equal(["停", "放"], a.Calls);
        var b = new Far();
        var y = Leave(new Deck(null), b);
        await y.HushAsync();
        y.Done();
        Assert.Equal(["停", "下一首"], b.Calls);
    }

    [Fact]
    public async Task SpeakerThatWontStopSaysWhyAndIsNotTouched()
    {
        var far = new Far { Refuses = "没有回应" };
        var x = Leave(new Deck(null), far);
        await Assert.ThrowsAsync<MvFarException>(x.HushAsync);
        x.Back();
        Assert.Equal(["停"], far.Calls);
        var y = Leave(new Deck(null), far);
        await Assert.ThrowsAsync<MvFarException>(y.HushAsync);
        far.Refuses = null;
        await y.HushAsync();
        y.Back();
        Assert.Equal(["停", "停", "停", "放"], far.Calls);
    }

    [Fact]
    public void ClosedBeforeTheSpeakerIsQuietWaitsForIt()
    {
        var stopping = new TaskCompletionSource();
        var far = new Far { Stopping = stopping.Task };
        var leave = Leave(new Deck(null), far);
        _ = leave.HushAsync();
        leave.Back();
        Assert.Equal(["停"], far.Calls);
        stopping.SetResult();
        Until(() => far.Calls.Count > 1);
        Assert.Equal(["停", "放"], far.Calls);
    }

    [Fact]
    public async Task SpeakerSongGoneIsSaidAndAnotherSongIsNotDisturbed()
    {
        var said = new List<string>();
        var a = new Far { State = MvFarState.Gone };
        var x = Leave(new Deck(null), a, said);
        await x.HushAsync();
        x.Back();
        Assert.Contains("客厅小爱", Assert.Single(said));
        var b = new Far { State = MvFarState.Other };
        var y = Leave(new Deck(null), b, said);
        await y.HushAsync();
        y.Done();
        Assert.Equal(["停"], a.Calls);
        Assert.Equal(["停"], b.Calls);
        Assert.Single(said);
    }

    // ---- 从打开到关掉

    private sealed class Player : IMvPlayer
    {
        public bool Playing { get; private set; }
        public bool Waiting => false;
        public double Position { get; set; }
        public double Duration => 90;
        public double Loaded => 0;
        public bool Gone;
        public void Play() => Playing = true;
        public void Pause() => Playing = false;
        public void Seek(double seconds) => Position = seconds;
        public void Dispose() => Gone = true;
    }

    private sealed class Host : IMvHost
    {
        public Deck Songs = new("1");
        public Far? Device;
        public MvFarException? Unknown;
        public List<MvItem> Items = [Item()];
        public MvException? Refuses;
        public readonly List<string> Said = [];
        public readonly List<Player> Players = [];
        public IMvEars Ears = null!;
        public MvItem? Playing;
        public int FarAsked;
        public Task PlayerDelay = Task.CompletedTask;
        public Task Delay = Task.CompletedTask;
        public IMvDeck Deck => Songs;
        public async Task<IReadOnlyList<MvItem>> ItemsAsync(string track) { await Delay; return Items; }
        public Task<MvAbility> AbilityAsync() => Task.FromResult(Can);
        public Task<IMvFar?> FarOfAsync(string track)
        {
            FarAsked++;
            return Unknown is null ? Task.FromResult<IMvFar?>(Device) : Task.FromException<IMvFar?>(Unknown);
        }
        public async Task<IMvPlayer> PlayerAsync(TrackItem track, MvItem item, double at, IMvEars ears)
        {
            if (Refuses is not null) throw Refuses;
            Ears = ears;
            Playing = item;
            var player = new Player { Position = at };
            Players.Add(player);
            await PlayerDelay;
            return player;
        }
        public void Tell(string text) => Said.Add(text);
    }

    private static TrackItem Song(string id = "1") => new(id, "灯塔", "", "雾港乐队", "", "专辑", TimeSpan.FromSeconds(60), "", 0, 0, 0, null, 0, 0, false, false, false, "曲库", "");

    private static (Host Host, MvController Mv) Opened(Host? host = null)
    {
        OneThread();
        host ??= new Host();
        var mv = new MvController(host);
        mv.Open(Song());
        return (host, mv);
    }

    [Fact]
    public void OpeningStopsTheSongAndPlaysFromTheStart()
    {
        var (host, mv) = Opened();
        Assert.Equal(MvPhase.On, mv.Show!.Phase);
        Assert.Equal(["停"], host.Songs.Calls);
        Assert.True(mv.Playing);
        Assert.Equal(0, mv.Position);
        mv.Close();
        Assert.Null(mv.Show);
        Assert.True(host.Players[0].Gone);
        Assert.Equal(["停", "放"], host.Songs.Calls);
    }

    [Fact]
    public void AnUnplayableMvSaysWhyAndNeverInterruptsTheSong()
    {
        var (host, mv) = Opened(new Host { Items = [Item(audio: "ac3")] });
        Assert.Equal(MvPhase.Blocked, mv.Show!.Phase);
        Assert.Contains("AC3", mv.Show.Why);
        Assert.Empty(host.Songs.Calls);
        Assert.Empty(host.Players);
        mv.Watch();
        Assert.NotNull(mv.Show); // 歌接着响，说明留着看
        mv.Close();
        Assert.Empty(host.Songs.Calls);
    }

    [Fact]
    public void FoundUnplayableOnlyAfterOpeningGivesTheSongBack()
    {
        var (host, mv) = Opened();
        bool? soundsWhenTold = null;
        mv.Changed += () => { if (mv.Show?.Phase == MvPhase.Blocked) soundsWhenTold ??= host.Songs.On; };
        host.Ears.Unplayable(new(MvFit.No, MvPart.Sound, "DTS"));
        Assert.True(soundsWhenTold);
        Assert.Equal(MvPhase.Blocked, mv.Show!.Phase);
        Assert.Contains("DTS", mv.Show.Why);
        Assert.Equal(["停", "放"], host.Songs.Calls);
        mv.Close();
        Assert.Equal(["停", "放"], host.Songs.Calls);
    }

    [Fact]
    public void StopBeforeItemsArriveNeverStartsOrInterruptsAnything()
    {
        var wait = new TaskCompletionSource();
        var (host, mv) = Opened(new Host { Delay = wait.Task });
        mv.Stop();
        wait.SetResult();
        Assert.Null(mv.Show);
        Assert.Empty(host.Songs.Calls);
        Assert.Empty(host.Players);
    }

    [Fact]
    public void StopWhileHushingDiscardsThePendingOpen()
    {
        var wait = new TaskCompletionSource();
        var far = new Far { Stopping = wait.Task };
        var (host, mv) = Opened(new Host { Device = far });
        mv.Stop();
        wait.SetResult();
        Assert.Null(mv.Show);
        Assert.Empty(host.Players);
        Assert.Equal(["停"], far.Calls);
    }

    [Theory]
    [InlineData("停止")]
    [InlineData("切歌")]
    [InlineData("关闭")]
    [InlineData("换模式")]
    public void LatePlayerCannotTakeOver(string reason)
    {
        var wait = new TaskCompletionSource();
        var (host, mv) = Opened(new Host { PlayerDelay = wait.Task });
        var old = Assert.Single(host.Players);
        if (reason == "停止") mv.Stop();
        else if (reason == "切歌") host.Songs.Next();
        else if (reason == "关闭") mv.Close();
        else mv.Abandon();
        wait.SetResult();
        Assert.True(old.Gone);
        Assert.False(old.Playing);
        Assert.Null(mv.Show);
        Assert.Equal(reason == "关闭" ? ["停", "放"] : reason == "切歌" ? ["停", "下一首"] : new[] { "停" }, host.Songs.Calls);
    }

    [Fact]
    public void StopWhileWatchingKeepsThePausedVideo()
    {
        var (host, mv) = Opened();
        mv.Stop();
        Assert.Equal(MvPhase.On, mv.Show!.Phase);
        Assert.False(mv.Playing);
        mv.Close();
        Assert.Equal(["停"], host.Songs.Calls);
    }

    [Fact]
    public void KeysBelongToTheSongUnlessTheMvIsReallyOpen()
    {
        var waiting = new TaskCompletionSource();
        var (host, mv) = Opened(new Host { Delay = waiting.Task });
        Assert.False(mv.OwnsKeys);
        waiting.SetResult();
        Assert.True(mv.OwnsKeys);
        host.Ears.Failed(MvTrouble.Cut);
        Assert.False(mv.OwnsKeys);
        host.Songs.Resume(); // 断开时按了播放，歌响了
        mv.Watch();
        Assert.Null(mv.Show);
        Assert.False(mv.OwnsKeys);
        Assert.Equal(["停", "放"], host.Songs.Calls);
        Assert.False(Opened(new Host { Items = [Item(video: "hevc")] }).Mv.OwnsKeys);
    }

    [Fact]
    public void FinishingPlaysTheNextSongAndTheOnlySongStops()
    {
        var (host, mv) = Opened();
        host.Ears.Ended();
        Assert.Null(mv.Show);
        Assert.Equal(["停", "下一首"], host.Songs.Calls);
        var (alone, _) = Opened(new Host { Songs = new Deck("1", count: 1) });
        alone.Ears.Ended();
        Assert.Equal(["停"], alone.Songs.Calls);
    }

    [Fact]
    public void BreakingOffKeepsThePlaceForRetry()
    {
        var (host, mv) = Opened();
        mv.SeekTo(42);
        host.Ears.Failed(MvTrouble.Cut);
        Assert.Equal(MvPhase.Failed, mv.Show!.Phase);
        Assert.True(host.Players[0].Gone);
        mv.Retry();
        Assert.Equal(MvPhase.On, mv.Show.Phase);
        Assert.Equal(42, mv.Position);
        Assert.Equal(["停"], host.Songs.Calls);
        mv.Close();
        Assert.Equal(["停", "放"], host.Songs.Calls);
    }

    [Fact]
    public void MissingFileOrServerCanBeRetried()
    {
        var (host, mv) = Opened(new Host { Refuses = new(MvTrouble.Gone) });
        Assert.Equal(MvPhase.Failed, mv.Show!.Phase);
        host.Refuses = null;
        mv.Retry();
        Assert.Equal(MvPhase.On, mv.Show.Phase);
    }

    [Fact]
    public void AnOldPlayerIsNotListenedTo()
    {
        var (host, mv) = Opened(new Host { Items = [Item(1), Item(2)] });
        var old = host.Ears;
        mv.Swap(host.Items[1]);
        Assert.Equal(2, host.Playing!.Id);
        old.Ended();
        old.Failed(MvTrouble.Cut);
        Assert.Equal(MvPhase.On, mv.Show!.Phase);
        Assert.Equal(["停"], host.Songs.Calls);
    }

    [Fact]
    public void SwappingFromABlockedOneStopsTheSongAgain()
    {
        var (host, mv) = Opened(new Host { Items = [Item(1), Item(2)] });
        host.Ears.Unplayable(new(MvFit.No, MvPart.Sound, "DTS"));
        mv.Swap(host.Items[1]);
        Assert.Equal(MvPhase.On, mv.Show!.Phase);
        Assert.Equal(["停", "放", "停"], host.Songs.Calls);
    }

    [Fact]
    public void TheMvGivesWayWhenASongStartsHere()
    {
        var (host, mv) = Opened();
        mv.Watch();
        Assert.NotNull(mv.Show);
        host.Songs.Key = "z";
        host.Songs.On = true;
        mv.Watch();
        Assert.Null(mv.Show);
        Assert.Equal(["停"], host.Songs.Calls);
    }

    [Fact]
    public void NextKeyLeavesTheMvAndGoesOn()
    {
        var (host, mv) = Opened();
        mv.Skip();
        Assert.Null(mv.Show);
        Assert.Equal(["停", "下一首"], host.Songs.Calls);
        var (paused, other) = Opened(new Host { Songs = new Deck("1", on: false) });
        other.Skip(); // 看完不自动放，自己按了才放
        Assert.Equal(["下一首"], paused.Songs.Calls);
    }

    [Fact]
    public void HidingPausesAndComingBackDoesNotPlayByItself()
    {
        var (_, mv) = Opened();
        mv.SetVisible(false);
        Assert.False(mv.Playing);
        mv.Play();
        Assert.False(mv.Playing);
        mv.SetVisible(true);
        Assert.False(mv.Playing);
        mv.Play();
        Assert.True(mv.Playing);
    }

    [Fact]
    public void SleepStopsBothForGood()
    {
        var (host, mv) = Opened();
        mv.Sleep();
        Assert.False(mv.Playing);
        mv.Close();
        Assert.Equal(["停"], host.Songs.Calls);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void ANewListArrivingBeforeTheSongIsStoppedWins(bool seenByWatch)
    {
        var waiting = new TaskCompletionSource();
        var (host, mv) = Opened(new Host { Delay = waiting.Task });
        mv.Watch();
        Assert.NotNull(mv.Show); // 打开前就在放的那首不算
        (host.Songs.Key, host.Songs.Track) = ("新列表", "7");
        if (seenByWatch) mv.Watch();
        waiting.SetResult();
        Assert.Null(mv.Show);
        Assert.Empty(host.Songs.Calls);
        Assert.True(host.Songs.On);
        Assert.Empty(host.Players);
    }

    [Fact]
    public void ASongStillLoadingWhenOpenedIsNotANewOne()
    {
        var waiting = new TaskCompletionSource();
        var (host, mv) = Opened(new Host { Delay = waiting.Task, Songs = new Deck("1", on: false) });
        host.Songs.On = true;
        mv.Watch();
        waiting.SetResult();
        Assert.Equal(MvPhase.On, mv.Show!.Phase);
        Assert.Equal(["停"], host.Songs.Calls);
    }

    [Fact]
    public void ANewListWhileTheSpeakerStopsWins()
    {
        var stopping = new TaskCompletionSource();
        var (host, mv) = Opened(new Host { Songs = new Deck("1", on: false), Device = new Far { Stopping = stopping.Task } });
        (host.Songs.Key, host.Songs.On) = ("新列表", true);
        mv.Watch();
        stopping.SetResult();
        Assert.Null(mv.Show);
        Assert.Empty(host.Songs.Calls);
        Assert.Empty(host.Players);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void TheLastPauseOrPlayDecidesWhatHappensAfterwards(bool playedAgain)
    {
        foreach (var finished in new[] { false, true })
        {
            var (host, mv) = Opened();
            mv.Pause();
            if (playedAgain) mv.Play();
            if (finished) host.Ears.Ended(); else mv.Close();
            Assert.Equal(!playedAgain ? ["停"] : new[] { "停", finished ? "下一首" : "放" }, host.Songs.Calls);
        }
    }

    [Fact]
    public void PausingAfterItBrokeOffCountsAndPlayingLeavesTheMv()
    {
        var (host, mv) = Opened();
        host.Ears.Failed(MvTrouble.Cut);
        mv.SongKey(play: false);
        mv.Close();
        Assert.Equal(["停"], host.Songs.Calls);
        var (other, again) = Opened();
        other.Ears.Failed(MvTrouble.Cut);
        again.SongKey(play: false);
        again.SongKey(play: true); // 歌由按键自己放，MV 只管让开
        Assert.Null(again.Show);
        Assert.Equal(["停"], other.Songs.Calls);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void KeysGoToTheSongAsSoonAsTheMvBreaksWhateverIsOpen(bool cut)
    {
        var (host, mv) = Opened(new Host { Items = [Item(1), Item(2)] });
        Assert.True(mv.OwnsKeys);
        if (cut) host.Ears.Failed(MvTrouble.Cut); else host.Ears.Failed(MvTrouble.Undecodable);
        Assert.False(mv.OwnsKeys);
    }

    [Fact]
    public void ALateRetryDoesNotReplaceTheOnePickedByHand()
    {
        var (host, mv) = Opened(new Host { Items = [Item(1), Item(2)] });
        host.Ears.Failed(MvTrouble.Cut);
        var late = new TaskCompletionSource();
        host.Delay = late.Task;
        mv.Retry();
        host.Delay = Task.CompletedTask;
        mv.Swap(host.Items[1]);
        Assert.Equal(2, mv.Show!.Item!.Id);
        late.SetResult();
        Assert.Equal((2, MvPhase.On), (mv.Show.Item!.Id, mv.Show.Phase));
        Assert.Equal(2, host.Playing!.Id);
        Assert.Equal(2, host.Players.Count);
        Assert.False(host.Players[1].Gone);
    }

    // ---- 歌在音箱或电视上

    [Fact]
    public void NoSoundUntilTheSpeakerIsQuiet()
    {
        var stopping = new TaskCompletionSource();
        var (host, mv) = Opened(new Host { Songs = new Deck(null), Device = new Far { Stopping = stopping.Task } });
        Assert.Equal(MvPhase.Hushing, mv.Show!.Phase);
        Assert.Empty(host.Players);
        stopping.SetResult();
        Until(() => mv.Show!.Phase == MvPhase.On && host.Players.Count > 0);
        Assert.Equal(MvPhase.On, mv.Show.Phase);
        Assert.True(mv.Playing);
    }

    [Theory]
    [InlineData("暂停")]
    [InlineData("定时")]
    [InlineData("锁屏")]
    public void WhatHappensWhileTheSpeakerStopsCounts(string what)
    {
        var stopping = new TaskCompletionSource();
        var far = new Far { Stopping = stopping.Task };
        var (host, mv) = Opened(new Host { Songs = new Deck(null), Device = far });
        if (what == "暂停") mv.Toggle();
        else if (what == "定时") mv.Sleep();
        else mv.SetVisible(false);
        stopping.SetResult();
        Until(() => mv.Show!.Phase == MvPhase.On && host.Players.Count > 0);
        Assert.Equal(MvPhase.On, mv.Show!.Phase);
        Assert.False(mv.Playing);
        Assert.False(host.Players[0].Playing);
        mv.Close();
        // 锁屏不是用户按的，歌还接回去；自己暂停过或定时到了，就都停着
        if (what == "锁屏") Until(() => far.Calls.Count > 1);
        Assert.Equal(what == "锁屏" ? new[] { "停", "放" } : ["停"], far.Calls);
    }

    [Fact]
    public void ClosingWhileTheSpeakerStopsNeverOpensThePlayer()
    {
        var stopping = new TaskCompletionSource();
        var far = new Far { Stopping = stopping.Task };
        var (host, mv) = Opened(new Host { Songs = new Deck(null), Device = far });
        mv.Close();
        stopping.SetResult();
        Until(() => far.Calls.Count > 1);
        Assert.Null(mv.Show);
        Assert.Empty(host.Players);
        Assert.Equal(["停", "放"], far.Calls);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void ReopeningCancelsTheLateResumeAndTheLastCloseStillGivesItBack(bool closedBeforeAnythingLoads)
    {
        var stopping = new TaskCompletionSource();
        var far = new Far { Stopping = stopping.Task };
        var (host, mv) = Opened(new Host { Songs = new Deck(null), Device = far });
        mv.Close();
        host.Device = null; // 重开时它可能已经报停，仍要记得是我们停的
        if (closedBeforeAnythingLoads) host.Delay = new TaskCompletionSource().Task;
        mv.Open(Song());
        if (closedBeforeAnythingLoads)
        {
            mv.Close();
            stopping.SetResult();
        }
        else
        {
            stopping.SetResult();
            Until(() => mv.Show!.Phase == MvPhase.On && mv.Playing);
            Assert.Equal(["停"], far.Calls);
            mv.Close();
        }
        Until(() => far.Calls.Count > 1);
        Thread.Sleep(50);
        Assert.Equal(["停", "放"], far.Calls);
    }

    [Fact]
    public void AnAbandonedMvNeverResumesTheSpeakerLate()
    {
        var stopping = new TaskCompletionSource();
        var far = new Far { Stopping = stopping.Task };
        var (_, mv) = Opened(new Host { Songs = new Deck(null), Device = far });
        mv.Close();
        mv.Abandon();
        stopping.SetResult();
        Thread.Sleep(50);
        Assert.Equal(["停"], far.Calls);
    }

    [Fact]
    public void ADeviceThatMovedOnWhileBeingStoppedMakesTheMvGiveWay()
    {
        var far = new Far { Refuses = "已经换了别的歌", State = MvFarState.Other };
        var (host, mv) = Opened(new Host { Songs = new Deck(null), Device = far });
        Assert.Null(mv.Show);
        Assert.Empty(host.Players);
        Assert.Equal(["停"], far.Calls);
    }

    [Fact]
    public void KeysGoToTheSongWhileTheWindowIsHidden()
    {
        var (host, mv) = Opened();
        mv.SetVisible(false);
        Assert.False(mv.Playing);
        Assert.False(mv.OwnsKeys);
        mv.SongKey(play: true);
        Assert.Null(mv.Show);
        Assert.Equal(["停"], host.Songs.Calls); // 歌由按键自己放
        var (other, again) = Opened();
        again.SetVisible(false);
        again.SongKey(play: false);
        again.SetVisible(true);
        Assert.True(again.OwnsKeys);
        again.Close();
        Assert.Equal(["停"], other.Songs.Calls);
        var (third, watched) = Opened();
        watched.SetVisible(false);
        third.Songs.On = true;
        watched.Watch();
        Assert.Null(watched.Show);
    }

    [Fact]
    public void ASpeakerThatWontStopKeepsTheMvSilentUntilRetry()
    {
        var far = new Far { Refuses = "没有回应。" };
        var (host, mv) = Opened(new Host { Songs = new Deck(null), Device = far });
        Assert.Equal(MvPhase.Held, mv.Show!.Phase);
        Assert.Contains("客厅小爱", mv.Show.Why);
        Assert.False(mv.OwnsKeys);
        Assert.Empty(host.Players);
        host.Device = null; // 这期间它自己停了：重试时重新问，不再管它
        mv.Retry();
        Assert.Equal(2, host.FarAsked);
        Assert.Equal(MvPhase.On, mv.Show.Phase);
        mv.Close();
        Assert.Equal(["停"], far.Calls);
    }

    [Fact]
    public void RetryStopsASpeakerThatStartedAgainAndStillRemembersOneWeStopped()
    {
        var far = new Far();
        var (host, mv) = Opened(new Host { Songs = new Deck(null), Device = far });
        host.Ears.Failed(MvTrouble.Cut);
        host.Device = null; // 我们停的，它还停着
        mv.Retry();
        Assert.Equal(["停"], far.Calls);
        host.Ears.Failed(MvTrouble.Cut);
        var again = new Far(); // 又放起来了
        host.Device = again;
        mv.Retry();
        Assert.Equal(["停"], again.Calls);
        mv.Close();
        Assert.Equal(["停", "放"], again.Calls);
        Assert.Equal(["停"], far.Calls);
    }

    [Fact]
    public void UnknownSpeakerStateIsNotGuessed()
    {
        var (host, mv) = Opened(new Host { Unknown = new("问不到它的状态") });
        Assert.Equal(MvPhase.Held, mv.Show!.Phase);
        Assert.Empty(host.Songs.Calls);
        host.Unknown = null;
        mv.Retry();
        Assert.Equal(MvPhase.On, mv.Show.Phase);
    }

    [Theory]
    [InlineData(MvFarState.Other, false)]
    [InlineData(MvFarState.Playing, true)]
    public async Task TheMvGivesWayToTheSpeaker(MvFarState state, bool heldFirst)
    {
        var far = new Far { State = MvFarState.Playing };
        var (_, mv) = Opened(new Host { Songs = new Deck(null), Device = far });
        await mv.WatchFarAsync(); // 刚停下时问到的旧状态不算
        Assert.NotNull(mv.Show);
        if (heldFirst)
        {
            far.State = MvFarState.Held;
            await mv.WatchFarAsync();
        }
        far.State = state;
        await mv.WatchFarAsync();
        Assert.Null(mv.Show);
        Assert.Equal(["停"], far.Calls);
    }

    private sealed class Line(MvFarReading now) : IMvFarLine
    {
        public MvFarReading Now = now;
        public bool Down;
        public readonly List<string> Calls = [];
        public Task<MvFarReading> ReadAsync() => Down ? Task.FromException<MvFarReading>(new MvFarException("没有回应")) : Task.FromResult(Now);
        public Task PauseAsync(MvFarReading now) { Calls.Add("pause " + now.Revision); return Task.CompletedTask; }
        public Task PressAsync(string action, MvFarReading now) { Calls.Add($"{action} {now.Revision}"); return Task.CompletedTask; }
    }

    private static OutputTarget Tv => new("tv", "客厅电视", OutputTargetKind.AndroidTv, "", true, true);
    private static OutputTarget Speaker => new("sp", "客厅小爱", OutputTargetKind.XiaoAiSpeaker, "", true, true);

    [Fact]
    public async Task OnlyTheSameSongThatIsPlayingIsStopped()
    {
        async Task<bool> Found(MvFarReading now) => await MvFarLine.FindAsync("1", Tv, new Line(now), false) is not null;
        Assert.True(await Found(new(true, true, "1", "e")));
        Assert.False(await Found(new(true, true, "2", "e"))); // 放的是另一首，有意不停
        Assert.False(await Found(new(true, false, "1", "e")));
        Assert.False(await Found(MvFarReading.Nothing));
        var line = new Line(MvFarReading.Nothing) { Down = true };
        Assert.Null(await MvFarLine.FindAsync("1", Tv, line, false));
        await Assert.ThrowsAsync<MvFarException>(() => MvFarLine.FindAsync("1", Tv, line, true));
    }

    [Fact]
    public async Task ATvWithOneSongIsNotAskedForTheNextAndTheCountIsReadThen()
    {
        async Task<List<string>> Finish(OutputTarget target, int count)
        {
            var line = new Line(new(true, true, "1", "e") { Revision = "r1", Count = 1 });
            var far = (await MvFarLine.FindAsync("1", target, line, false))!;
            await far.StopAsync();
            line.Now = line.Now with { On = false, Revision = "r2", Count = count };
            Assert.Equal(MvFarState.Held, await far.StateAsync());
            await far.NextAsync();
            return line.Calls;
        }
        Assert.Equal(["pause r1"], await Finish(Tv, 1));
        Assert.Equal(["pause r1", "next r2"], await Finish(Tv, 2));
        Assert.Equal(["pause r1", "next r2"], await Finish(Speaker, 0));
    }

    [Fact]
    public async Task AReplacedSongIsAnotherEvenIfItIsPaused()
    {
        var line = new Line(new(true, true, "1", "e"));
        var far = (await MvFarLine.FindAsync("1", Tv, line, false))!;
        line.Now = new(true, false, "1", "f");
        Assert.Equal(MvFarState.Other, await far.StateAsync());
        line.Now = MvFarReading.Nothing;
        Assert.Equal(MvFarState.Gone, await far.StateAsync());
    }

    // ---- 本机的播放器

    private static async Task<(PlaybackStore Store, SynthFallbackAudioEngine Audio, TrackItem[] Tracks)> StoreAsync()
    {
        var audio = new SynthFallbackAudioEngine();
        var repository = new SandboxMusicRepository();
        var store = new PlaybackStore(audio, repository, new NetworkRouteManager());
        var tracks = (await repository.GetLibraryTracksAsync()).Take(3).ToArray();
        await store.PlayQueueAsync(tracks, 1, null, TimeSpan.FromSeconds(12));
        return (store, audio, tracks);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task TheRealDeckPausesResumesAndGoesOn(bool viewingSpeaker)
    {
        var (store, audio, tracks) = await StoreAsync();
        using (audio)
        using (store)
        {
            OneThread();
            // 正看着音箱时，本机可能还在后台放：停的、接的都是本机那首，不是音箱
            if (viewingSpeaker) await store.SelectOutputTargetAsync(Speaker);
            Assert.Equal((tracks[1].Id, true, 3), (store.Mv.Song()!.Track, store.Mv.Song()!.On, store.Mv.Song()!.Count));
            var leave = new MvLeave(tracks[1].Id, store.Mv, null, _ => { });
            Assert.Equal(0, audio.ReadClockSnapshot().IsPlaying);
            Assert.False(store.Mv.Song()!.On);
            leave.Back();
            Assert.NotEqual(0, audio.ReadClockSnapshot().IsPlaying);
            Assert.True(audio.ReadClockSnapshot().PositionSeconds >= 12);
            Assert.Equal(tracks[1].Id, store.Mv.Song()!.Track);
            new MvLeave(tracks[1].Id, store.Mv, null, _ => { }).Done();
            Assert.Equal(tracks[2].Id, store.Mv.Song()!.Track);
            Assert.NotEqual(0, audio.ReadClockSnapshot().IsPlaying);
        }
    }

    [Fact]
    public async Task ExclusiveOutputIsLentAndGivenBack()
    {
        var (store, audio, tracks) = await StoreAsync();
        using (audio)
        using (store)
        {
            OneThread();
            await audio.ConfigureOutputAsync("dac", WasapiOutputMode.ExclusiveBitPerfect, false);
            var leave = new MvLeave(tracks[1].Id, store.Mv, null, _ => { });
            await store.BorrowOutputForMvAsync();
            Assert.Equal(WasapiOutputMode.Shared, audio.OutputMode);
            leave.Back();
            Assert.Equal((WasapiOutputMode.ExclusiveBitPerfect, "dac", false), (audio.OutputMode, audio.SelectedDeviceId, audio.AutoSampleRateSwitch));
            await store.ReturnMvOutput();
            Assert.Equal(WasapiOutputMode.ExclusiveBitPerfect, audio.OutputMode);
        }
    }

    [Fact]
    public async Task VolumeIsThisComputersEvenWhenViewingASpeaker()
    {
        var (store, audio, _) = await StoreAsync();
        using (audio)
        using (store)
        {
            store.SetVolume(0.4f);
            await store.SelectOutputTargetAsync(Speaker);
            Assert.Equal(0.4f, store.LocalVolume);
            store.LocalVolume = 0.6f;
            Assert.Equal(0.6f, store.LocalVolume);
        }
    }
}

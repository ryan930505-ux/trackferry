using System.Numerics;

namespace TrackFerry.CoreBridge.Models;

/// <summary>一次点歌走到哪了，流转连线按它亮。时长都是毫秒。</summary>
public sealed record FlowProgress(
    bool Decided = true,   // 已经决定去哪一家
    bool Taking = false,   // 开始接管音箱了；试一句只看不放，停在半路
    bool Open = false,     // 还没结束
    bool Landed = false,   // 确认音箱在响
    bool Pushed = false,   // 手动点播，没有人说话
    int HeardMs = 0,
    int LookupMs = 0,
    int TakeoverMs = 0,
    string? CoverUrl = null);

/// <summary>一段河道：等距取好的点，光沿着它走速度均匀。</summary>
public sealed class FlowReach
{
    private const int Steps = 72;
    private readonly Vector2[] _points = new Vector2[Steps + 1];

    public float Length { get; }
    public Vector2 Start => _points[0];
    public Vector2 End => _points[Steps];

    internal FlowReach(Vector2 from, Vector2 to, bool upright, float straight = 0)
    {
        var axis = upright ? Vector2.UnitY : Vector2.UnitX;
        var turn = from + axis * straight;
        var half = axis * (Vector2.Dot(to - turn, axis) / 2);
        var raw = new List<Vector2> { from };
        for (var i = 0; i <= 120; i++)
        {
            float t = i / 120f, u = 1 - t;
            raw.Add(u * u * u * turn + 3 * u * u * t * (turn + half) + 3 * u * t * t * (to - half) + t * t * t * to);
        }
        var far = new float[raw.Count];
        for (var i = 1; i < raw.Count; i++) far[i] = far[i - 1] + Vector2.Distance(raw[i - 1], raw[i]);
        Length = Math.Max(1, far[^1]);
        for (int i = 0, j = 1; i <= Steps; i++)
        {
            var d = far[^1] * i / Steps;
            while (j < raw.Count - 1 && far[j] < d) j++;
            var gap = far[j] - far[j - 1];
            _points[i] = Vector2.Lerp(raw[j - 1], raw[j], gap <= 0 ? 0 : (d - far[j - 1]) / gap);
        }
    }

    public Vector2 At(float f)
    {
        var x = Math.Clamp(f, 0, 1) * Steps;
        var i = Math.Min(Steps - 1, (int)x);
        return Vector2.Lerp(_points[i], _points[i + 1], x - i);
    }
}

/// <summary>图标、文字和线共用的坐标，线一定接在图标边上。宽的横着流，窄的竖着流，和网页 River.tsx 一致。</summary>
public sealed class FlowMap
{
    public const float Port = 26, WideRail = 150, TallRail = 26, TallBelow = 720;

    public bool Upright { get; }
    public Vector2 Ear { get; }
    public Vector2 Mind { get; }
    public Vector2 Gate { get; }
    public Vector2 Speaker { get; }
    public IReadOnlyList<Vector2> Lanes { get; }
    public FlowReach Hear { get; }
    public IReadOnlyList<FlowReach> Into { get; }
    public IReadOnlyList<FlowReach> Out { get; }
    public FlowReach Trunk { get; }

    /// <summary>最后一条河道是小爱，不经过接管，直接到音箱。</summary>
    public FlowMap(float width, float height, int lanes)
    {
        Upright = width < TallBelow;
        Vector2 At(float x, float y) => new(x * width, y * height);
        (Ear, Mind, Gate, Speaker) = Upright
            ? (At(.5f, .055f), At(.5f, .235f), At(.47f, .7f), At(.5f, .885f))
            : (At(.065f, .5f), At(.22f, .5f), At(.74f, .4f), At(.905f, .5f));
        var margin = lanes switch { <= 3 => .18f, 4 => .12f, 5 => .08f, _ => .05f };
        Lanes = Enumerable.Range(0, lanes).Select(i =>
        {
            var at = lanes == 1 ? .5f : margin + (1 - 2 * margin) * i / (lanes - 1);
            return Upright ? At(at, .46f) : At(.42f, at);
        }).ToArray();

        var axis = Upright ? Vector2.UnitY : Vector2.UnitX;
        Hear = new FlowReach(Ear + axis * (Upright ? 16 : 54), Mind, Upright);
        Trunk = new FlowReach(Gate, Speaker, Upright);
        Into = Lanes.Select(lane => new FlowReach(Mind, lane - axis * Port, Upright)).ToArray();
        Out = Lanes.Select((lane, i) =>
        {
            Vector2 from = lane + axis * Port, to = i == lanes - 1 ? Speaker : Gate;
            return new FlowReach(from, to, Upright, Upright ? TallRail : Math.Min(WideRail, (to.X - from.X) / 2));
        }).ToArray();
    }
}

public static class FlowLanes
{
    private static readonly string[] Builtin = ["kuwo", "kugou", "migu", "netease"];

    /// <summary>这条记录停在哪条河道。</summary>
    public static string HitOf(CommandFlowRecord flow) =>
        flow.Decision == "native" ? "xiaomi" : flow.MatchedSource.Trim().ToLowerInvariant();

    /// <summary>启用的音源加上这次真的问过的，曲库在最前，小爱在最后。</summary>
    public static IReadOnlyList<string> For(IReadOnlyList<string> enabled, CommandFlowRecord? flow)
    {
        var wanted = enabled.Concat(flow?.Stages.Where(stage => stage.Asked).Select(stage => stage.Key) ?? []).ToList();
        var hit = flow is null ? "" : HitOf(flow);
        if (hit is not ("" or "library" or "xiaomi" or "error")) wanted.Add(hit);
        var servers = wanted.Where(SourceNames.IsServer).Distinct().ToList();
        var builtin = Builtin.Where(name => wanted.Contains(name) || servers.Count == 0 && enabled.Count == 0).ToList();
        if (builtin.Count == 0 && servers.Count == 0) builtin.AddRange(Builtin);
        var lanes = new List<string> { "library" };
        lanes.AddRange(servers);
        lanes.AddRange(builtin);
        // 外部网址、平台还不清楚的在线歌走自己的河道，不冒充曲库
        if (hit is not ("" or "xiaomi" or "error") && !lanes.Contains(hit)) lanes.Add(hit);
        lanes.Add("xiaomi");
        return lanes;
    }
}

/// <summary>
/// 四段线各亮了多少（0 到 1）：听到、去问、问到、出声。后一段总等前一段走完，
/// 实时消息来得再快也不会跳着亮，也不会先亮音箱。
/// </summary>
public sealed class FlowMotion
{
    private float _hear, _into, _out, _trunk;

    public float Hear => Smooth(_hear);
    public float Into => Smooth(_into);
    public float Out => Smooth(_out);
    public float Trunk => Smooth(_trunk);
    public bool Arrived => _into >= 1;
    public bool Landed => _trunk >= 1;

    public void Reset() => _hear = _into = _out = _trunk = 0;

    /// <summary>往前走 seconds 秒；返回线是不是已经走完。</summary>
    public bool Step(CommandFlowRecord flow, float seconds)
    {
        var p = flow.Progress ?? new FlowProgress();
        var native = flow.Decision == "native";
        var reach = native || p.Taking || p.Landed ? 1f : .5f;
        // 等音箱回话时先走到一半多一点，确认了再接上
        var trunk = native ? 0 : p.Landed ? 1f : p.Taking && p.Open ? .7f : 0;
        if (!p.Open && !p.Landed) _trunk = 0; // 没接管成，走到一半的那截收回去
        Move(ref _hear, 1, p.Pushed ? 200 : Pace(p.HeardMs, 1200), ref seconds);
        if (_hear >= 1) Move(ref _into, p.Decided ? 1 : 0, Pace(p.LookupMs, 1500), ref seconds);
        if (_into >= 1) Move(ref _out, reach, 380, ref seconds);
        if (_out >= 1) Move(ref _trunk, trunk, p.Landed ? Pace(p.TakeoverMs, 1800) : 2400, ref seconds);
        return _hear >= 1 && (!p.Decided || _into >= 1 && _out >= reach && (reach < 1 || _trunk >= trunk));
    }

    private static float Pace(int ms, int most) => Math.Clamp(ms, 280, most);
    private static float Smooth(float x) => x * x * (3 - 2 * x);

    private static void Move(ref float value, float target, float ms, ref float seconds)
    {
        if (value >= target) return;
        var next = Math.Min(target, value + seconds * 1000 / ms);
        seconds = Math.Max(0, seconds - (next - value) * ms / 1000);
        value = next;
    }
}

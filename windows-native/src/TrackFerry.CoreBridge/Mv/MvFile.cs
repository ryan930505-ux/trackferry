using System.Net;

namespace TrackFerry.CoreBridge.Mv;

/// <summary>
/// 按位置读服务端上的视频原文件。系统播放器自己取流时带不了请求头，
/// 所以由这里带着登录分段读，令牌只在请求头里，不进地址。
/// 读过的小块留一些在内存里，拖动和音画交错读时不用反复重连。
/// </summary>
/// <param name="open">从某个位置开始取；第二个参数是上次的 ETag，文件换过就不接着拼。</param>
public sealed class MvFile(Func<long, string, CancellationToken, Task<HttpResponseMessage>> open) : IDisposable
{
    public const int Block = 256 * 1024;
    private const int Kept = 96;    // 24 MB
    private const int Ahead = 16;   // 多读 4 MB，网络抖一下不会卡
    private const int Attempts = 4;

    private sealed class Line(HttpResponseMessage response, Stream body, long at) : IDisposable
    {
        public Stream Body => body;
        public long At { get; set; } = at;
        public void Dispose()
        {
            body.Dispose();
            response.Dispose();
        }
    }

    private readonly SemaphoreSlim _gate = new(1, 1);
    private readonly CancellationTokenSource _closed = new();
    private readonly Dictionary<long, byte[]> _blocks = [];
    private readonly LinkedList<long> _order = [];
    private readonly List<Line> _lines = []; // 画面和声音分开存的文件要两头读，留两条连接
    private string _tag = "";
    private int _reading;
    private int _preparing;

    public long Size { get; private set; }
    public string ContentType { get; private set; } = "";
    public MvTrouble Trouble { get; private set; }

    /// <summary>重连前等多久；测试里设成 0。</summary>
    public TimeSpan Pause { get; init; } = TimeSpan.FromMilliseconds(600);
    /// <summary>多久收不到数据就算断了。</summary>
    public TimeSpan Patience { get; init; } = TimeSpan.FromSeconds(15);

    /// <summary>先读开头：文件在不在、有多大、登录还有没有效，这时就知道。</summary>
    public async Task OpenAsync(CancellationToken ct = default)
    {
        using var both = CancellationTokenSource.CreateLinkedTokenSource(ct, _closed.Token);
        await _gate.WaitAsync(both.Token).ConfigureAwait(false);
        try { await FetchAsync(0, both.Token).ConfigureAwait(false); }
        finally { _gate.Release(); }
    }

    /// <summary>从 <paramref name="position"/> 读，返回读到的字节数，到末尾是 0。连不上时抛出 <see cref="MvException"/>。</summary>
    public async Task<int> ReadAsync(long position, Memory<byte> into, CancellationToken ct = default)
    {
        if (position < 0 || position >= Size || into.Length == 0) return 0;
        using var both = CancellationTokenSource.CreateLinkedTokenSource(ct, _closed.Token);
        var done = 0;
        Interlocked.Increment(ref _reading);
        try
        {
            while (done < into.Length && position + done < Size)
            {
                var at = position + done;
                var index = at / Block;
                byte[] block;
                await _gate.WaitAsync(both.Token).ConfigureAwait(false);
                try { block = await FetchAsync(index, both.Token).ConfigureAwait(false); }
                finally { _gate.Release(); }
                var skip = (int)(at - index * Block);
                var take = Math.Min(block.Length - skip, into.Length - done);
                if (take <= 0) break;
                block.AsMemory(skip, take).CopyTo(into[done..]);
                done += take;
            }
        }
        finally { Interlocked.Decrement(ref _reading); }
        _ = PrepareAsync((position + done) / Block);
        return done;
    }

    /// <summary>趁没人在读，把后面几块先取来；取不到不要紧，真读到那里再说。</summary>
    private async Task PrepareAsync(long from)
    {
        if (Interlocked.Exchange(ref _preparing, 1) == 1) return;
        try
        {
            for (var index = from; index < from + Ahead && index * Block < Size; index++)
            {
                if (Volatile.Read(ref _reading) > 0) return;
                await _gate.WaitAsync(_closed.Token).ConfigureAwait(false);
                try
                {
                    if (!_blocks.ContainsKey(index)) await FetchAsync(index, _closed.Token, attempts: 1).ConfigureAwait(false);
                }
                finally { _gate.Release(); }
            }
        }
        catch { }
        finally { Interlocked.Exchange(ref _preparing, 0); }
    }

    private async Task<byte[]> FetchAsync(long index, CancellationToken ct, int attempts = Attempts)
    {
        if (_blocks.TryGetValue(index, out var known))
        {
            _order.Remove(index);
            _order.AddLast(index);
            return known;
        }
        var trouble = MvTrouble.Offline;
        for (var attempt = 0; attempt < attempts; attempt++)
        {
            if (attempt > 0 && Pause > TimeSpan.Zero) await Task.Delay(Pause * attempt, ct).ConfigureAwait(false);
            Line? line = null;
            try
            {
                line = await LineAtAsync(index * Block, ct).ConfigureAwait(false);
                var block = new byte[(int)Math.Min(Block, Size - index * Block)];
                for (var got = 0; got < block.Length;)
                {
                    using var wait = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    wait.CancelAfter(Patience);
                    var n = await line.Body.ReadAsync(block.AsMemory(got), wait.Token).ConfigureAwait(false);
                    if (n == 0) throw new IOException("传到一半断了");
                    got += n;
                    line.At += n;
                }
                Keep(index, block);
                Trouble = MvTrouble.None;
                return block;
            }
            catch (MvException error)
            {
                if (attempts == Attempts) Trouble = error.Trouble; // 预读失败不算数
                throw;
            }
            catch (Exception) when (!ct.IsCancellationRequested)
            {
                Hang(line);
                trouble = Size > 0 ? MvTrouble.Cut : MvTrouble.Offline;
            }
            catch
            {
                Hang(line); // 读到一半被取消，剩下的位置对不上了
                throw;
            }
        }
        if (attempts == Attempts) Trouble = trouble;
        throw new MvException(trouble);
    }

    /// <summary>有正好读到这里的连接就接着用，否则另开一条。</summary>
    private async Task<Line> LineAtAsync(long position, CancellationToken ct)
    {
        if (_lines.Find(x => x.At == position) is { } ready)
        {
            _lines.Remove(ready);
            _lines.Add(ready);
            return ready;
        }
        using var wait = CancellationTokenSource.CreateLinkedTokenSource(ct);
        wait.CancelAfter(Patience);
        var response = await open(position, _tag, wait.Token).ConfigureAwait(false);
        try
        {
            switch (response.StatusCode)
            {
                case HttpStatusCode.PartialContent when response.Content.Headers.ContentRange is { From: { } from, Length: { } total } && from == position && (Size == 0 || total == Size):
                    Size = total;
                    break;
                case HttpStatusCode.OK when position == 0 && Size == 0 && response.Content.Headers.ContentLength is { } whole:
                    Size = whole; // 空文件或不支持分段
                    break;
                case HttpStatusCode.NotFound:
                    throw new MvException(MvTrouble.Gone);
                case HttpStatusCode.Unauthorized or HttpStatusCode.Forbidden:
                    throw new MvException(MvTrouble.SignedOut);
                case HttpStatusCode.OK or HttpStatusCode.PartialContent or HttpStatusCode.RequestedRangeNotSatisfiable:
                    throw new MvException(MvTrouble.Cut); // 文件换过了，和前面读的拼不到一起
                default:
                    throw new HttpRequestException($"服务器返回 {(int)response.StatusCode}");
            }
            if (Size <= 0) throw new MvException(MvTrouble.Undecodable);
            if (response.Headers.ETag is { IsWeak: false } tag) _tag = tag.ToString();
            ContentType = response.Content.Headers.ContentType?.MediaType ?? "";
            var line = new Line(response, await response.Content.ReadAsStreamAsync(ct).ConfigureAwait(false), position);
            if (_lines.Count >= 2) Hang(_lines[0]);
            _lines.Add(line);
            return line;
        }
        catch
        {
            response.Dispose();
            throw;
        }
    }

    private void Keep(long index, byte[] block)
    {
        _blocks[index] = block;
        _order.AddLast(index);
        while (_order.Count > Kept)
        {
            _blocks.Remove(_order.First!.Value);
            _order.RemoveFirst();
        }
    }

    private void Hang(Line? line)
    {
        if (line is null) return;
        _lines.Remove(line);
        line.Dispose();
    }

    public void Dispose()
    {
        if (_closed.IsCancellationRequested) return;
        _closed.Cancel();
        _ = Task.Run(async () =>
        {
            await _gate.WaitAsync().ConfigureAwait(false); // 正在读的那个先退出来
            try
            {
                foreach (var line in _lines) line.Dispose();
                _lines.Clear();
                _blocks.Clear();
                _order.Clear();
            }
            finally { _gate.Release(); }
        });
    }
}

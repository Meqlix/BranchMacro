
using System.Drawing.Imaging;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace BranchMacro;

enum Kind { Tap, Repeat, Hold, Swipe, Image }
sealed record Step
{
    public Guid Id { get; init; } = Guid.NewGuid();
    public string Name { get; init; } = "";
    public Kind Kind { get; init; }
    public int X { get; init; }
    public int Y { get; init; }
    public int EndX { get; init; }
    public int EndY { get; init; }
    public int Delay { get; init; }
    public int Duration { get; init; } = 500;
    public int Count { get; init; } = 3;
    public int Interval { get; init; } = 80;
    public int Similarity { get; init; } = 95;
    public bool TapCenter { get; init; }
    public byte[]? Template { get; init; }
    public Guid Yes { get; init; }
    public Guid No { get; init; }
    public static readonly Guid End = new("ffffffff-ffff-ffff-ffff-ffffffffffff");
    public static readonly string[] Names = ["タップ", "連打", "長押し", "スワイプ", "画像条件"];
}

sealed record Macro(int Version, int Width, int Height, int Loops, List<Step> Steps)
{
    public static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web)
    {
        WriteIndented = true, Converters = { new JsonStringEnumConverter() }
    };

    public void Validate()
    {
        if (Version != 1 || Width is < 1 or > 16384 || Height is < 1 or > 16384
            || Loops is < 0 or > 1000000 || Steps is null || Steps.Count is < 1 or > 10000
            || Steps.Any(s => s == null))
            throw new InvalidDataException("マクロの形式・画面サイズ・操作数を確認してください。");
        var ids = Steps.Select(s => s.Id).ToHashSet();
        if (ids.Count != Steps.Count || ids.Contains(Guid.Empty) || ids.Contains(Step.End))
            throw new InvalidDataException("操作IDが無効です。");
        for (int i = 0; i < Steps.Count; i++)
        {
            var s = Steps[i];
            bool InFrame(int x, int y) => x >= 0 && x < Width && y >= 0 && y < Height;
            bool Target(Guid id) => id == Guid.Empty || id == Step.End || Steps.FindIndex(t => t.Id == id) >= 0;
            if (!Enum.IsDefined(s.Kind) || s.Delay is < 0 or > 3600000 || s.Duration is < 50 or > 10000
                || s.Count is < 1 or > 10000 || s.Interval is < 0 or > 3600000
                || (s.Kind != Kind.Image && !(s.Kind == Kind.Tap && s.TapCenter) && !InFrame(s.X, s.Y))
                || (s.Kind == Kind.Swipe && !InFrame(s.EndX, s.EndY))
                || (s.Kind == Kind.Image && (s.Similarity is < 70 or > 100 || s.Template is not { Length: > 0 and <= 2000000 }
                    || !Target(s.Yes) || !Target(s.No))))
                throw new InvalidDataException($"{i + 1} 行目の座標・設定・分岐先を確認してください。分岐先には存在する行を指定してください。");
            if (s.Kind == Kind.Image) ImageMatch.Validate(s.Template!, Width, Height);
        }
    }

    public static void Save(string file, Macro macro)
    {
        macro.Validate();
        var data = JsonSerializer.SerializeToUtf8Bytes(macro, Json);
        if (data.Length > 24_000_000) throw new IOException("マクロファイルが大きすぎます。");
        var temp = file + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllBytes(temp, data);
            File.Move(temp, file, true);
        }
        finally { File.Delete(temp); }
    }

    public static Macro Load(string file)
    {
        using var input = File.OpenRead(file);
        if (input.Length > 24_000_000) throw new IOException("マクロファイルが大きすぎます。");
        var macro = JsonSerializer.Deserialize<Macro>(input, Json) ?? throw new InvalidDataException("マクロが空です。");
        macro.Validate();
        return macro;
    }
}

sealed class Runner(Api? api, Device device, Geometry geometry)
{
    const int Ttl = 30;
    readonly string path = Api.Path(device);
    string? token;

    public async Task Session(Func<CancellationToken, Task> action, CancellationToken stop)
    {
        if (device.IsAndroid)
        {
            stop.ThrowIfCancellationRequested();
            await action(stop);
            return;
        }
        using var run = CancellationTokenSource.CreateLinkedTokenSource(stop);
        Task? renew = null;
        Exception? failure = null;
        try
        {
            stop.ThrowIfCancellationRequested();
            // Let acquire finish on Stop so a returned token can always be released.
            var lease = await Acquire();
            token = lease.SessionToken;
            if (string.IsNullOrWhiteSpace(token)) throw new IOException("制御セッションのトークンがありません。");
            renew = Renew(run);
            await action(run.Token);
        }
        catch (Exception ex) { failure = ex; }
        finally
        {
            await run.CancelAsync();
            try { if (renew != null) await renew; }
            catch (Exception ex) { if (failure is null or OperationCanceledException) failure = ex; }
            if (token != null)
            {
                try { await api!.Send(path + "/control/release", CancellationToken.None, token: token, timeout: 3, post: true); }
                catch (Exception ex)
                {
                    var detail = failure is null or OperationCanceledException ? "" : failure.Message + " ";
                    failure = new IOException(detail + "制御の解放を確認できませんでした。セッションは期限切れで解放されます。", ex);
                }
            }
        }
        if (failure != null) System.Runtime.ExceptionServices.ExceptionDispatchInfo.Capture(failure).Throw();
    }

    Task<Lease> Acquire() => api!.Read<Lease>(path + "/control/acquire", CancellationToken.None,
        new { durationSeconds = Ttl }, token);

    async Task Renew(CancellationTokenSource run)
    {
        try
        {
            while (true)
            {
                await Task.Delay(TimeSpan.FromSeconds(8), run.Token);
                var lease = await Acquire();
                if (string.IsNullOrWhiteSpace(lease.SessionToken)) throw new IOException("制御セッションの更新に失敗しました。");
                token = lease.SessionToken;
            }
        }
        catch (OperationCanceledException) when (run.IsCancellationRequested) { }
        catch
        {
            await run.CancelAsync();
            throw;
        }
    }

    public async Task Gesture(Step s, CancellationToken ct)
    {
        int count = s.Kind == Kind.Repeat ? s.Count : 1;
        if (device.IsAndroid)
        {
            for (int i = 0; i < count; i++)
            {
                ct.ThrowIfCancellationRequested();
                switch (s.Kind)
                {
                    case Kind.Hold: await Adb.LongPress(device, s.X, s.Y, s.Duration, ct); break;
                    case Kind.Swipe: await Adb.Swipe(device, s.X, s.Y, s.EndX, s.EndY, s.Duration, ct); break;
                    default: await Adb.Tap(device, s.X, s.Y, ct); break;
                }
                if (i + 1 < count) await Task.Delay(s.Interval, ct);
            }
            return;
        }
        var version = geometry.Version;
        var (route, body) = s.Kind switch
        {
            Kind.Hold => ("long-press", (object)new { x = s.X, y = s.Y, duration = s.Duration / 1000.0, geometryVersion = version }),
            Kind.Swipe => ("swipe", (object)new { x1 = s.X, y1 = s.Y, x2 = s.EndX, y2 = s.EndY, duration = s.Duration / 1000.0, geometryVersion = version }),
            _ => ("tap", (object)new { x = s.X, y = s.Y, geometryVersion = version })
        };
        for (int i = 0; i < count; i++)
        {
            ct.ThrowIfCancellationRequested();
            await api!.Send(path + "/input/" + route, ct, body, token, timeout: 12);
            if (i + 1 < count) await Task.Delay(s.Interval, ct);
        }
    }

    public async Task Play(Macro macro, Action<long, int> progress, CancellationToken ct)
    {
        var positions = macro.Steps.Select((s, i) => (s.Id, i)).ToDictionary(pair => pair.Id, pair => pair.i);
        for (long loop = 1; macro.Loops == 0 || loop <= macro.Loops; loop++)
        {
            Point? matchedCenter = null;
            for (int index = 0; index < macro.Steps.Count;)
            {
                ct.ThrowIfCancellationRequested();
                var s = macro.Steps[index];
                progress(loop, index);
                await Task.Delay(s.Delay, ct);
                if (s.Kind != Kind.Image)
                {
                    var action = s;
                    if (s.Kind == Kind.Tap && s.TapCenter)
                    {
                        if (matchedCenter is not Point center)
                            throw new IOException("一致した画像の座標がありません。先に画像条件で一致させてください。");
                        action = s with { X = center.X, Y = center.Y };
                    }
                    await Gesture(action, ct);
                    index++;
                    continue;
                }
                var png = device.IsAndroid
                    ? await Adb.Screenshot(device, ct)
                    : await api!.Send(path + "/screenshot", ct, timeout: 11);
                var matched = await Task.Run(() => ImageMatch.Find(png, s.Template!, s.Similarity, geometry, ct), ct);
                if (matched is Point foundCenter)
                {
                    matchedCenter = foundCenter;
                    if (s.TapCenter) await Gesture(new Step { Kind = Kind.Tap, X = foundCenter.X, Y = foundCenter.Y }, ct);
                }
                var target = matched != null ? s.Yes : s.No;
                index = target == Step.End ? macro.Steps.Count : target == Guid.Empty ? index + 1 : positions[target];
            }
        }
    }
}

static class ImageMatch
{
    public static Bitmap Decode(byte[] png)
    {
        using var stream = new MemoryStream(png, false);
        using var image = Image.FromStream(stream);
        return new Bitmap(image);
    }

    public static void Validate(byte[] template, int width, int height)
    {
        ReadOnlySpan<byte> png = template;
        if (png.Length < 33 || !png[..8].SequenceEqual(new byte[] {137,80,78,71,13,10,26,10})
            || !png.Slice(12, 4).SequenceEqual("IHDR"u8))
            throw new InvalidDataException("条件画像はPNG形式で指定してください。");
        int w = System.Buffers.Binary.BinaryPrimitives.ReadInt32BigEndian(png[16..]);
        int h = System.Buffers.Binary.BinaryPrimitives.ReadInt32BigEndian(png[20..]);
        if (w < 4 || h < 4 || w > Math.Min(width, 2048) || h > Math.Min(height, 2048))
            throw new InvalidDataException("条件画像は各辺4～2048pxで、画面内に収まるサイズにしてください。");
        using var decoded = Decode(template);
    }

    public static unsafe Point? Find(byte[] frame, byte[] png, int similarity, Geometry geo, CancellationToken ct)
    {
        using var screen = Decode(frame);
        using var template = Decode(png);
        if (screen.Width != geo.Width || screen.Height != geo.Height)
            throw new IOException("画像判定中に画面サイズが変わりました。");
        if (template.Width > screen.Width || template.Height > screen.Height) return null;
        var screenBits = screen.LockBits(new(0, 0, screen.Width, screen.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
        try
        {
            var templateBits = template.LockBits(new(0, 0, template.Width, template.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            try
            {
                int tw = template.Width, th = template.Height;
                var samples = new List<(int X, int Y, int Color, int Grad)>();
                int strideX = Math.Max(1, tw / 32), strideY = Math.Max(1, th / 24);
                int At(int x, int y) => *(int*)((byte*)templateBits.Scan0 + y * templateBits.Stride + x * 4);
                for (int y = 0; y < th; y += strideY)
                    for (int x = 0; x < tw; x += strideX)
                    {
                        int color = At(x, y);
                        if ((uint)color >> 24 < 128) continue;
                        int grad = (x > 0 ? Error(color, At(x - 1, y)) : 0) + (y > 0 ? Error(color, At(x, y - 1)) : 0);
                        samples.Add((x, y, color, grad));
                    }
                if (samples.Count == 0) throw new InvalidDataException("条件画像に不透明なサンプルがありません。");
                // Contour-weighted anchors: strongest edges first, spread across the template.
                int anchorCount = Math.Min(12, samples.Count);
                var anchors = samples.OrderByDescending(s => s.Grad).Take(anchorCount).ToArray();
                int budget = (int)((100 - similarity) * 765L * samples.Count / 100);
                int best = int.MaxValue;
                Point? found = null;
                var sample = samples.ToArray();
                for (int y = 0; y <= screen.Height - th; y++)
                {
                    ct.ThrowIfCancellationRequested();
                    for (int x = 0; x <= screen.Width - tw; x++)
                    {
                        int limit = Math.Min(budget, best == int.MaxValue ? budget : best - 1);
                        var origin = (byte*)screenBits.Scan0 + y * screenBits.Stride + x * 4;
                        int coarse = 0;
                        foreach (var a in anchors)
                        {
                            coarse += Error(a.Color, *(int*)(origin + a.Y * screenBits.Stride + a.X * 4));
                            if (coarse > limit) break;
                        }
                        // Anchors are a subset of all samples, so their error is a lower bound.
                        if (coarse > limit) continue;
                        int error = 0;
                        foreach (var s in sample)
                        {
                            error += Error(s.Color, *(int*)(origin + s.Y * screenBits.Stride + s.X * 4));
                            if (error > limit) break;
                        }
                        if (error > limit) continue;
                        best = error;
                        found = new Point(x + tw / 2, y + th / 2);
                        if (error == 0) return found;
                    }
                }
                return found;
            }
            finally { template.UnlockBits(templateBits); }
        }
        finally { screen.UnlockBits(screenBits); }
    }

    static int Error(int a, int b) => Math.Abs((a & 255) - (b & 255))
        + Math.Abs(((a >> 8) & 255) - ((b >> 8) & 255))
        + Math.Abs(((a >> 16) & 255) - ((b >> 16) & 255));
}
using System.Collections.Concurrent;
using System.Drawing.Imaging;
using System.Net;


using System.Text.Json;

namespace BranchMacro;

static class Verification
{
    static readonly Geometry Geo = new(80, 60, "geometry-test", "capturePixels");
    static readonly Device Phone = new("mock", "test", "USB");

    public static async Task<int> Local(string report)
    {
        var result = new List<string>();
        try
        {
            var api = new Api(KeysStore.FromMirror());
            var devices = await api.Read<DeviceList>("devices", CancellationToken.None);
            result.Add($"認証付き端末一覧: 成功、{devices.Devices.Length} 件");
            foreach (var device in devices.Devices)
            {
                var path = Api.Path(device);
                var state = await api.Read<Status>(path + "/status", CancellationToken.None);
                result.Add($"端末状態: online={state.Online}, capturing={state.Capturing}, control={state.Control?.Available == true}");
                if (!state.Online || !state.Capturing || state.Geometry is not { Valid: true } geo) continue;
                var data = await api.Send(path + "/screenshot", CancellationToken.None, timeout: 11);
                using var bitmap = ImageMatch.Decode(data);
                Require(bitmap.Size == new Size(geo.Width, geo.Height), "実機画面とgeometryの寸法");
                result.Add($"実機PNG: {bitmap.Width} × {bitmap.Height} px");
                if (state.Control?.Available != true) continue;
                // No gesture is sent to the user's current iPhone screen.
                await new Runner(api, device, geo).Session(async ct =>
                {
                    var held = await api.Read<Status>(path + "/status", ct);
                    Require(held.Online && held.Capturing && held.Control?.Available == true
                        && held.Geometry == geo, "取得中の実機状態とgeometry");
                    await Task.Delay(8500, ct);
                }, CancellationToken.None);
                result.Add("実機制御セッション取得・更新・解放: 成功");
                break;
            }
            return 0;
        }
        catch (Exception ex)
        {
            result.Add("実機検証: " + ex.GetType().Name + " " + ex.Message);
            return 1;
        }
        finally { File.WriteAllLines(report, result); }
    }

    public static int Run(string report)
    {
        var result = new List<string>();
        try
        {
            using (var window = new Studio())
            {
                window.CreateControl();
                Require(window.Controls.Count > 0, "Windows GUI初期化");
                window.Show();
                Application.DoEvents();
                Require(window.Visible && window.IsHandleCreated, "Windows GUI表示");
                window.Close();
            }
            result.Add("Windows GUI初期化と表示");
            Exercise(result).GetAwaiter().GetResult();
            return 0;
        }
        catch (Exception ex)
        {
            result.Add(ex.ToString());
            return 1;
        }
        finally { File.WriteAllLines(report, result); }
    }

    static async Task Exercise(List<string> result)
    {
        using var screen = new Bitmap(80, 60);
        using (var paint = Graphics.FromImage(screen))
        {
            paint.Clear(Color.Black);
            paint.FillRectangle(Brushes.Red, 30, 25, 10, 10);
            paint.FillRectangle(Brushes.Blue, 32, 27, 4, 5);
        }
        using var template = screen.Clone(new Rectangle(30, 25, 10, 10), PixelFormat.Format32bppArgb);
        using var absent = new Bitmap(10, 10);
        using (var paint = Graphics.FromImage(absent)) paint.Clear(Color.White);
        static byte[] Png(Bitmap bmp)
        {
            using var stream = new MemoryStream();
            bmp.Save(stream, ImageFormat.Png);
            return stream.ToArray();
        }
        var frame = Png(screen);
        var pattern = Png(template);
        var missing = Png(absent);
        Require(ImageMatch.Find(frame, pattern, 100, Geo, default) == new Point(35, 30), "画像一致と中心座標");
        Require(ImageMatch.Find(frame, missing, 100, Geo, default) == null, "画像不一致");
        var parsedAdb = Adb.ParseDevices("List of devices attached\nR5CT1234567 device product:dm1q model:SM_S911B transport_id:1\n192.168.1.50:5555 device model:Pixel_8\nBAD001 unauthorized\n");
        Require(parsedAdb.Length == 2 && parsedAdb[0].IsAndroid && parsedAdb[0].Name == "SM S911B" && parsedAdb[0].Connection == "Android (USB)"
            && parsedAdb[1].Name == "Pixel 8" && parsedAdb[1].Connection == "Android (Wi-Fi)", "ADB端末一覧パース");
        Require(Adb.PngSize(frame) == (80, 60), "ADB PNG寸法解析");

        using var fake = new FakeApi(frame);
        using var http = new HttpClient(fake);
        var api = new Api("test-key", http);
        var deviceList = await api.Read<DeviceList>("devices", default);
        Require(deviceList.Devices.Single().Id == Phone.Id, "device id");
        var status = await api.Read<Status>(Api.Path(Phone) + "/status", default);
        Require(status.Geometry == Geo, "geometry");
        var skip = new Step { Kind = Kind.Tap, X = 13 };
        var matchedTap = new Step { Kind = Kind.Tap, TapCenter = true };
        var repeat = new Step { Kind = Kind.Repeat, Count = 2, X = 20, Interval = 50 };
        var branch = new Step { Kind = Kind.Image, Template = pattern, Similarity = 100, Yes = matchedTap.Id, No = Step.End };
        var stopBranch = new Step { Kind = Kind.Image, Template = missing, Similarity = 100, TapCenter = true, No = Step.End };
        var macro = new Macro(1, Geo.Width, Geo.Height, 2,
            [new() { Delay = 50, X = 2 }, branch, skip, matchedTap, repeat, new() { Kind = Kind.Hold, Duration = 250 },
                new() { Kind = Kind.Swipe, Duration = 80, EndX = 50, EndY = 30 }, stopBranch, skip with { Id = Guid.NewGuid() }]);
        var temporary = Path.Combine(Path.GetTempPath(), "BranchMacro-test-" + Guid.NewGuid() + ".json");
        try
        {
            Macro.Save(temporary, macro);
            var saved = Macro.Load(temporary);
            Require(saved.Steps[1].Yes == matchedTap.Id && saved.Steps[3].TapCenter && saved.Loops == 2, "保存と読み込み");
            macro = saved;
        }
        finally { File.Delete(temporary); }

        fake.Events.Clear();
        var runner = new Runner(api, Phone, Geo);
        await runner.Session(ct => runner.Play(macro, (_, _) => { }, ct), default);
        var events = fake.Events.ToArray();
        var expected = new[] { "acquire", "tap:2", "screenshot", "tap:35", "tap:20", "tap:20", "long-press:0.25", "swipe:50", "screenshot",
            "tap:2", "screenshot", "tap:35", "tap:20", "tap:20", "long-press:0.25", "swipe:50", "screenshot", "release" };
        Require(events.Select(e => e.Name).SequenceEqual(expected), "操作の順序・中心タップ・連打・長押し・スワイプ・両分岐・回数指定");
        Require(events[1].At - events[0].At >= 35 && events[5].At - events[4].At >= 35, "待機と連打間隔");
        result.Add("画像一致・不一致、JSON往復、操作順序、ミリ秒待機、連打、長押し、スワイプ、2周再生");

        fake.Events.Clear();
        using (var cancel = new CancellationTokenSource())
        {
            runner = new Runner(api, Phone, Geo);
            await Expect<OperationCanceledException>(() => runner.Session(
                ct => runner.Play(macro with { Loops = 0 }, (loop, _) => { if (loop == 2) cancel.Cancel(); }, ct), cancel.Token));
        }
        Require(fake.Events.Last().Name == "release", "無限ループ停止時の解放");
        result.Add("無限ループからのキャンセルと制御解放");

        fake.Events.Clear();
        fake.FailInput = true;
        runner = new Runner(api, Phone, Geo);
        await Expect<ApiError>(() => runner.Session(ct => runner.Play(macro, (_, _) => { }, ct), default));
        Require(fake.Events.Select(e => e.Name).SequenceEqual(new[] { "acquire", "tap:2", "release" }), "エラー時の停止と解放");
        fake.FailInput = false;
        result.Add("入力エラー後の停止・解放・再送なし");

        fake.Events.Clear();
        runner = new Runner(api, Phone, Geo);
        using (var cancel = new CancellationTokenSource())
        {
            var playing = runner.Session(ct => runner.Gesture(new Step { Kind = Kind.Hold, Duration = 333 }, ct), cancel.Token);
            await fake.Held.Task.WaitAsync(TimeSpan.FromSeconds(5));
            cancel.Cancel();
            await Expect<OperationCanceledException>(() => playing);
        }
        Require(fake.Events.Last().Name == "release", "処理中ジェスチャーを停止できる");
        result.Add("長押し送信中のキャンセルと別リクエストでの解放");

        fake.Events.Clear();
        runner = new Runner(api, Phone, Geo);
        await runner.Session(ct => Task.Delay(8500, ct), default);
        Require(fake.Events.Select(e => e.Name).SequenceEqual(new[] { "acquire", "renew", "release" }), "制御更新");
        result.Add("8秒ごとの制御セッション更新");
    }

    static void Require(bool condition, string name)
    {
        if (!condition) throw new InvalidOperationException("検証失敗: " + name);
    }

    static async Task Expect<T>(Func<Task> work) where T : Exception
    {
        try { await work(); }
        catch (T) { return; }
        throw new InvalidOperationException("期待した例外が返りませんでした: " + typeof(T).Name);
    }


    sealed class FakeApi(byte[] frame) : HttpMessageHandler
    {
        public readonly ConcurrentQueue<(string Name, long At)> Events = new();
        public readonly TaskCompletionSource Held = new(TaskCreationOptions.RunContinuationsAsynchronously);
        public volatile bool FailInput;

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            var action = request.RequestUri!.Segments.Last();
            var session = request.Headers.TryGetValues("X-Control-Session", out var headers) ? headers.Single() : null;
            string name = action;
            object? payload = new { dispatched = true };
            var status = HttpStatusCode.OK;
            Require(request.RequestUri.Host == "127.0.0.1" && request.RequestUri.Port == 17890, "ローカルAPI URL");
            Require(request.Headers.GetValues("X-API-Key").Single() == "test-key", "APIキーをヘッダーで送信");
            switch (action)
            {
                case "devices": payload = new DeviceList([Phone]); break;
                case "status": payload = new Status(true, true, new(true), Geo, new(true, true, true, true)); break;
                case "acquire":
                    name = session == null ? "acquire" : "renew";
                    Require(request.Method == HttpMethod.Post && session is null or "lease", "制御取得・更新ヘッダー");
                    payload = new Lease("lease", DateTimeOffset.UtcNow.AddSeconds(30));
                    break;
                case "release":
                    Require(request.Method == HttpMethod.Post && session == "lease", "制御解放ヘッダー");
                    status = HttpStatusCode.NoContent;
                    payload = null;
                    break;
                case "screenshot": break;
                default:
                    Require(request.Method == HttpMethod.Post && session == "lease", "入力セッション");
                    using (var doc = JsonDocument.Parse(await request.Content!.ReadAsByteArrayAsync(ct)))
                    {
                        var body = doc.RootElement;
                        Require(body.GetProperty("geometryVersion").GetString() == Geo.Version, "座標バージョン");
                        name += ":" + (action switch
                        {
                            "tap" => body.GetProperty("x").GetRawText(),
                            "long-press" => body.GetProperty("duration").GetRawText(),
                            _ => body.GetProperty("x2").GetRawText()
                        });
                    }
                    status = FailInput ? HttpStatusCode.Conflict : HttpStatusCode.Accepted;
                    if (FailInput) payload = new { error = new { code = "GEOMETRY_CHANGED" } };
                    break;
            }
            Events.Enqueue((name, Environment.TickCount64));
            if (name == "long-press:0.333")
            {
                Held.TrySetResult();
                await Task.Delay(2500, ct);
            }
            byte[] data = action == "screenshot" ? frame : payload == null ? [] :
                JsonSerializer.SerializeToUtf8Bytes(payload, new JsonSerializerOptions(JsonSerializerDefaults.Web));
            return new HttpResponseMessage(status) { Content = new ByteArrayContent(data) };
        }
    }
}


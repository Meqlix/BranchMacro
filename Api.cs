using System.Net;
using System.Net.Http.Json;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace BranchMacro;

sealed record Device(string Id, string Name, string Connection, bool IsAndroid = false)
{
    public override string ToString() => $"{Name}  ·  {Connection}";
}
sealed record DeviceList(Device[] Devices);
sealed record Geometry(int Width, int Height, string Version, string CoordinateSpace)
{
    public bool Valid => Width > 0 && Height > 0 && !string.IsNullOrWhiteSpace(Version)
        && CoordinateSpace == "capturePixels";
}
sealed record Capabilities(bool Tap, bool LongPress, bool Swipe, bool Screenshot);
sealed record ControlState(bool Available);
sealed record Status(bool Online, bool Capturing, ControlState? Control, Geometry? Geometry, Capabilities? Capabilities);
sealed record Lease(string SessionToken, DateTimeOffset ExpiresAt);
sealed class ApiError(int status, string code) : Exception($"API エラー HTTP {status} ({code})")
{
    public int Status { get; } = status;
}

sealed class Api(string key, HttpClient? client = null)
{
    static readonly HttpClient Http = new(new SocketsHttpHandler
    {
        UseProxy = false, AllowAutoRedirect = false, UseCookies = false,
        ConnectTimeout = TimeSpan.FromSeconds(2)
    }) { Timeout = Timeout.InfiniteTimeSpan };
    static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web)
    {
        NumberHandling = JsonNumberHandling.AllowReadingFromString
    };
    readonly Uri root = new("http://127.0.0.1:17890/api/v1/");

    public static string Path(Device device) => "devices/" + Uri.EscapeDataString(device.Id);
    public async Task<T> Read<T>(string path, CancellationToken ct, object? body = null, string? token = null)
    {
        var data = await Send(path, ct, body, token).ConfigureAwait(false);
        return JsonSerializer.Deserialize<T>(data, Json) ?? throw new IOException("APIの応答が空です。");
    }

    public async Task<byte[]> Send(string path, CancellationToken ct, object? body = null,
        string? token = null, int timeout = 5, bool post = false)
    {
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(ct);
        deadline.CancelAfter(TimeSpan.FromSeconds(timeout));
        using var request = new HttpRequestMessage(body != null || post ? HttpMethod.Post : HttpMethod.Get, new Uri(root, path))
        {
            Version = HttpVersion.Version11,
            Content = body == null ? null : JsonContent.Create(body, options: Json)
        };
        request.Headers.Add("X-API-Key", key);
        if (token != null) request.Headers.Add("X-Control-Session", token);
        try
        {
            using var response = await (client ?? Http).SendAsync(request, deadline.Token).ConfigureAwait(false);
            var data = await response.Content.ReadAsByteArrayAsync(deadline.Token).ConfigureAwait(false);
            if (response.IsSuccessStatusCode) return data;
            string code = "不明";
            try
            {
                using var error = JsonDocument.Parse(data);
                code = error.RootElement.GetProperty("error").GetProperty("code").GetString() ?? code;
                if (code.Length > 64 || code.Any(c => !char.IsAsciiLetterUpper(c) && c != '_')) code = "不明";
            }
            catch (Exception ex) when (ex is JsonException or KeyNotFoundException or InvalidOperationException) { }
            throw new ApiError((int)response.StatusCode, code);
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            throw new TimeoutException("iPhoneMirror APIの応答がタイムアウトしました。");
        }
        catch (HttpRequestException)
        {
            throw new IOException("iPhoneMirror APIに接続できませんでした。");
        }
    }
}


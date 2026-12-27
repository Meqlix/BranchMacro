using System.Buffers.Binary;
using System.Diagnostics;
using System.Text;

namespace BranchMacro;

static class Adb
{
    static readonly Capabilities All = new(true, true, true, true);
    static readonly ControlState Ready = new(true);

    public static string? FindExecutable()
    {
        var candidates = new[]
        {
            Path.Combine(AppContext.BaseDirectory, "adb.exe"),
            Path.Combine(AppContext.BaseDirectory, "platform-tools", "adb.exe"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Android", "Sdk", "platform-tools", "adb.exe"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "scoop", "shims", "adb.exe"),
            @"C:\platform-tools\adb.exe"
        };
        foreach (var path in candidates)
            if (File.Exists(path)) return path;

        var envPath = Environment.GetEnvironmentVariable("PATH") ?? "";
        foreach (var dir in envPath.Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            try
            {
                var full = Path.Combine(dir.Trim(), "adb.exe");
                if (File.Exists(full)) return full;
            }
            catch { }
        }
        return null;
    }

    public static bool Available => FindExecutable() != null;

    public static async Task<Device[]> ListDevices(CancellationToken ct)
    {
        var exe = FindExecutable();
        if (exe == null) return [];
        var output = await RunText(exe, ["devices", "-l"], ct, timeout: 5).ConfigureAwait(false);
        return ParseDevices(output);
    }

    public static Device[] ParseDevices(string output)
    {
        var list = new List<Device>();
        foreach (var raw in output.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries))
        {
            var line = raw.Trim();
            if (line.StartsWith("List of devices", StringComparison.OrdinalIgnoreCase)
                || line.StartsWith('*')) continue;
            var parts = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (parts.Length < 2 || parts[1] != "device") continue;
            string id = parts[0];
            string name = id;
            foreach (var part in parts.Skip(2))
            {
                if (part.StartsWith("model:", StringComparison.OrdinalIgnoreCase))
                {
                    name = part[6..].Replace('_', ' ');
                    break;
                }
            }
            string transport = id.Contains(':') ? "Android (Wi-Fi)" : "Android (USB)";
            list.Add(new Device(id, name, transport, IsAndroid: true));
        }
        return [.. list];
    }

    public static (int Width, int Height) PngSize(ReadOnlySpan<byte> png)
    {
        if (png.Length < 24 || !png[..8].SequenceEqual(new byte[] { 137, 80, 78, 71, 13, 10, 26, 10 })
            || !png.Slice(12, 4).SequenceEqual("IHDR"u8))
            throw new IOException("Androidから有効なPNGスクリーンショットを取得できませんでした。");
        return (BinaryPrimitives.ReadInt32BigEndian(png[16..]), BinaryPrimitives.ReadInt32BigEndian(png[20..]));
    }

    public static async Task<(Status Status, byte[]? Frame)> Probe(Device device, CancellationToken ct)
    {
        var exe = FindExecutable() ?? throw new IOException("adb.exe が見つかりません。Android SDK Platform-Tools をインストールするか、BranchMacro.exe と同じフォルダに配置してください。");
        var state = (await RunText(exe, ["-s", device.Id, "get-state"], ct, timeout: 5).ConfigureAwait(false)).Trim();
        if (state != "device") return (new Status(false, false, new(false), null, All), null);
        var png = await RunBytes(exe, ["-s", device.Id, "exec-out", "screencap", "-p"], ct, timeout: 11).ConfigureAwait(false);
        var (w, h) = PngSize(png);
        var geo = new Geometry(w, h, $"adb-{w}x{h}", "capturePixels");
        return (new Status(true, true, Ready, geo, All), png);
    }

    public static async Task<byte[]> Screenshot(Device device, CancellationToken ct)
    {
        var exe = FindExecutable() ?? throw new IOException("adb.exe が見つかりません。");
        return await RunBytes(exe, ["-s", device.Id, "exec-out", "screencap", "-p"], ct, timeout: 11).ConfigureAwait(false);
    }

    public static Task Tap(Device device, int x, int y, CancellationToken ct) =>
        RunShell(device, ["input", "tap", x.ToString(), y.ToString()], ct, timeout: 12);

    public static Task LongPress(Device device, int x, int y, int durationMs, CancellationToken ct) =>
        RunShell(device, ["input", "swipe", x.ToString(), y.ToString(), x.ToString(), y.ToString(), durationMs.ToString()], ct, timeout: Math.Max(12, durationMs / 1000 + 8));

    public static Task Swipe(Device device, int x1, int y1, int x2, int y2, int durationMs, CancellationToken ct) =>
        RunShell(device, ["input", "swipe", x1.ToString(), y1.ToString(), x2.ToString(), y2.ToString(), durationMs.ToString()], ct, timeout: Math.Max(12, durationMs / 1000 + 8));

    static async Task RunShell(Device device, string[] shellArgs, CancellationToken ct, int timeout)
    {
        var exe = FindExecutable() ?? throw new IOException("adb.exe が見つかりません。");
        var args = new string[shellArgs.Length + 3];
        args[0] = "-s"; args[1] = device.Id; args[2] = "shell";
        Array.Copy(shellArgs, 0, args, 3, shellArgs.Length);
        await RunText(exe, args, ct, timeout).ConfigureAwait(false);
    }

    static async Task<string> RunText(string exe, string[] args, CancellationToken ct, int timeout) =>
        Encoding.UTF8.GetString(await RunBytes(exe, args, ct, timeout).ConfigureAwait(false));

    static async Task<byte[]> RunBytes(string exe, string[] args, CancellationToken ct, int timeout)
    {
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(ct);
        deadline.CancelAfter(TimeSpan.FromSeconds(timeout));
        var psi = new ProcessStartInfo
        {
            FileName = exe,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        foreach (var a in args) psi.ArgumentList.Add(a);
        using var proc = Process.Start(psi) ?? throw new IOException("adbプロセスを起動できませんでした。");
        using var reg = deadline.Token.Register(() => { try { if (!proc.HasExited) proc.Kill(true); } catch { } });
        using var output = new MemoryStream();
        var readOut = proc.StandardOutput.BaseStream.CopyToAsync(output, deadline.Token);
        var readErr = proc.StandardError.ReadToEndAsync(deadline.Token);
        try
        {
            await Task.WhenAll(readOut, readErr, proc.WaitForExitAsync(deadline.Token)).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            throw new TimeoutException("ADBコマンドがタイムアウトしました。");
        }
        if (proc.ExitCode != 0)
        {
            var err = (await readErr.ConfigureAwait(false)).Trim();
            throw new IOException(string.IsNullOrEmpty(err) ? $"ADBエラー (終了コード {proc.ExitCode})" : $"ADBエラー: {err}");
        }
        return output.ToArray();
    }
}

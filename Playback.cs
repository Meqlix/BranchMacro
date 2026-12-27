using System.Threading.Channels;

namespace BranchMacro;

sealed partial class Studio
{
    bool Ready(out Api? client, out Device device, out Geometry geo)
    {
        client = api;
        device = (devices.SelectedItem as Device)!;
        geo = frameGeometry!;
        if (runStop != null || listing || closing || device == null || (!device.IsAndroid && client == null) || geo == null
            || observed?.Control?.Available != true) return false;
        if (!macroSize.IsEmpty && macroSize != SizeOf(geo))
        {
            Say($"画面サイズがマクロの登録時と異なります。登録サイズ {macroSize.Width} × {macroSize.Height} px");
            return false;
        }
        return true;
    }

    void BeginRecording()
    {
        if (recording != null)
        {
            recording.Writer.TryComplete();
            record.Text = "記録";
            record.Enabled = false;
            Say("記録の終了処理中…");
            return;
        }
        if (!Ready(out var client, out var device, out var geo)) return;
        if (observed?.Capabilities?.Tap != true) { Say("この接続方式ではタップを記録できません。"); return; }
        cropping = false;
        ResetPointer();
        lastRelease = 0;
        var queue = Channel.CreateBounded<Step>(6);
        var runner = new Runner(client, device, geo);
        Run(ct => runner.Session(async active =>
        {
            recording = queue;
            record.Text = "記録終了";
            Say("記録中。画面上でクリック、押し続ける、ドラッグの操作ができます。");
            UpdateControls();
            await foreach (var s in queue.Reader.ReadAllAsync(active))
            {
                active.ThrowIfCancellationRequested();
                if (steps.Count >= 10000) throw new IOException("記録可能な操作数に達しました。");
                await runner.Gesture(s, active);
                macroSize = SizeOf(geo);
                steps.Add(s);
                AddRow(steps.Count - 1);
                SelectRow(steps.Count - 1);
            }
        }, ct), "制御を取得中…", "記録を終了しました。");
    }

    void StartPlayback()
    {
        if (steps.Count == 0 || !Ready(out var client, out var device, out var geo)) return;
        var macro = Snapshot();
        try
        {
            macro.Validate();
            var caps = observed?.Capabilities;
            if (macro.Steps.Any(s => s.Kind switch
            {
                Kind.Tap or Kind.Repeat => caps?.Tap != true,
                Kind.Hold => caps?.LongPress != true,
                Kind.Swipe => caps?.Swipe != true,
                _ => caps?.Screenshot != true || (s.TapCenter && caps?.Tap != true)
            })) throw new IOException("この端末の制御方式で使えない操作が含まれています。");
        }
        catch (Exception ex) { Say(ex.Message); return; }
        cropping = false;
        ResetPointer();
        var runner = new Runner(client, device, geo);
        Run(ct => runner.Session(active => runner.Play(macro, (loop, index) =>
        {
            SelectRow(index);
            var label = macro.Steps[index].Name;
            Say($"再生中  ·  {loop} 周目  /  #{index + 1}/{macro.Steps.Count}" + (label.Length > 0 ? $"  {label}" : ""));
        }, active), ct), "制御を取得中…", "再生が完了しました。");
    }

    void Run(Func<CancellationToken, Task> action, string begin, string success)
    {
        var stopSource = new CancellationTokenSource();
        runStop = stopSource;
        monitorFailure = null;
        Say(begin);
        UpdateControls();
        operation = RunCore(action, stopSource, success);
    }

    async Task RunCore(Func<CancellationToken, Task> action, CancellationTokenSource stopSource, string success)
    {
        try
        {
            await action(stopSource.Token);
            Say(monitorFailure ?? (stopSource.IsCancellationRequested ? "停止しました。" : success));
        }
        catch (OperationCanceledException) { Say(monitorFailure ?? "停止しました。"); }
        catch (Exception ex) { Say("停止しました。 " + ex.Message); }
        finally
        {
            recording?.Writer.TryComplete();
            recording = null;
            runStop = null;
            stopSource.Dispose();
            record.Text = "記録";
            ResetPointer();
            UpdateControls();
        }
    }

    void AbortRun(string reason)
    {
        if (runStop is not { IsCancellationRequested: false }) return;
        monitorFailure = reason;
        Stop();
    }

    void Stop()
    {
        if (runStop is not { IsCancellationRequested: false }) return;
        runStop.Cancel();
        recording?.Writer.TryComplete();
        ResetPointer();
        Say(monitorFailure ?? "停止処理中…");
        UpdateControls();
    }
}
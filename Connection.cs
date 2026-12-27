using System.Diagnostics;

namespace BranchMacro;

sealed partial class Studio
{
    async void ConfigureKey()
    {
        using var dialog = new Form
        {
            Text = "APIキー", Font = Font, BackColor = Paper, ForeColor = Ink,
            FormBorderStyle = FormBorderStyle.FixedDialog, MaximizeBox = false, MinimizeBox = false,
            ClientSize = new(530, 146), StartPosition = FormStartPosition.CenterParent
        };
        var key = new TextBox { UseSystemPasswordChar = true, Width = 480, MaxLength = 512, AccessibleName = "APIキー" };
        var remember = new CheckBox { Text = "Windowsユーザーに暗号化して保存", AutoSize = true };
        var panel = Stack(35, 34, 40);
        panel.Padding = new(16, 12, 16, 0);
        dialog.Controls.Add(panel);
        panel.Controls.Add(Bar(key), 0, 0);
        panel.Controls.Add(Bar(remember), 0, 1);
        var apply = Button("接続", () => { if (key.Text.Trim().Length > 0) dialog.DialogResult = DialogResult.OK; }, true);
        dialog.AcceptButton = apply;
        panel.Controls.Add(Bar(apply, Button("iPhoneMirrorの保存済みキーを使用", () =>
        {
            try { key.Text = KeysStore.FromMirror(); }
            catch { MessageBox.Show(dialog, "保存済みキーを読み込めません。iPhoneMirrorの開発者ツールからコピーしてください。"); }
        })), 0, 2);
        if (dialog.ShowDialog(this) != DialogResult.OK || runStop != null || closing) return;
        api = new(key.Text.Trim());
        string? save = remember.Checked ? key.Text.Trim() : null;
        key.Clear();
        if (await RefreshDevices() && save != null)
        {
            try { KeysStore.Save(save); }
            catch { if (!closing) Say("APIキーの暗号化保存に失敗しました。"); }
        }
    }

    async Task<bool> RefreshDevices()
    {
        if (listing || runStop != null || closing) return false;
        var previous = (devices.SelectedItem as Device)?.Id;
        ClearPreview();
        listing = true;
        connection.Text = "● 接続確認中";
        UpdateControls();
        try
        {
            var found = new List<Device>();
            string? apiError = null;
            if (api != null)
            {
                try
                {
                    var list = await api.Read<DeviceList>("devices", CancellationToken.None);
                    found.AddRange(list.Devices);
                }
                catch (Exception ex) { apiError = ex.Message; }
            }
            string? adbError = null;
            try { found.AddRange(await Adb.ListDevices(CancellationToken.None)); }
            catch (Exception ex) { adbError = ex.Message; }

            if (closing) return false;
            devices.Items.Clear();
            devices.Items.AddRange(found.ToArray());
            if (found.Count > 0)
            {
                int index = found.FindIndex(d => d.Id == previous);
                devices.SelectedIndex = index >= 0 ? index : 0;
                return true;
            }
            if (apiError != null)
            {
                connection.Text = "● 接続エラー";
                Say(apiError);
                return false;
            }
            if (adbError != null)
            {
                connection.Text = "● ADBエラー";
                Say(adbError);
                return false;
            }
            connection.Text = "● 端末なし";
            Say(Adb.Available
                ? "iPhoneMirrorでiPhoneを接続するか、AndroidをUSBデバッグ有効で接続してください。"
                : "iPhoneはAPIキーを設定してください。Androidはadb.exe(Platform-Tools)をPATHまたはアプリと同じフォルダに配置してください。");
            return api != null;
        }
        finally
        {
            listing = false;
            if (!closing) { UpdateControls(); if (devices.SelectedItem != null) StartPreview(); }
        }
    }

    void ClearPreview()
    {
        previewStop?.Cancel();
        previewStop = null;
        observed = null;
        DropFrame();
        cropping = false;
    }

    void DropFrame()
    {
        frameGeometry = null;
        canvas.SetFrame(null);
        ResetPointer();
        picked = pickedEnd = null;
        dimensions.Text = coordinate.Text = "—";
    }

    void StartPreview()
    {
        ClearPreview();
        UpdateControls();
        if (devices.SelectedItem is not Device device) return;
        if (!device.IsAndroid && api == null) return;
        var source = new CancellationTokenSource();
        previewStop = source;
        connection.ForeColor = Muted;
        connection.Text = "● 接続確認中";
        _ = Poll(api, device, source);
    }

    async Task Poll(Api? client, Device device, CancellationTokenSource source)
    {
        var ct = source.Token;
        var path = Api.Path(device);
        long checkedAt = 0;
        int errors = 0;
        try
        {
            while (!ct.IsCancellationRequested)
            {
                var begin = Stopwatch.GetTimestamp();
                try
                {
                    byte[]? png = null;
                    if (device.IsAndroid)
                    {
                        var (fresh, frame) = await Adb.Probe(device, ct);
                        ct.ThrowIfCancellationRequested();
                        if (runStop != null && (!fresh.Online || !fresh.Capturing || fresh.Control?.Available != true
                            || fresh.Geometry != observed?.Geometry))
                            AbortRun("画面または制御状態が変わったため停止しました。");
                        observed = fresh;
                        png = frame;
                    }
                    else if (checkedAt == 0 || Stopwatch.GetElapsedTime(checkedAt).TotalMilliseconds >= 800)
                    {
                        var fresh = await client!.Read<Status>(path + "/status", ct);
                        ct.ThrowIfCancellationRequested();
                        if (runStop != null && (!fresh.Online || !fresh.Capturing || fresh.Control?.Available != true
                            || fresh.Geometry != observed?.Geometry))
                            AbortRun("画面または制御状態が変わったため停止しました。");
                        observed = fresh;
                        checkedAt = Stopwatch.GetTimestamp();
                    }
                    if (observed is not { Online: true, Capturing: true, Geometry: { Valid: true } geo })
                    {
                        DropFrame();
                        connection.ForeColor = Muted;
                        connection.Text = observed?.Online == true ? "● 接続済み / 画面待機" : "● 端末オフライン";
                        if (runStop == null) Say(device.IsAndroid
                            ? "Android端末のUSBデバッグ接続を確認してください。"
                            : "iPhoneMirrorでミラーリングと逆制御を開始してください。");
                        UpdateControls();
                        await Task.Delay(500, ct);
                        continue;
                    }

                    png ??= await client!.Send(path + "/screenshot", ct, timeout: 11);
                    var bitmap = await Task.Run(() => ImageMatch.Decode(png), ct);
                    if (ct.IsCancellationRequested) { bitmap.Dispose(); break; }
                    if (bitmap.Width != geo.Width || bitmap.Height != geo.Height)
                    {
                        bitmap.Dispose();
                        DropFrame();
                        checkedAt = 0;
                        AbortRun("フレームサイズが変わったため停止しました。");
                        UpdateControls();
                        await Task.Delay(100, ct);
                        continue;
                    }
                    bool firstFrame = frameGeometry == null || errors > 0;
                    if (frameGeometry != geo)
                    {
                        ResetPointer();
                        picked = pickedEnd = null;
                        coordinate.Text = "—";
                    }
                    frameGeometry = geo;
                    canvas.SetFrame(bitmap);
                    errors = 0;
                    connection.ForeColor = Accent;
                    connection.Text = observed.Control?.Available == true ? "● 接続済み / 入力可" : "● 接続済み / 画面のみ";
                    dimensions.Text = $"{geo.Width} × {geo.Height} px";
                    if (firstFrame && runStop == null) Say("画面をクリックして座標を取得できます。");
                    UpdateControls();
                }
                catch (OperationCanceledException) when (ct.IsCancellationRequested) { break; }
                catch (Exception ex)
                {
                    if (ct.IsCancellationRequested) break;
                    checkedAt = 0;
                    errors++;
                    DropFrame();
                    connection.ForeColor = Muted;
                    connection.Text = "● 接続・画面エラー";
                    AbortRun("画面取得に失敗したため停止しました。 " + ex.Message);
                    if (runStop == null) Say(ex.Message);
                    UpdateControls();
                    if (ex is ApiError { Status: 401 or 403 }) return;
                    await Task.Delay(ex is ApiError { Status: 429 } ? 1100 : Math.Min(3000, 400 * errors), ct);
                }
                int wait = Math.Max(1, 1000 / (int)fps.Value - (int)Stopwatch.GetElapsedTime(begin).TotalMilliseconds);
                await Task.Delay(wait, ct);
            }
        }
        catch (OperationCanceledException) when (ct.IsCancellationRequested) { }
        finally
        {
            if (previewStop == source) previewStop = null;
            source.Dispose();
        }
    }
}
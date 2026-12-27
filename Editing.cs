using System.Diagnostics;
using System.Drawing.Imaging;

namespace BranchMacro;

sealed partial class Studio
{
    void Redraw(int selected)
    {
        grid.Rows.Clear();
        for (int i = 0; i < steps.Count; i++) AddRow(i);
        SelectRow(selected);
        UpdateControls();
    }

    void AddRow(int i)
    {
        string Next(Guid id) => id == Guid.Empty ? "次" : id == Step.End ? "周回終了" :
            (steps.FindIndex(s => s.Id == id) + 1).ToString() + (steps.Find(s => s.Id == id)?.Name is { Length: > 0 } n ? $" {n}" : "");
        var s = steps[i];
        string at = $"({s.X}, {s.Y})";
        var detail = s.Kind switch
        {
            Kind.Tap => s.TapCenter ? "一致画像の中心" : at,
            Kind.Repeat => $"{at} ×{s.Count} / {s.Interval} ms",
            Kind.Hold => $"{at} / {s.Duration} ms",
            Kind.Swipe => $"{at} → ({s.EndX}, {s.EndY}) / {s.Duration} ms",
            _ => $"{s.Similarity}%{(s.TapCenter ? "  中心タップ" : "")}  一致 → {Next(s.Yes)}  /  不一致 → {Next(s.No)}"
        };
        grid.Rows.Add(i + 1, s.Name.Length > 0 ? $"{s.Name} ({Step.Names[(int)s.Kind]})" : Step.Names[(int)s.Kind], detail, s.Delay);
    }

    void SelectRow(int i)
    {
        if (i >= 0 && i < grid.Rows.Count) grid.CurrentCell = grid.Rows[i].Cells[0];
    }

    int Selected => grid.CurrentCell?.RowIndex ?? -1;

    void MoveStep(int offset)
    {
        int i = Selected, next = i + offset;
        if (i < 0 || next < 0 || next >= steps.Count) return;
        (steps[i], steps[next]) = (steps[next], steps[i]);
        try { Snapshot().Validate(); }
        catch (Exception ex)
        {
            (steps[i], steps[next]) = (steps[next], steps[i]);
            Say(ex.Message);
            return;
        }
        Redraw(next);
    }

    void DeleteStep()
    {
        int index = Selected;
        if (index < 0) return;
        var deleted = steps[index].Id;
        if (steps.Any(s => s.Yes == deleted || s.No == deleted))
        {
            Say("この操作を参照している画像条件の分岐先を変更してください。");
            return;
        }
        steps.RemoveAt(index);
        if (steps.Count == 0) macroSize = Size.Empty;
        Redraw(Math.Min(index, steps.Count - 1));
    }

    Macro Snapshot() => new(1, macroSize.Width, macroSize.Height, infinite.Checked ? 0 : (int)loops.Value, [.. steps]);
    static Size SizeOf(Geometry geo) => new(geo.Width, geo.Height);

    void Edit(bool existing)
    {
        if (runStop != null) return;
        var size = macroSize.IsEmpty && frameGeometry != null ? SizeOf(frameGeometry) : macroSize;
        if (size.IsEmpty) { Say("画面に接続するか、保存したマクロを読み込んでください。"); return; }
        int index = existing ? Selected : steps.Count;
        if (index < 0) return;
        if (!existing && steps.Count >= 10000) { Say("操作数の上限に達しました。"); return; }
        var a = frameGeometry != null && SizeOf(frameGeometry) == size ? picked : null;
        var b = a != null ? pickedEnd : null;
        var initial = existing ? steps[index] : new Step { X = a?.X ?? 0, Y = a?.Y ?? 0, EndX = b?.X ?? 0, EndY = b?.Y ?? 0 };
        using var editor = new StepEditor(initial, steps, index, size, a, b, cropped, Font);
        if (editor.ShowDialog(this) != DialogResult.OK || runStop != null || closing) return;
        macroSize = size;
        if (existing) steps[index] = editor.Result;
        else steps.Add(editor.Result);
        Redraw(index);
        Say("操作を保存しました。");
    }

    void SaveMacro()
    {
        try { Snapshot().Validate(); }
        catch (Exception ex) { Say(ex.Message); return; }
        using var dialog = new ScriptDialog(true, Font);
        if (dialog.ShowDialog(this) != DialogResult.OK || runStop != null) return;
        var name = dialog.ScriptName;
        try
        {
            if (ScriptStore.Exists(name) && MessageBox.Show(this, $"「{name}」は既にあります。上書きしますか？", AppInfo.Name, MessageBoxButtons.YesNo) != DialogResult.Yes) return;
            ScriptStore.Save(name, Snapshot());
            Say($"「{name}」を保存しました。");
        }
        catch (Exception ex) { Say(ex.Message); }
    }

    void LoadMacro()
    {
        if (ScriptStore.List().Length == 0) { Say("保存されたスクリプトはありません。"); return; }
        using var dialog = new ScriptDialog(false, Font);
        if (dialog.ShowDialog(this) != DialogResult.OK || runStop != null) return;
        try
        {
            var loaded = ScriptStore.Load(dialog.ScriptName);
            steps.Clear();
            steps.AddRange(loaded.Steps);
            macroSize = new(loaded.Width, loaded.Height);
            loops.Value = Math.Max(1, loaded.Loops);
            infinite.Checked = loaded.Loops == 0;
            Redraw(0);
            Say($"「{dialog.ScriptName}」を読み込みました。登録画面サイズ {loaded.Width} × {loaded.Height} px");
        }
        catch (Exception ex) { Say(ex.Message); }
    }

    void BeginCrop()
    {
        if (frameGeometry == null) { Say("画面に接続してください。"); return; }
        cropping = true;
        Say("条件画像に使う範囲を画面上でドラッグしてください。");
    }

    void PointerDown(object? sender, MouseEventArgs e)
    {
        if (e.Button != MouseButtons.Left || frameGeometry == null || (runStop != null && recording == null)) return;
        var at = canvas.ToPixel(e.Location);
        if (at == null) return;
        ResetPointer();
        mouseStart = at;
        mouseGeometry = frameGeometry;
        pressedAt = Stopwatch.GetTimestamp();
        if (cropping && canvas.Frame != null)
        {
            cropFrame = new(canvas.Frame);
            canvas.StartSelection(e.Location);
        }
        canvas.Capture = true;
    }

    void ResetPointer()
    {
        mouseStart = null;
        mouseGeometry = null;
        cropFrame?.Dispose();
        cropFrame = null;
        canvas.EndSelection();
        if (canvas.Capture) canvas.Capture = false;
    }

    void PointerUp(object? sender, MouseEventArgs e)
    {
        if (e.Button != MouseButtons.Left || mouseStart is not Point a) return;
        try
        {
            if (frameGeometry != mouseGeometry || canvas.ToPixel(e.Location) is not Point b) return;
            if (cropping)
            {
                cropping = false;
                if (cropFrame == null) return;
                var rect = Rectangle.FromLTRB(Math.Min(a.X, b.X), Math.Min(a.Y, b.Y), Math.Max(a.X, b.X) + 1, Math.Max(a.Y, b.Y) + 1);
                if (rect.Width is < 4 or > 2048 || rect.Height is < 4 or > 2048)
                { Say("画像範囲の各辺を4～2048pxにしてください。"); return; }
                using var tile = cropFrame.Clone(rect, PixelFormat.Format32bppArgb);
                using var stream = new MemoryStream();
                tile.Save(stream, ImageFormat.Png);
                cropped = stream.ToArray();
                Say($"画像範囲を取得しました。操作の「画像条件」で使用できます。 ({rect.Width} × {rect.Height} px)");
                return;
            }

            bool dragged = Math.Abs(a.X - b.X) + Math.Abs(a.Y - b.Y) >= 12;
            picked = a;
            pickedEnd = dragged ? b : a;
            coordinate.Text = dragged ? $"({a.X}, {a.Y}) → ({b.X}, {b.Y})" : $"({a.X}, {a.Y})";
            if (recording == null)
            {
                Say("座標を取得しました。「操作を追加」から登録できます。");
                return;
            }
            if (runStop?.IsCancellationRequested != false || record.Text != "記録終了") return;
            var releasedAt = Stopwatch.GetTimestamp();
            var duration = (int)Math.Clamp(Stopwatch.GetElapsedTime(pressedAt, releasedAt).TotalMilliseconds, 50, 10000);
            var step = new Step
            {
                Kind = dragged ? Kind.Swipe : duration >= 350 ? Kind.Hold : Kind.Tap,
                X = a.X, Y = a.Y, EndX = b.X, EndY = b.Y, Duration = duration,
                Delay = lastRelease == 0 ? 0 : (int)Math.Clamp(Stopwatch.GetElapsedTime(lastRelease, pressedAt).TotalMilliseconds, 0, 3600000)
            };
            if (!recording.Writer.TryWrite(step)) Say("入力を処理中です。少し待ってから操作してください。");
            else lastRelease = releasedAt;
        }
        finally { ResetPointer(); }
    }
}
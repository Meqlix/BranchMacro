using static BranchMacro.Studio;

namespace BranchMacro;

sealed class StepEditor : Form
{
    sealed record Destination(Guid Id, string Text)
    {
        public override string ToString() => Text;
    }

    public Step Result { get; private set; }

    public StepEditor(Step initial, List<Step> steps, int index, Size size, Point? first, Point? last,
        byte[]? cropped, Font font)
    {
        Result = initial;
        Text = index == steps.Count ? "操作を追加" : $"操作を編集 · {index + 1} 行目";
        Font = font;
        BackColor = Paper;
        ForeColor = Ink;
        StartPosition = FormStartPosition.CenterParent;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        ClientSize = new(555, 340);
        var kinds = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 160, AccessibleName = "操作の種類" };
        kinds.Items.AddRange(Step.Names);
        kinds.SelectedIndex = (int)initial.Kind;
        var delay = Number(0, 3600000, initial.Delay);
        var x = Number(0, size.Width - 1, initial.X);
        var y = Number(0, size.Height - 1, initial.Y);
        var ex = Number(0, size.Width - 1, initial.EndX);
        var ey = Number(0, size.Height - 1, initial.EndY);
        var duration = Number(50, 10000, initial.Duration);
        var count = Number(1, 10000, initial.Count);
        var interval = Number(0, 3600000, initial.Interval);
        var similarity = Number(70, 100, initial.Similarity);
        var tapCenter = new CheckBox { Text = "一致時に中心をタップ", AutoSize = true, Checked = initial.Kind == Kind.Image && initial.TapCenter, Margin = new(14, 6, 0, 0) };
        var tapMatched = new CheckBox { Text = "一致画像の中心をタップ", AutoSize = true, Checked = initial.Kind == Kind.Tap && initial.TapCenter, Margin = new(0, 6, 0, 0) };
        var options = new List<Destination> { new(Guid.Empty, "次の行"), new(Step.End, "この周回を終了") };
        for (int i = 0; i < steps.Count; i++)
            options.Add(new(steps[i].Id, $"{i + 1} 行目 · {(steps[i].Name.Length > 0 ? steps[i].Name : Step.Names[(int)steps[i].Kind])}" + (i == index ? "（この行）" : "")));
        var name = new TextBox { Width = 300, MaxLength = 40, Text = initial.Name, AccessibleName = "操作の名前" };
        ComboBox Target(Guid selected, string name)
        {
            var list = new ComboBox { Width = 183, DropDownStyle = ComboBoxStyle.DropDownList, AccessibleName = name };
            list.Items.AddRange(options.ToArray());
            list.SelectedIndex = Math.Max(0, options.FindIndex(t => t.Id == selected));
            return list;
        }

        var yes = Target(initial.Yes, "一致したとき");
        var no = Target(initial.No, "一致しなかったとき");
        byte[]? template = initial.Template;
        var imageState = Caption(template == null ? "画像未設定" : "画像設定済み");
        var alert = new Label { Dock = DockStyle.Fill, AutoEllipsis = true, ForeColor = Color.Maroon, MinimumSize = new(0, 24) };
        void SetImage(byte[]? png)
        {
            try
            {
                if (png == null) throw new IOException("先に画面で画像範囲を選択してください。");
                ImageMatch.Validate(png, size.Width, size.Height);
                template = png;
                using var preview = ImageMatch.Decode(png);
                imageState.Text = $"{preview.Width} × {preview.Height} px";
                alert.Text = "";
            }
            catch (Exception error) { alert.Text = error.Message; }
        }

        var file = Button("PNGを選択", () =>
        {
            using var picker = new OpenFileDialog { Filter = "PNG画像 (*.png)|*.png" };
            if (picker.ShowDialog(this) != DialogResult.OK) return;
            try
            {
                if (new FileInfo(picker.FileName).Length > 2_000_000) throw new IOException("条件画像が大きすぎます。");
                SetImage(File.ReadAllBytes(picker.FileName));
            }
            catch (Exception error) { alert.Text = error.Message; }
        });
        var useCrop = Button("取得範囲を使用", () => SetImage(cropped));
        var fillCoordinates = Button("取得座標を使用", () =>
        {
            if (first is not Point a) return;
            var b = last ?? a;
            x.Value = a.X; y.Value = a.Y;
            ex.Value = b.X; ey.Value = b.Y;
        });
        fillCoordinates.Enabled = first != null;

        NumberLabel(delay, "前の操作からの待機 (ms)");
        NumberLabel(x, "始点 X"); NumberLabel(y, "始点 Y");
        NumberLabel(ex, "終点 X"); NumberLabel(ey, "終点 Y");
        NumberLabel(duration, "保持時間 (ms)");
        NumberLabel(count, "連打回数"); NumberLabel(interval, "連打間隔 (ms)");
        NumberLabel(similarity, "一致しきい値");
        var pane = Stack(41, 41, 43, 43, 43, 45, 44);
        pane.Padding = new(17, 12, 17, 4);
        Controls.Add(pane);
        pane.Controls.Add(Bar(Caption("名前"), name), 0, 0);
        pane.Controls.Add(Bar(Caption("操作"), kinds, Caption("待機 (ms)"), delay), 0, 1);
        var points = Bar(Caption("始点 X"), x, Caption("Y"), y, fillCoordinates);
        var tapOptions = Bar(tapMatched);
        var end = Bar(Caption("終点 X"), ex, Caption("Y"), ey);
        var time = Bar(Caption("保持 / 移動時間 (ms)"), duration);
        var repeats = Bar(Caption("連打回数"), count, Caption("連打間隔 (ms)"), interval);
        var image = Bar(file, useCrop, imageState);
        var match = Bar(Caption("一致しきい値 (%)"), similarity, tapCenter);
        var branches = Bar(Caption("一致"), yes, Caption("不一致"), no);
        foreach (var (row, bar) in new[] { (2, points), (3, tapOptions), (3, end), (4, time), (3, repeats), (2, image), (3, match), (4, branches) })
        {
            // Parent panel can host one item per cell, so group mutually exclusive rows.
            if (pane.GetControlFromPosition(0, row) is not Panel host)
            {
                host = new Panel { Dock = DockStyle.Top, Margin = Padding.Empty, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink };
                pane.Controls.Add(host, 0, row);
            }
            host.Controls.Add(bar);
        }
        pane.Controls.Add(alert, 0, 5);
        var confirm = Button("適用", () =>
        {
            var kind = (Kind)kinds.SelectedIndex;
            if (kind == Kind.Image && template == null) { alert.Text = "条件画像を設定してください。"; return; }
            Result = initial with
            {
                Name = name.Text.Trim(),
                Kind = kind, X = (int)x.Value, Y = (int)y.Value, EndX = (int)ex.Value, EndY = (int)ey.Value,
                Delay = (int)delay.Value, Duration = (int)duration.Value, Count = (int)count.Value,
                Interval = (int)interval.Value, Similarity = (int)similarity.Value,
                TapCenter = (kind == Kind.Image && tapCenter.Checked) || (kind == Kind.Tap && tapMatched.Checked),
                Template = kind == Kind.Image ? template : null,
                Yes = kind == Kind.Image ? ((Destination)yes.SelectedItem!).Id : Guid.Empty,
                No = kind == Kind.Image ? ((Destination)no.SelectedItem!).Id : Guid.Empty
            };
            DialogResult = DialogResult.OK;
        }, true);
        var cancel = Button("キャンセル", () => DialogResult = DialogResult.Cancel);
        pane.Controls.Add(Bar(confirm, cancel), 0, 6);
        AcceptButton = confirm;
        CancelButton = cancel;

        void SetVisibleRows()
        {
            var kind = (Kind)kinds.SelectedIndex;
            points.Visible = kind != Kind.Image;
            tapOptions.Visible = kind == Kind.Tap;
            end.Visible = kind == Kind.Swipe;
            time.Visible = kind is Kind.Hold or Kind.Swipe;
            repeats.Visible = kind == Kind.Repeat;
            image.Visible = match.Visible = branches.Visible = kind == Kind.Image;
            bool useMatched = kind == Kind.Tap && tapMatched.Checked;
            x.Enabled = y.Enabled = !useMatched;
            fillCoordinates.Enabled = first != null && !useMatched;
            alert.Text = "";
        }
        kinds.SelectedIndexChanged += (_, _) => SetVisibleRows();
        tapMatched.CheckedChanged += (_, _) => SetVisibleRows();
        SetVisibleRows();
        alert.Tag = "danger";
        Theme.Apply(this);
    }

    static void NumberLabel(Control number, string name) => number.AccessibleName = name;
}

using System.Diagnostics;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Threading.Channels;

namespace BranchMacro;

sealed partial class Studio : Form
{
    internal static Color Ink => Theme.Ink;
    internal static Color Muted => Theme.Muted;
    internal static Color Accent => Theme.Accent;
    internal static Color Paper => Theme.Paper;
    internal static Color Border => Theme.Border;

    readonly Label connection = new() { Text = "● 未接続", AutoSize = true, ForeColor = Muted };
    readonly Label message = new() { Text = "端末を選択するか、iPhoneの場合はAPIキーを設定してください。", Dock = DockStyle.Fill, AutoEllipsis = true };
    readonly Label coordinate = Caption("—");
    readonly Label dimensions = Caption("—");
    readonly ComboBox devices = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 230 };
    readonly NumericUpDown fps = Number(1, 20, 10, 58);
    readonly NumericUpDown loops = Number(1, 1000000, 1, 86);
    readonly CheckBox infinite = new() { Text = "無限ループ", AutoSize = true };
    readonly Preview canvas = new() { Dock = DockStyle.Fill };
    readonly DataGridView grid = new() { Dock = DockStyle.Fill };
    readonly List<Step> steps = [];
    readonly List<Control> idleOnly = [];
    readonly Button start, stop, record;
    Api? api;
    Status? observed;
    Geometry? frameGeometry;
    CancellationTokenSource? previewStop, runStop;
    Task? operation;
    Channel<Step>? recording;
    Size macroSize;
    bool listing, cropping, closing, hotStart, hotStop;
    string? hotError, monitorFailure;
    Point? picked, pickedEnd, mouseStart;
    Geometry? mouseGeometry;
    Bitmap? cropFrame;
    long pressedAt, lastRelease;
    byte[]? cropped;

    public Studio()
    {
        Text = AppInfo.Name;
        MinimumSize = new(970, 655);
        ClientSize = new(1190, 755);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new("Yu Gothic UI", 10);
        BackColor = Paper;
        ForeColor = Ink;
        AutoScaleMode = AutoScaleMode.Dpi;
        var layout = Stack(61, 46, -1, 45);
        layout.Padding = new(20, 6, 20, 4);
        Controls.Add(layout);
        var brand = new PictureBox { Size = new(28, 28), SizeMode = PictureBoxSizeMode.Zoom, Margin = new(0, 11, 8, 0), Tag = "brand" };
        var title = new Label { Text = Text, Font = new("Segoe UI Semibold", 15), AutoSize = true, Margin = new(0, 12, 20, 0) };
        connection.Margin = new(12, 14, 0, 0);
        layout.Controls.Add(Bar(brand, title, Heading("iPhone / Android 入力マクロ"), connection), 0, 0);
        idleOnly.Add(devices);
        layout.Controls.Add(Bar(Caption("127.0.0.1:17890"), Idle("APIキー", ConfigureKey),
            Idle("端末を更新", async () => await RefreshDevices()), devices, Caption("画面更新 / 秒"), fps), 0, 1);
        var sections = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 1 };
        sections.ColumnStyles.Add(new(SizeType.Percent, 37));
        sections.ColumnStyles.Add(new(SizeType.Percent, 63));
        layout.Controls.Add(sections, 0, 2);

        var phone = Stack(43, -1, 39, 28);
        phone.Margin = new(0, 0, 10, 0);
        sections.Controls.Add(phone, 0, 0);
        phone.Controls.Add(Bar(Heading("端末画面"), dimensions), 0, 0);
        phone.Controls.Add(canvas, 0, 1);
        phone.Controls.Add(Bar(Idle("画像範囲を選択", BeginCrop), coordinate), 0, 2);
        phone.Controls.Add(Caption("クリックで座標取得  ·  ドラッグで始点と終点を取得"), 0, 3);

        var macro = Stack(43, 43, -1, 43, 44);
        macro.Margin = new(10, 0, 0, 0);
        sections.Controls.Add(macro, 1, 0);
        macro.Controls.Add(Bar(Heading("操作リスト"), Idle("読み込み", LoadMacro), Idle("保存", SaveMacro)), 0, 0);
        macro.Controls.Add(Bar(Idle("操作を追加", () => Edit(false), true), Idle("編集", () => Edit(true)),
            Idle("削除", DeleteStep), Idle("↑", () => MoveStep(-1)), Idle("↓", () => MoveStep(1))), 0, 1);
        SetupGrid();
        macro.Controls.Add(grid, 0, 2);
        var repeat = Bar(Caption("再生回数"), loops, infinite);
        idleOnly.Add(repeat);
        macro.Controls.Add(repeat, 0, 3);
        infinite.CheckedChanged += (_, _) => loops.Enabled = !infinite.Checked;
        record = Button("記録", BeginRecording);
        start = Button("再生  Ctrl+Alt+F9", StartPlayback, true);
        stop = Button("停止  Ctrl+Alt+F10", Stop);
        macro.Controls.Add(Bar(record, start, stop), 0, 4);
        message.TextAlign = ContentAlignment.MiddleLeft;
        message.Dock = DockStyle.None; message.AutoSize = false; message.Height = 40; message.Anchor = AnchorStyles.Left | AnchorStyles.Right;
        message.Tag = connection.Tag = "muted";
        var themeButton = Button(Theme.Dark ? "☀" : "🌙", ToggleTheme);
        var footer = new TableLayoutPanel { Dock = DockStyle.Top, ColumnCount = 2, RowCount = 1, Margin = Padding.Empty, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink };
        footer.ColumnStyles.Add(new(SizeType.Percent, 100));
        footer.ColumnStyles.Add(new(SizeType.AutoSize, 0));
        footer.Controls.Add(message, 0, 0);
        footer.Controls.Add(Bar(themeButton, Button("ログ", () => { using var d = new LogDialog(Font); d.ShowDialog(this); }),
            Button("更新", async () => Say(await Updater.Check(this, false) is { Length: > 0 } r ? r : message.Text)),
            Button("使い方", () => { using var d = new GuideDialog(Font); d.ShowDialog(this); })), 1, 0);
        layout.Controls.Add(footer, 0, 3);
        devices.SelectedIndexChanged += (_, _) => { if (!listing) StartPreview(); };
        canvas.MouseDown += PointerDown;
        canvas.MouseMove += (_, e) => { if (cropping && mouseStart != null) canvas.UpdateSelection(e.Location); };
        canvas.MouseUp += PointerUp;
        canvas.MouseCaptureChanged += (_, _) => { if (mouseStart != null && !canvas.Capture) ResetPointer(); };
        Shown += async (_, _) =>
        {
            try
            {
                var saved = KeysStore.Saved();
                if (saved.Length > 0) api = new(saved);
            }
            catch { Say("保存済みAPIキーを読み込めません。キーを再設定してください。"); }
            await RefreshDevices();
            Log.Write($"起動 v{AppInfo.Version}");
            if (!Settings.Current.HideGuide) { using var guide = new GuideDialog(Font); guide.ShowDialog(this); }
            var update = await Updater.Check(this, true);
            if (update.Length > 0) Say(update);
        };
        FormClosing += OnClosing;
        Theme.Apply(this);
        UpdateControls();
    }

    void ToggleTheme()
    {
        Settings.Current.Dark = !Settings.Current.Dark;
        Settings.Current.Save();
        Theme.Apply(this);
        foreach (var c in Controls.Cast<Control>().SelectMany(Flatten).OfType<Button>().Where(b => b.Text is "☀" or "🌙"))
            c.Text = Theme.Dark ? "☀" : "🌙";
        canvas.Invalidate();
    }

    static IEnumerable<Control> Flatten(Control c) => new[] { c }.Concat(c.Controls.Cast<Control>().SelectMany(Flatten));

    internal static NumericUpDown Number(int min, int max, int value, int width = 110) => new()
    {
        Minimum = min, Maximum = max, Value = Math.Clamp(value, min, max), Width = width,
        TextAlign = HorizontalAlignment.Right
    };

    internal static TableLayoutPanel Stack(params int[] heights)
    {
        var panel = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = heights.Length };
        panel.ColumnStyles.Add(new(SizeType.Percent, 100));
        foreach (int h in heights) panel.RowStyles.Add(h < 0 ? new(SizeType.Percent, 100) : new(SizeType.AutoSize));
        return panel;
    }

    internal static FlowLayoutPanel Bar(params Control[] items)
    {
        var bar = new FlowLayoutPanel
        {
            Dock = DockStyle.Top, WrapContents = true, Margin = Padding.Empty,
            AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink
        };
        bar.Controls.AddRange(items);
        return bar;
    }

    internal static Label Caption(string text) => new() { Text = text, AutoSize = true, ForeColor = Muted, Margin = new(0, 8, 10, 0), Tag = "muted" };
    static Label Heading(string text) => new()
    {
        Text = text, Margin = new(0, 7, 15, 0), AutoSize = true, Font = new("Yu Gothic UI Semibold", 13)
    };

    internal static Button Button(string text, Action action, bool primary = false)
    {
        var b = new Button
        {
            Text = text, AutoSize = true, FlatStyle = FlatStyle.Flat, Cursor = Cursors.Hand,
            Padding = new(8, 0, 8, 0), MinimumSize = new(32, 32), Margin = new(0, 3, 7, 3),
            BackColor = primary ? Accent : Theme.Card, ForeColor = primary ? Color.White : Ink,
            Tag = primary ? "primary" : null
        };
        b.FlatAppearance.BorderColor = primary ? Accent : Border;
        b.Click += (_, _) => action();
        return b;
    }

    Button Idle(string text, Action action, bool primary = false)
    {
        var button = Button(text, action, primary);
        idleOnly.Add(button);
        return button;
    }

    void Say(string text)
    {
        message.Text = hotError == null ? text : text + "  ·  " + hotError;
        if (text.Length > 0 && !text.StartsWith("再生中")) Log.Write(text);
    }

    void SetupGrid()
    {
        grid.ReadOnly = true;
        grid.AllowUserToAddRows = grid.AllowUserToDeleteRows = grid.AllowUserToResizeRows = false;
        grid.RowHeadersVisible = false;
        grid.MultiSelect = false;
        grid.SelectionMode = DataGridViewSelectionMode.FullRowSelect;
        grid.AutoSizeColumnsMode = DataGridViewAutoSizeColumnsMode.Fill;
        grid.GridColor = Border;
        grid.BorderStyle = BorderStyle.None;
        grid.EnableHeadersVisualStyles = false;
        grid.RowTemplate.Height = 32;
        grid.Columns.Add("index", "順");
        grid.Columns.Add("kind", "操作");
        grid.Columns.Add("info", "内容");
        grid.Columns.Add("delay", "待機 (ms)");
        grid.Columns[0].FillWeight = 17;
        grid.Columns[1].FillWeight = 35;
        grid.Columns[3].FillWeight = 38;
        foreach (DataGridViewColumn column in grid.Columns) column.SortMode = DataGridViewColumnSortMode.NotSortable;
        grid.CellDoubleClick += (_, e) => { if (e.RowIndex >= 0 && runStop == null) Edit(true); };
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        hotStart = RegisterHotKey(Handle, 1, 0x4003, (uint)System.Windows.Forms.Keys.F9);
        hotStop = RegisterHotKey(Handle, 2, 0x4003, (uint)System.Windows.Forms.Keys.F10);
        var unavailable = new List<string>();
        if (!hotStart) unavailable.Add("Ctrl+Alt+F9");
        if (!hotStop) unavailable.Add("Ctrl+Alt+F10");
        if (unavailable.Count > 0)
        {
            hotError = "登録不可 " + string.Join(" / ", unavailable);
            Say(message.Text);
        }
    }

    protected override void OnHandleDestroyed(EventArgs e)
    {
        if (hotStart) UnregisterHotKey(Handle, 1);
        if (hotStop) UnregisterHotKey(Handle, 2);
        base.OnHandleDestroyed(e);
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == 0x0312)
        {
            if (m.WParam == 1 && Enabled) BeginInvoke(StartPlayback);
            if (m.WParam == 2) BeginInvoke(Stop);
        }
        base.WndProc(ref m);
    }

    [DllImport("user32", SetLastError = true)] static extern bool RegisterHotKey(IntPtr window, int id, uint modifiers, uint key);
    [DllImport("user32", SetLastError = true)] static extern bool UnregisterHotKey(IntPtr window, int id);

    void UpdateControls()
    {
        bool idle = !listing && runStop == null && !closing;
        bool ready = frameGeometry != null && observed?.Control?.Available == true;
        foreach (var control in idleOnly) control.Enabled = idle;
        record.Enabled = (idle && ready) || (recording != null && runStop?.IsCancellationRequested == false && record.Text == "記録終了");
        start.Enabled = idle && ready && steps.Count > 0;
        stop.Enabled = runStop is { IsCancellationRequested: false };
    }

    async void OnClosing(object? sender, FormClosingEventArgs e)
    {
        if (closing)
        {
            e.Cancel = operation is { IsCompleted: false };
            return;
        }
        closing = true;
        Stop();
        ClearPreview();
        if (operation is { IsCompleted: false })
        {
            e.Cancel = true;
            await operation;
            Close();
        }
    }
}
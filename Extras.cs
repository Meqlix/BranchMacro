using System.Diagnostics;
using System.Net.Http;
using System.Runtime.InteropServices;
using System.Text.Json;

namespace BranchMacro;

static class AppInfo
{
    public const string Name = "BranchMacro";
    public const string Repo = "Meqlix/BranchMacro";
    public static string Version => (typeof(AppInfo).Assembly.GetName().Version ?? new Version(2, 0, 0)).ToString(3);
    public static readonly string Data = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "BranchMacro");

    static AppInfo()
    {
        try
        {
            var legacy = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "MirrorMacro");
            if (!Directory.Exists(Data) && Directory.Exists(legacy))
            {
                CopyDirectory(legacy, Data);
            }
        }
        catch { }
    }

    static void CopyDirectory(string sourceDir, string targetDir)
    {
        Directory.CreateDirectory(targetDir);
        foreach (var file in Directory.GetFiles(sourceDir))
        {
            var dest = Path.Combine(targetDir, Path.GetFileName(file));
            if (!File.Exists(dest)) File.Copy(file, dest);
        }
        foreach (var dir in Directory.GetDirectories(sourceDir))
        {
            CopyDirectory(dir, Path.Combine(targetDir, Path.GetFileName(dir)));
        }
    }
}

/// <summary>User preferences (theme, guide) stored as JSON next to the API key.</summary>
sealed class Settings
{
    public bool Dark { get; set; }
    public bool HideGuide { get; set; }

    static readonly string File_ = Path.Combine(AppInfo.Data, "settings.json");
    public static Settings Current { get; private set; } = Load();

    static Settings Load()
    {
        try { if (File.Exists(File_)) return JsonSerializer.Deserialize<Settings>(File.ReadAllText(File_)) ?? new(); }
        catch { }
        return new();
    }

    public void Save()
    {
        try
        {
            Directory.CreateDirectory(AppInfo.Data);
            File.WriteAllText(File_, JsonSerializer.Serialize(this));
        }
        catch (Exception ex) { Log.Write("設定の保存に失敗: " + ex.Message); }
    }
}

static class Log
{
    static readonly string Path_ = Path.Combine(AppInfo.Data, "branchmacro_log.txt");
    static readonly object gate = new();

    public static void Write(string text)
    {
        try
        {
            lock (gate)
            {
                Directory.CreateDirectory(AppInfo.Data);
                if (File.Exists(Path_) && new FileInfo(Path_).Length > 512_000)
                    File.WriteAllText(Path_, "");
                File.AppendAllText(Path_, $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] {text}{Environment.NewLine}");
            }
        }
        catch { }
    }

    public static string Read()
    {
        try { return File.Exists(Path_) ? File.ReadAllText(Path_) : ""; }
        catch (Exception ex) { return ex.Message; }
    }

    public static void Clear()
    {
        try { File.WriteAllText(Path_, ""); } catch { }
    }

    public static void InstallCrashHandlers()
    {
        Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
        Application.ThreadException += (_, e) =>
        {
            Write("クラッシュ(UI): " + e.Exception);
            MessageBox.Show("予期しないエラーが発生しました。ログで詳細を確認できます。\n" + e.Exception.Message, AppInfo.Name);
        };
        AppDomain.CurrentDomain.UnhandledException += (_, e) => Write("クラッシュ: " + e.ExceptionObject);
        TaskScheduler.UnobservedTaskException += (_, e) => { Write("未処理タスク例外: " + e.Exception); e.SetObserved(); };
    }
}

static class AppIcon
{
    static readonly Lazy<Icon?> CachedWindowIcon = new(() =>
    {
        try
        {
            var path = Environment.ProcessPath;
            return path != null && File.Exists(path) ? Icon.ExtractAssociatedIcon(path) : null;
        }
        catch { return null; }
    });

    public static Icon? Window => CachedWindowIcon.Value;

    public static Bitmap? RenderBrandMark(Color color, int size)
    {
        try
        {
            var asm = typeof(AppIcon).Assembly;
            var resName = asm.GetManifestResourceNames().FirstOrDefault(n => n.EndsWith("brand_mark.png", StringComparison.OrdinalIgnoreCase));
            if (resName == null) return null;
            using var stream = asm.GetManifestResourceStream(resName);
            if (stream == null) return null;
            using var raw = new Bitmap(stream);
            var tinted = new Bitmap(Math.Max(1, size), Math.Max(1, size), System.Drawing.Imaging.PixelFormat.Format32bppArgb);
            using var scaled = new Bitmap(raw, tinted.Size);
            for (int y = 0; y < scaled.Height; y++)
                for (int x = 0; x < scaled.Width; x++)
                {
                    var px = scaled.GetPixel(x, y);
                    if (px.A > 0) tinted.SetPixel(x, y, Color.FromArgb(px.A, color.R, color.G, color.B));
                }
            return tinted;
        }
        catch { return null; }
    }
}

static class Theme
{
    public static bool Dark => Settings.Current.Dark;
    public static Color Ink => Dark ? Color.FromArgb(230, 237, 245) : Color.FromArgb(23, 37, 54);
    public static Color Muted => Dark ? Color.FromArgb(148, 163, 184) : Color.FromArgb(75, 94, 113);
    public static Color Accent => Dark ? Color.FromArgb(0, 128, 118) : Color.FromArgb(0, 100, 101);
    public static Color Danger => Dark ? Color.FromArgb(248, 113, 113) : Color.FromArgb(185, 28, 28);
    public static Color Paper => Dark ? Color.FromArgb(15, 20, 28) : Color.FromArgb(242, 247, 249);
    public static Color Card => Dark ? Color.FromArgb(28, 36, 48) : Color.White;
    public static Color Border => Dark ? Color.FromArgb(51, 65, 85) : Color.FromArgb(215, 226, 231);
    public static Color Header => Dark ? Color.FromArgb(34, 48, 64) : Color.FromArgb(221, 235, 238);
    public static Color Select => Dark ? Color.FromArgb(20, 70, 66) : Color.FromArgb(208, 235, 232);
    public static Color Alt => Dark ? Color.FromArgb(22, 29, 40) : Color.FromArgb(247, 250, 251);

    [DllImport("dwmapi")] static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);

    public static void Apply(Control control)
    {
        switch (control)
        {
            case Form form:
                form.BackColor = Paper; form.ForeColor = Ink;
                if (AppIcon.Window != null) form.Icon = AppIcon.Window;
                void Title() { int on = Dark ? 1 : 0; DwmSetWindowAttribute(form.Handle, 20, ref on, 4); }
                if (form.IsHandleCreated) Title(); else form.HandleCreated += (_, _) => Title();
                break;
            case Preview p:
                p.BackColor = Color.FromArgb(19, 33, 47);
                p.ForeColor = Color.FromArgb(185, 203, 215);
                break;
            case PictureBox pb when pb.Tag as string == "brand":
                pb.BackColor = Paper;
                var prev = pb.Image;
                pb.Image = AppIcon.RenderBrandMark(Ink, Math.Max(16, pb.Width));
                prev?.Dispose();
                break;
            case Button b:
                bool primary = b.Tag as string == "primary";
                b.BackColor = primary ? Accent : Card;
                b.ForeColor = primary ? Color.White : Ink;
                b.FlatAppearance.BorderColor = primary ? Accent : Border;
                break;
            case Label l:
                if (l.Tag as string == "danger") l.ForeColor = Danger;
                else if (l.Tag as string != "keep") l.ForeColor = l.Tag as string == "muted" ? Muted : Ink;
                break;
            case DataGridView g:
                g.BackgroundColor = Card; g.GridColor = Border;
                g.ColumnHeadersDefaultCellStyle.BackColor = Header;
                g.ColumnHeadersDefaultCellStyle.ForeColor = Ink;
                g.DefaultCellStyle.BackColor = Card;
                g.DefaultCellStyle.ForeColor = Ink;
                g.DefaultCellStyle.SelectionBackColor = Select;
                g.DefaultCellStyle.SelectionForeColor = Ink;
                g.AlternatingRowsDefaultCellStyle.BackColor = Alt;
                break;
            case ComboBox or NumericUpDown or TextBox or ListBox:
                control.BackColor = Card; control.ForeColor = Ink;
                break;
            default:
                control.BackColor = Paper; control.ForeColor = Ink;
                break;
        }
        foreach (Control child in control.Controls) Apply(child);
    }
}

/// <summary>In-app script storage (no file dialogs).</summary>
static class ScriptStore
{
    static readonly string Dir = Path.Combine(AppInfo.Data, "scripts");

    static string FileOf(string name)
    {
        var clean = string.Concat(name.Trim().Select(c => Path.GetInvalidFileNameChars().Contains(c) ? '_' : c));
        if (clean.Length == 0) throw new ArgumentException("スクリプト名を入力してください。");
        return Path.Combine(Dir, clean + ".json");
    }

    public static string[] List()
    {
        if (!Directory.Exists(Dir)) return [];
        return new DirectoryInfo(Dir).GetFiles("*.json").OrderByDescending(f => f.LastWriteTime)
            .Select(f => Path.GetFileNameWithoutExtension(f.Name)).ToArray();
    }

    public static bool Exists(string name) => File.Exists(FileOf(name));
    public static void Save(string name, Macro macro) { Directory.CreateDirectory(Dir); Macro.Save(FileOf(name), macro); }
    public static Macro Load(string name) => Macro.Load(FileOf(name));
    public static void Delete(string name) => File.Delete(FileOf(name));
}

sealed class ScriptDialog : Form
{
    public string ScriptName => name.Text.Trim();
    readonly TextBox name = new() { Width = 360 };
    readonly ListBox list = new() { Width = 360, Height = 190 };

    public ScriptDialog(bool save, Font font)
    {
        Text = save ? "スクリプトを保存" : "スクリプトを読込";
        Font = font;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterParent;
        ClientSize = new(396, save ? 320 : 290);
        var flow = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false, Padding = new(14) };
        Controls.Add(flow);
        list.Items.AddRange(ScriptStore.List());
        list.SelectedIndexChanged += (_, _) => { if (list.SelectedItem is string s) name.Text = s; };
        list.DoubleClick += (_, _) => { if (list.SelectedItem != null) DialogResult = DialogResult.OK; };
        flow.Controls.Add(Studio.Caption(save ? "保存済みスクリプト（選ぶと上書き）" : "保存済みスクリプト（ダブルクリックで読込）"));
        flow.Controls.Add(list);
        if (save)
        {
            flow.Controls.Add(Studio.Caption("スクリプト名"));
            flow.Controls.Add(name);
        }
        var ok = Studio.Button(save ? "保存" : "読込", () =>
        {
            if (!save && list.SelectedItem is string s) name.Text = s;
            if (ScriptName.Length == 0) return;
            DialogResult = DialogResult.OK;
        }, true);
        var delete = Studio.Button("削除", () =>
        {
            if (list.SelectedItem is not string s) return;
            if (MessageBox.Show(this, $"「{s}」を削除しますか？", AppInfo.Name, MessageBoxButtons.YesNo) != DialogResult.Yes) return;
            ScriptStore.Delete(s);
            list.Items.Remove(s);
        });
        var cancel = Studio.Button("キャンセル", () => DialogResult = DialogResult.Cancel);
        flow.Controls.Add(Studio.Bar(ok, delete, cancel));
        CancelButton = cancel;
        Theme.Apply(this);
    }
}

sealed class LogDialog : Form
{
    public LogDialog(Font font)
    {
        Text = "ログ";
        Font = font;
        StartPosition = FormStartPosition.CenterParent;
        ClientSize = new(760, 480);
        var box = new TextBox
        {
            Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Both, WordWrap = false,
            Dock = DockStyle.Fill, Font = new("Consolas", 9.5f), Text = Log.Read()
        };
        box.Select(box.TextLength, 0);
        box.ScrollToCaret();
        var clear = Studio.Button("ログを消去", () => { Log.Clear(); box.Text = ""; });
        var close = Studio.Button("閉じる", Close);
        var bar = Studio.Bar(clear, close);
        bar.Dock = DockStyle.Bottom; bar.Padding = new(8, 4, 0, 4);
        Controls.Add(box);
        Controls.Add(bar);
        Theme.Apply(this);
    }
}

sealed class GuideDialog : Form
{
    public GuideDialog(Font font)
    {
        Text = "使い方";
        Font = font;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterParent;
        ClientSize = new(520, 420);
        var text = new Label
        {
            Dock = DockStyle.Fill, Padding = new(16, 12, 16, 0),
            Text = "【基本の流れ】\n" +
                   "1. 端末を選択して接続します（Android は USB デバッグ、iPhone は API キー）。\n" +
                   "2. 端末画面をクリックして座標を取得、ドラッグで始点と終点を取得します。\n" +
                   "3. 「操作を追加」でタップ / 連打 / 長押し / スワイプ / 画像条件を登録します。\n" +
                   "4. 各操作に名前を付けると、リストと分岐先に表示されます。\n\n" +
                   "【画像条件】\n" +
                   "「画像範囲を選択」で切り抜いた画像（日本語・英語の文字も可）が画面にあるかを判定し、\n" +
                   "一致 / 不一致で前の行・自分自身を含む全行へ分岐できます。\n" +
                   "タップ側の「一致画像の中心をタップ」で、見つかった位置をタップできます。\n\n" +
                   "【スクリプト】\n" +
                   "「保存」「読み込み」はアプリ内で名前を付けて管理します（長期保存・削除も可能）。\n\n" +
                   "【ショートカット】 再生 Ctrl+Alt+F9 ／ 停止 Ctrl+Alt+F10"
        };
        var hide = new CheckBox { Text = "次回から表示しない", AutoSize = true, Checked = Settings.Current.HideGuide, Margin = new(16, 6, 0, 0) };
        var close = Studio.Button("閉じる", () => { Settings.Current.HideGuide = hide.Checked; Settings.Current.Save(); Close(); }, true);
        var bar = Studio.Bar(hide, close);
        bar.Dock = DockStyle.Bottom; bar.Padding = new(0, 4, 0, 4);
        Controls.Add(text);
        Controls.Add(bar);
        AcceptButton = close;
        FormClosing += (_, _) => { Settings.Current.HideGuide = hide.Checked; Settings.Current.Save(); };
        Theme.Apply(this);
    }
}

static class Updater
{
    const string AssetName = "BranchMacro-Setup.exe";
    static readonly HttpClient Http = Create();

    static HttpClient Create()
    {
        var client = new HttpClient { Timeout = TimeSpan.FromMinutes(10) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd(AppInfo.Name);
        client.DefaultRequestHeaders.Accept.ParseAdd("application/vnd.github+json");
        return client;
    }

    static bool IsNewer(string tag, string current)
    {
        static int[] Parts(string v) => v.Trim().TrimStart('v', 'V').Split('.').Select(p => int.TryParse(new string(p.TakeWhile(char.IsDigit).ToArray()), out var n) ? n : 0).ToArray();
        var a = Parts(tag); var b = Parts(current);
        for (int i = 0; i < Math.Max(a.Length, b.Length); i++)
        {
            int x = i < a.Length ? a[i] : 0, y = i < b.Length ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    /// <summary>Checks GitHub Releases. Returns a status line; prompts to install when a newer build exists.</summary>
    public static async Task<string> Check(IWin32Window owner, bool silent)
    {
        try
        {
            using var doc = JsonDocument.Parse(await Http.GetStringAsync($"https://api.github.com/repos/{AppInfo.Repo}/releases/latest"));
            var root = doc.RootElement;
            string tag = root.GetProperty("tag_name").GetString() ?? "";
            string notes = root.TryGetProperty("body", out var b) ? b.GetString() ?? "" : "";
            string? url = null;
            foreach (var asset in root.GetProperty("assets").EnumerateArray())
                if (string.Equals(asset.GetProperty("name").GetString(), AssetName, StringComparison.OrdinalIgnoreCase))
                    url = asset.GetProperty("browser_download_url").GetString();
            if (!IsNewer(tag, AppInfo.Version))
                return silent ? "" : $"最新バージョンです (v{AppInfo.Version})";
            if (url == null)
                return silent ? "" : $"最新リリース {tag} に Windows 版 ({AssetName}) が見つかりませんでした。";
            if (MessageBox.Show(owner, $"現在: v{AppInfo.Version} → 最新: {tag}\n\n{notes}\n\n更新してアプリを再起動しますか？",
                    "アップデート", MessageBoxButtons.YesNo) != DialogResult.Yes) return "";
            return await Install(url);
        }
        catch (Exception ex)
        {
            Log.Write("更新確認エラー: " + ex.Message);
            return silent ? "" : "更新を確認できませんでした: " + ex.Message;
        }
    }

    static async Task<string> Install(string url)
    {
        var temp = Path.Combine(Path.GetTempPath(), "BranchMacro-Setup.exe");
        using (var response = await Http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead))
        {
            response.EnsureSuccessStatusCode();
            await using var file = File.Create(temp);
            await response.Content.CopyToAsync(file);
        }
        Log.Write("インストーラを起動してアップデートを適用します。");
        Process.Start(new ProcessStartInfo(temp, "/SILENT /CLOSEAPPLICATIONS /RESTARTAPPLICATIONS /NORESTART") { UseShellExecute = true });
        Application.Exit();
        return "更新を適用しています…";
    }
}

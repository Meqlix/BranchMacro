using System.Drawing.Drawing2D;

namespace BranchMacro;

sealed class Preview : Control
{
    public Bitmap? Frame { get; private set; }
    Point? from, to;

    public Preview()
    {
        DoubleBuffered = true;
        BackColor = Color.FromArgb(19, 33, 47);
        ForeColor = Color.FromArgb(185, 203, 215);
        Cursor = Cursors.Cross;
        ResizeRedraw = true;
        AccessibleName = "iPhone画面";
    }

    public void SetFrame(Bitmap? value)
    {
        Frame?.Dispose();
        Frame = value;
        Invalidate();
    }

    Rectangle ImageRect()
    {
        if (Frame == null || ClientSize.Width < 2 || ClientSize.Height < 2) return Rectangle.Empty;
        var scale = Math.Min((double)Width / Frame.Width, (double)Height / Frame.Height);
        int w = Math.Max(1, (int)(Frame.Width * scale));
        int h = Math.Max(1, (int)(Frame.Height * scale));
        return new((Width - w) / 2, (Height - h) / 2, w, h);
    }

    public Point? ToPixel(Point p)
    {
        var bounds = ImageRect();
        if (Frame == null || !bounds.Contains(p)) return null;
        return new((p.X - bounds.X) * Frame.Width / bounds.Width, (p.Y - bounds.Y) * Frame.Height / bounds.Height);
    }

    public void StartSelection(Point p) { from = to = p; Invalidate(); }
    public void UpdateSelection(Point p) { to = p; Invalidate(); }
    public void EndSelection() { from = to = null; Invalidate(); }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        if (Frame == null)
        {
            TextRenderer.DrawText(e.Graphics, "プレビュー待機中", Font, ClientRectangle, ForeColor,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
            return;
        }
        e.Graphics.InterpolationMode = InterpolationMode.Bilinear;
        e.Graphics.DrawImage(Frame, ImageRect());
        if (from is Point a && to is Point b)
        {
            var bounds = Rectangle.FromLTRB(Math.Min(a.X, b.X), Math.Min(a.Y, b.Y), Math.Max(a.X, b.X), Math.Max(a.Y, b.Y));
            using var shade = new SolidBrush(Color.FromArgb(65, 65, 220, 190));
            using var outline = new Pen(Color.FromArgb(93, 247, 215), 2);
            e.Graphics.FillRectangle(shade, bounds);
            e.Graphics.DrawRectangle(outline, bounds);
        }
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) SetFrame(null);
        base.Dispose(disposing);
    }
}
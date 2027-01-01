using System.Runtime.InteropServices;

namespace VirtualScreen;

/// <summary>The window that is drawn into: it covers the glasses' display, or is an ordinary window for a preview.</summary>
public sealed class OutputForm : Form
{
    private readonly bool _preview;
    private Point _dragFrom;
    private double _yaw, _pitch;

    public OutputForm(DisplayInfo? glasses)
    {
        _preview = glasses == null;
        Text = "Virtual Screen preview: drag to look around";
        BackColor = Color.Black;
        SetStyle(ControlStyles.Opaque | ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint, true);
        StartPosition = FormStartPosition.Manual;
        if (glasses == null)
        {
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(960, 600);
            MinimumSize = new Size(320, 240);
            return;
        }
        FormBorderStyle = FormBorderStyle.None;
        ShowInTaskbar = false;
        TopMost = true;
        Bounds = glasses.Bounds;
    }

    /// <summary>Where the preview looks; dragging moves it.</summary>
    public Pose PreviewPose => new(Placement.Direction(Volatile.Read(ref _yaw), Volatile.Read(ref _pitch)), default);

    protected override bool ShowWithoutActivation => !_preview;

    protected override CreateParams CreateParams
    {
        get
        {
            var p = base.CreateParams;
            if (!_preview) p.ExStyle |= 0x08000000 | 0x20 | 0x80; // never active, clicks pass through, not in Alt+Tab
            return p;
        }
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        // Keeps this window out of captures, otherwise it would show itself endlessly.
        SetWindowDisplayAffinity(Handle, 0x11);
    }

    protected override void OnMouseDown(MouseEventArgs e) => _dragFrom = e.Location;

    protected override void OnMouseMove(MouseEventArgs e)
    {
        if (!_preview || e.Button != MouseButtons.Left) return;
        Volatile.Write(ref _yaw, _yaw - (e.X - _dragFrom.X) * 0.0015);
        Volatile.Write(ref _pitch, Math.Clamp(_pitch + (e.Y - _dragFrom.Y) * 0.0015, -1.4, 1.4));
        _dragFrom = e.Location;
    }

    [DllImport("user32")] private static extern bool SetWindowDisplayAffinity(nint h, uint affinity);
}

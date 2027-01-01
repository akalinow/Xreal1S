using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;

namespace VirtualScreen;

public sealed record DisplayInfo(string Device, string Name, Rectangle Bounds, bool Primary, nint Handle)
{
    public bool LooksLikeGlasses => Name.Contains("xreal", StringComparison.OrdinalIgnoreCase) || Name.Contains("nreal", StringComparison.OrdinalIgnoreCase);
    public override string ToString() => $"{Name} ({Bounds.Width}×{Bounds.Height}{(Primary ? ", main" : "")})";
}

public sealed record WindowInfo(nint Handle, string Program, string Title);

/// <summary>Finds monitors and open windows.</summary>
public static partial class Desktop
{
    public static List<DisplayInfo> Displays()
    {
        var names = FriendlyNames();
        return Screen.AllScreens.Select(s =>
        {
            var middle = new Point(s.Bounds.X + s.Bounds.Width / 2, s.Bounds.Y + s.Bounds.Height / 2);
            var name = names.GetValueOrDefault(s.DeviceName);
            return new DisplayInfo(s.DeviceName, string.IsNullOrEmpty(name) ? "Display " + s.DeviceName.TrimStart('\\', '.').Replace("DISPLAY", "") : name,
                s.Bounds, s.Primary, MonitorFromPoint(middle, 2));
        }).ToList();
    }

    /// <summary>The glasses by name, or the only display that is not the main one.</summary>
    public static DisplayInfo? GuessGlasses(IReadOnlyList<DisplayInfo> displays)
    {
        if (displays.FirstOrDefault(d => d.LooksLikeGlasses) is { } named) return named;
        var others = displays.Where(d => !d.Primary).ToList();
        return others.Count == 1 ? others[0] : null;
    }

    /// <summary>Uses all connected displays side by side, like Win+P, Extend. False if there is only one.</summary>
    public static bool Extend() => SetDisplayConfig(0, 0, 0, 0, 0x80 | 0x04) == 0;

    /// <summary>Windows that could be shown, without this app's own.</summary>
    public static List<WindowInfo> Windows()
    {
        var found = new List<WindowInfo>();
        EnumWindows((h, _) =>
        {
            if (!IsWindowVisible(h) || GetWindow(h, 4) != 0 || (GetWindowLong(h, -20) & 0x80) != 0) return true; // owned or tool windows
            if (DwmGetWindowAttribute(h, 14, out var cloaked, 4) == 0 && cloaked != 0) return true;
            var title = new StringBuilder(256);
            if (GetWindowText(h, title, title.Capacity) == 0) return true;
            GetWindowThreadProcessId(h, out var id);
            if (id == Environment.ProcessId) return true;
            try
            {
                using var p = Process.GetProcessById((int)id);
                if (title.ToString() != "Program Manager") found.Add(new(h, p.ProcessName, title.ToString()));
            }
            catch (Exception e) when (e is ArgumentException or InvalidOperationException) { } // it has just closed
            return true;
        }, 0);
        return found;
    }

    public static bool Exists(nint window) => IsWindow(window);

    /// <summary>Brings a screen's window to the front and puts the mouse in the middle of it.</summary>
    public static void WorkIn(ScreenState screen)
    {
        if (screen.Handle == 0) return;
        Rectangle area;
        if (screen.Kind == SourceKind.Window)
        {
            if (IsIconic(screen.Handle)) ShowWindow(screen.Handle, 9);
            SetForegroundWindow(screen.Handle);
            if (!GetWindowRect(screen.Handle, out var r)) return;
            area = Rectangle.FromLTRB(r.Left, r.Top, r.Right, r.Bottom);
        }
        else if (Displays().FirstOrDefault(d => d.Handle == screen.Handle) is { } display) area = display.Bounds;
        else return;
        SetCursorPos(area.X + area.Width / 2, area.Y + area.Height / 2);
    }

    /// <summary>If the mouse wandered onto the glasses' own display, where it would be invisible, puts it back.</summary>
    public static void KeepMouseOff(Rectangle glasses, IEnumerable<Rectangle> others)
    {
        if (!GetCursorPos(out var p) || !glasses.Contains(p)) return;
        var back = NearestPoint(p, others);
        if (back is { } b) SetCursorPos(b.X, b.Y);
    }

    public static Point? NearestPoint(Point p, IEnumerable<Rectangle> areas) => areas
        .Select(a => (Point?)new Point(Math.Clamp(p.X, a.Left, a.Right - 1), Math.Clamp(p.Y, a.Top, a.Bottom - 1)))
        .MinBy(q => Math.Pow(q!.Value.X - p.X, 2) + Math.Pow(q.Value.Y - p.Y, 2));

    /// <summary>Device name ("\\.\DISPLAY1") to the name the monitor gives itself.</summary>
    private static Dictionary<string, string> FriendlyNames()
    {
        const int pathSize = 72, modeSize = 64, activeOnly = 2;
        var names = new Dictionary<string, string>();
        if (GetDisplayConfigBufferSizes(activeOnly, out var paths, out var modes) != 0) return names;
        var path = new byte[paths * pathSize];
        if (QueryDisplayConfig(activeOnly, ref paths, path, ref modes, new byte[modes * modeSize], 0) != 0) return names;
        for (var i = 0; i < paths; i++)
        {
            var source = DeviceInfo(1, 84, path.AsSpan(i * pathSize, 12));
            var target = DeviceInfo(2, 420, path.AsSpan(i * pathSize + 20, 12));
            if (source != null && target != null) names.TryAdd(Text(source, 20, 64), Text(target, 36, 128));
        }
        return names;
    }

    private static byte[]? DeviceInfo(int type, int size, ReadOnlySpan<byte> adapterAndId)
    {
        var b = new byte[size];
        BitConverter.TryWriteBytes(b, type);
        BitConverter.TryWriteBytes(b.AsSpan(4), size);
        adapterAndId.CopyTo(b.AsSpan(8));
        return DisplayConfigGetDeviceInfo(b) == 0 ? b : null;
    }

    private static string Text(byte[] b, int at, int length) => Encoding.Unicode.GetString(b, at, length).Split('\0')[0];

    [StructLayout(LayoutKind.Sequential)] private struct Rect { public int Left, Top, Right, Bottom; }
    private delegate bool EnumProc(nint window, nint data);

    [DllImport("user32")] private static extern nint MonitorFromPoint(Point p, int flags);
    [DllImport("user32")] private static extern bool EnumWindows(EnumProc f, nint data);
    [DllImport("user32")] private static extern bool IsWindow(nint h);
    [DllImport("user32")] private static extern bool IsWindowVisible(nint h);
    [DllImport("user32")] private static extern bool IsIconic(nint h);
    [DllImport("user32")] private static extern nint GetWindow(nint h, int what);
    [DllImport("user32", EntryPoint = "GetWindowLongW")] private static extern int GetWindowLong(nint h, int index);
    [DllImport("user32", CharSet = CharSet.Unicode)] private static extern int GetWindowText(nint h, StringBuilder text, int max);
    [DllImport("user32")] private static extern int GetWindowThreadProcessId(nint h, out uint process);
    [DllImport("user32")] private static extern bool GetWindowRect(nint h, out Rect r);
    [DllImport("user32")] private static extern bool ShowWindow(nint h, int command);
    [DllImport("user32")] private static extern bool SetForegroundWindow(nint h);
    [DllImport("user32")] private static extern bool GetCursorPos(out Point p);
    [DllImport("user32")] private static extern bool SetCursorPos(int x, int y);
    [DllImport("dwmapi")] private static extern int DwmGetWindowAttribute(nint h, int attribute, out int value, int size);
    [DllImport("user32")] private static extern int GetDisplayConfigBufferSizes(int flags, out int paths, out int modes);
    [DllImport("user32")] private static extern int QueryDisplayConfig(int flags, ref int paths, byte[] path, ref int modes, byte[] mode, nint topology);
    [DllImport("user32")] private static extern int SetDisplayConfig(int paths, nint path, int modes, nint mode, int flags);
    [DllImport("user32")] private static extern int DisplayConfigGetDeviceInfo(byte[] info);
}

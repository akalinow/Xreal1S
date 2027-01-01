using System.Runtime.InteropServices;

namespace VirtualScreen;

/// <summary>The control panel.</summary>
public sealed class MainForm : Form
{
    // No letters: Ctrl+Alt is the same as AltGr, which types Polish letters.
    private static readonly (Keys Key, string Keys, string Does)[] Shortcuts =
    [
        (Keys.Home, "Ctrl+Alt+Home", "put the screens in front of you"),
        (Keys.Enter, "Ctrl+Alt+Enter", "work in the screen you look at"),
        (Keys.PageUp, "Ctrl+Alt+Page Up", "make it bigger"),
        (Keys.PageDown, "Ctrl+Alt+Page Down", "make it smaller"),
        (Keys.End, "Ctrl+Alt+End", "hide or show everything"),
    ];

    private static readonly string SettingsFile = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "VirtualScreen", "screens.json");

    private readonly List<ScreenState> _screens = ScreenState.Load(ReadSettings());
    private readonly MotionReader _motion = new();
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 500 };
    private readonly Label _status = new() { AutoSize = true, Margin = new Padding(3, 3, 3, 10) };
    private readonly ComboBox _display = new() { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Fill };
    private readonly Button _start = new() { Text = "Start on glasses", AutoSize = true };
    private readonly Button _preview = new() { Text = "Preview", AutoSize = true };
    private readonly Button _recentre = new() { Text = "Recentre", AutoSize = true };
    private readonly ListBox _list = new() { Dock = DockStyle.Fill, IntegralHeight = false };
    private readonly Button _add = new() { Text = "Add screen ▾", AutoSize = true };
    private readonly Button _remove = new() { Text = "Remove", AutoSize = true };
    private readonly TrackBar _yaw = Slider(-ScreenState.MaxYaw, ScreenState.MaxYaw, 30);
    private readonly TrackBar _pitch = Slider(-ScreenState.MaxPitch, ScreenState.MaxPitch, 15);
    private readonly TrackBar _size = Slider(ScreenState.MinSize, ScreenState.MaxSize, 25);
    private readonly TrackBar _curve = Slider(0, 100, 10);
    private readonly TrackBar _tilt = Slider(-ScreenState.MaxTilt, ScreenState.MaxTilt, 15);
    private readonly List<string> _takenShortcuts = [];
    private readonly ContextMenuStrip _menu = new();

    private List<DisplayInfo> _displays = [];
    private OutputForm? _form;
    private Output? _output;
    private DisplayInfo? _runningOn;
    private string? _error;
    private bool _filling;

    public MainForm()
    {
        Text = "Virtual Screen";
        AutoScaleMode = AutoScaleMode.Dpi;
        AutoScaleDimensions = new SizeF(96, 96);
        Font = new Font("Segoe UI", 10);
        ClientSize = new Size(560, 740);
        MinimumSize = new Size(480, 700);
        Padding = new Padding(12);
        BuildLayout();

        _start.Click += (_, _) =>
        {
            if (_runningOn != null) Stop();
            else if (_display.SelectedItem is DisplayInfo d) Start(d);
            else if (_displays.Count < 2) _error = Desktop.Extend() ? null : "Windows found no other display to turn on. Check the cable.";
            ShowStatus();
        };
        _preview.Click += (_, _) => { if (_form != null && _runningOn == null) Stop(); else Start(null); };
        _recentre.Click += (_, _) => _output?.Recentre();
        _add.Click += (_, _) => ShowAddMenu();
        _remove.Click += (_, _) => RemoveSelected();
        _list.SelectedIndexChanged += (_, _) => ShowSelected();
        _list.DoubleClick += (_, _) => { if (Selected is { } s) Desktop.WorkIn(s); };
        foreach (var t in new[] { _yaw, _pitch, _size, _curve, _tilt }) t.ValueChanged += (_, _) => ApplySliders();
        _timer.Tick += (_, _) => Refresh(false);
        _timer.Start();
        Refresh(true);
    }

    private ScreenState? Selected => _list.SelectedIndex is var i and >= 0 && i < _screens.Count ? _screens[i] : null;

    private static TrackBar Slider(int min, int max, int tick) =>
        new() { Minimum = min, Maximum = max, TickFrequency = tick, LargeChange = 5, Dock = DockStyle.Fill };

    private static FlowLayoutPanel Row(params Control[] controls)
    {
        var p = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill, Margin = new Padding(0, 4, 0, 8) };
        p.Controls.AddRange(controls);
        return p;
    }

    private void BuildLayout()
    {
        var table = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2 };
        table.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        table.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        void Add(Control c, string? label = null)
        {
            var row = table.RowCount++;
            table.RowStyles.Add(c == _list ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.AutoSize));
            if (label != null) table.Controls.Add(new Label { Text = label, AutoSize = true, Anchor = AnchorStyles.Left }, 0, row);
            table.Controls.Add(c, label == null ? 0 : 1, row);
            if (label == null) table.SetColumnSpan(c, 2);
        }
        table.RowCount = 0;
        Add(_status);
        Add(_display, "Glasses");
        Add(Row(_start, _preview, _recentre));
        Add(_list);
        Add(Row(_add, _remove));
        Add(_yaw, "Left / right");
        Add(_pitch, "Down / up");
        Add(_size, "Size");
        Add(_curve, "Curve");
        Add(_tilt, "Tilt (right: top closer)");
        Add(new Label
        {
            AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(3, 10, 3, 0),
            Text = string.Join("\n", Shortcuts.Select(s => $"{s.Keys}: {s.Does}")),
        });
        Controls.Add(table);
    }

    /// <summary>Looks at what is connected and open, and shows it.</summary>
    private void Refresh(bool first)
    {
        var displays = Desktop.Displays();
        if (first || !displays.SequenceEqual(_displays))
        {
            var chosen = (_display.SelectedItem as DisplayInfo)?.Device;
            _displays = displays;
            _display.Items.Clear();
            _display.Items.AddRange(displays.Where(d => displays.Count > 1).ToArray<object>());
            _display.SelectedItem = displays.FirstOrDefault(d => d.LooksLikeGlasses)
                ?? displays.FirstOrDefault(d => d.Device == chosen && !d.Primary) ?? Desktop.GuessGlasses(displays);
            // The picture would be in the wrong place or on the wrong display.
            if (_runningOn != null && !displays.Contains(_runningOn)) Stop();
        }
        if (first && _screens.Count == 0) AddScreen(SourceKind.Monitor, MainDisplay()?.Device ?? "", "Main display", MainDisplay()?.Handle ?? 0);
        FindSources();
        if (_output?.Failure is { } f)
        {
            _error = "Drawing stopped: " + f.Message;
            Stop();
        }
        ShowStatus();
        FillList();
    }

    private DisplayInfo? MainDisplay() => _displays.FirstOrDefault(d => d.Primary);

    private void FindSources()
    {
        var glasses = _runningOn ?? _display.SelectedItem as DisplayInfo;
        List<WindowInfo>? windows = null;
        foreach (var s in _screens)
        {
            var before = s.Handle;
            if (s.Kind == SourceKind.Monitor)
                s.Handle = _displays.FirstOrDefault(d => d.Device == s.Source && d != glasses)?.Handle ?? 0;
            else if (!Desktop.Exists(s.Handle))
            {
                windows ??= Desktop.Windows();
                var free = windows.Where(w => w.Program == s.Source && _screens.All(o => o.Handle != w.Handle)).ToList();
                s.Handle = (free.FirstOrDefault(w => w.Title == s.Title) ?? free.FirstOrDefault())?.Handle ?? 0;
            }
            if (s.Handle != before) s.Problem = null;
        }
    }

    private void ShowStatus()
    {
        var display = _runningOn != null ? $"Showing on {_runningOn.Name}"
            : _display.SelectedItem is DisplayInfo d ? $"Ready to show on {d.Name}"
            : _displays.Count < 2 ? "The glasses' display is off. Connect the glasses, then turn it on here."
            : "Choose which display is the glasses.";
        var lines = new List<string>
        {
            display,
            _motion.Pose != null ? "Head tracking: working" : "Head tracking: no data from the glasses (the picture will move with your head)",
        };
        if (_takenShortcuts.Count > 0) lines.Add("Used by another app: " + string.Join(", ", _takenShortcuts));
        if (_error != null) lines.Add(_error);
        _status.Text = string.Join("\n", lines);
        _status.MaximumSize = new Size(ClientSize.Width - Padding.Horizontal - 6, 0);
        _start.Text = _runningOn != null ? "Stop" : _displays.Count < 2 ? "Turn on glasses' display" : "Start on glasses";
        _start.Enabled = _runningOn != null || _display.SelectedItem != null || _displays.Count < 2;
        _preview.Text = _form != null && _runningOn == null ? "Close preview" : "Preview";
        _recentre.Enabled = _output != null;
        _display.Enabled = _runningOn == null;
    }

    private void FillList()
    {
        var names = _screens.Select(s =>
            (s.Kind == SourceKind.Monitor ? "Display: " : "Window: ") + s.Title
            + (s.Handle == 0 ? "  (not found)" : s.Problem != null ? $"  ({s.Problem})" : "")).ToArray();
        if (!names.SequenceEqual(_list.Items.Cast<string>()))
        {
            var selected = Math.Clamp(_list.SelectedIndex, 0, Math.Max(0, names.Length - 1));
            _list.BeginUpdate();
            _list.Items.Clear();
            _list.Items.AddRange(names);
            if (names.Length > 0) _list.SelectedIndex = selected;
            _list.EndUpdate();
        }
        ShowSelected();
        _add.Enabled = _screens.Count < ScreenState.Slots.Length;
    }

    private void ShowSelected()
    {
        _filling = true;
        var s = Selected;
        foreach (var c in new Control[] { _yaw, _pitch, _size, _curve, _tilt, _remove }) c.Enabled = s != null;
        if (s != null) (_yaw.Value, _pitch.Value, _size.Value, _curve.Value, _tilt.Value) = (s.Yaw, s.Pitch, s.Size, s.Curve, s.Tilt);
        _filling = false;
    }

    private void ApplySliders()
    {
        if (!_filling && Selected is { } s) (s.Yaw, s.Pitch, s.Size, s.Curve, s.Tilt) = (_yaw.Value, _pitch.Value, _size.Value, _curve.Value, _tilt.Value);
    }

    private void ShowAddMenu()
    {
        _menu.Items.Clear();
        void Item(string text, SourceKind kind, string source, string title, nint handle)
        {
            if (_screens.Any(s => s.Handle == handle)) return;
            var shown = text.Length > 70 ? text[..70] + "…" : text;
            _menu.Items.Add(shown.Replace("&", "&&"), null, (_, _) => { AddScreen(kind, source, title, handle); FillList(); _list.SelectedIndex = _screens.Count - 1; });
        }
        var glasses = _runningOn ?? _display.SelectedItem as DisplayInfo;
        foreach (var d in _displays.Where(d => d != glasses)) Item("Display: " + d, SourceKind.Monitor, d.Device, d.Name, d.Handle);
        foreach (var w in Desktop.Windows()) Item(w.Title, SourceKind.Window, w.Program, w.Title, w.Handle);
        if (_menu.Items.Count == 0) _menu.Items.Add(new ToolStripMenuItem("Nothing else is open") { Enabled = false });
        _menu.Show(_add, new Point(0, _add.Height));
    }

    private void AddScreen(SourceKind kind, string source, string title, nint handle)
    {
        if (_screens.Count >= ScreenState.Slots.Length) return;
        var (yaw, pitch) = ScreenState.FreeSlot(_screens);
        _screens.Add(new ScreenState { Kind = kind, Source = source, Title = title, Handle = handle, Yaw = yaw, Pitch = pitch });
        _output?.SetScreens(_screens);
    }

    private void RemoveSelected()
    {
        if (Selected is not { } s) return;
        _screens.Remove(s);
        _output?.SetScreens(_screens);
        FillList();
    }

    /// <summary>Starts on the given display, or in a preview window.</summary>
    private void Start(DisplayInfo? glasses)
    {
        Stop();
        _error = null;
        _runningOn = glasses;
        FindSources();
        var form = _form = new OutputForm(glasses);
        form.FormClosed += (_, _) => { if (_form == form) Stop(); };
        form.Show();
        if (glasses != null) form.Bounds = glasses.Bounds; // again, as moving to a display with other scaling resizes it
        Func<Pose?> pose = glasses != null ? () => _motion.Pose : () => form.PreviewPose;
        // A preview starts at the direction it is dragged from, so its first anchor is straight ahead.
        var output = _output = new Output(form.Handle, form.ClientSize, pose, _screens, glasses?.Bounds,
            _displays.Where(d => d != glasses).Select(d => d.Bounds));
        form.ClientSizeChanged += (_, _) => { if (form.WindowState != FormWindowState.Minimized) output.Resize(form.ClientSize); };
        if (glasses != null) SetThreadExecutionState(0x80000003); // no sleep or screen saver
        ShowStatus();
    }

    private void Stop()
    {
        var (form, output) = (_form, _output);
        (_form, _output, _runningOn) = (null, null, null);
        output?.Dispose();
        form?.Dispose();
        SetThreadExecutionState(0x80000000);
        ShowStatus();
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        _takenShortcuts.Clear();
        for (var i = 0; i < Shortcuts.Length; i++)
            if (!RegisterHotKey(Handle, i, 0x0003, (uint)Shortcuts[i].Key)) _takenShortcuts.Add(Shortcuts[i].Keys);
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == 0x0312) OnShortcut((int)m.WParam);
        base.WndProc(ref m);
    }

    private void OnShortcut(int id)
    {
        if (_output is not { } o) return;
        switch (Shortcuts[id].Key)
        {
            case Keys.Home: o.Recentre(); break;
            case Keys.Enter: if (o.LookedAt is { } s) Desktop.WorkIn(s); break;
            case Keys.PageUp: ResizeLookedAt(10); break;
            case Keys.PageDown: ResizeLookedAt(-10); break;
            case Keys.End: o.Hidden = !o.Hidden; break;
        }
    }

    private void ResizeLookedAt(int change)
    {
        if (_output?.LookedAt is not { } s) return;
        s.Size = Math.Clamp(s.Size + change, ScreenState.MinSize, ScreenState.MaxSize);
        ShowSelected();
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        _timer.Stop();
        Stop();
        _motion.Dispose();
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(SettingsFile)!);
            File.WriteAllText(SettingsFile, ScreenState.Save(_screens));
        }
        catch (Exception x) when (x is IOException or UnauthorizedAccessException)
        {
            MessageBox.Show("Your screens could not be saved: " + x.Message, "Virtual Screen");
        }
        base.OnFormClosed(e);
    }

    private static string? ReadSettings()
    {
        try { return File.Exists(SettingsFile) ? File.ReadAllText(SettingsFile) : null; }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return null; }
    }

    [DllImport("user32")] private static extern bool RegisterHotKey(nint h, int id, uint modifiers, uint key);
    [DllImport("kernel32")] private static extern uint SetThreadExecutionState(uint flags);
}

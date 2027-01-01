using System.Runtime.InteropServices;
using Vortice.Direct3D11;
using Vortice.DXGI;

namespace VirtualScreen;

/// <summary>Draws into a window on its own thread, in step with that display, until disposed.</summary>
public sealed class Output : IDisposable
{
    /// <summary>Roughly how long it takes until a drawn frame is visible.</summary>
    private const double PredictionSeconds = 0.025;

    private readonly nint _window;
    private readonly Func<Pose?> _pose;
    private readonly Rectangle? _glasses;
    private readonly Rectangle[] _otherDisplays;
    private readonly Thread _thread;
    private volatile bool _running = true;
    private volatile bool _recentre = true;
    private volatile ScreenState[] _screens;
    private volatile ScreenState? _lookedAt;
    private long _size;

    /// <param name="glasses">The display to keep the mouse off; null for a preview.</param>
    public Output(nint window, Size size, Func<Pose?> pose, IEnumerable<ScreenState> screens, Rectangle? glasses, IEnumerable<Rectangle> otherDisplays)
    {
        _window = window;
        _pose = pose;
        _screens = screens.ToArray();
        _glasses = glasses;
        _otherDisplays = otherDisplays.ToArray();
        Resize(size);
        _thread = new Thread(Run) { IsBackground = true, Name = "output", Priority = ThreadPriority.AboveNormal };
        _thread.SetApartmentState(ApartmentState.MTA);
        _thread.Start();
    }

    /// <summary>Set if drawing had to stop.</summary>
    public Exception? Failure { get; private set; }
    public ScreenState? LookedAt => _lookedAt;
    public volatile bool Hidden;

    public void SetScreens(IEnumerable<ScreenState> screens) => _screens = screens.ToArray();
    public void Recentre() => _recentre = true;
    public void Resize(Size s) => Interlocked.Exchange(ref _size, (long)Math.Max(1, s.Width) << 32 | (uint)Math.Max(1, s.Height));

    private void Run()
    {
        try { Loop(); }
        catch (Exception e) { Failure = e; } // shown by the control panel
    }

    private void Loop()
    {
        using var renderer = new Renderer();
        using var dxgi = renderer.Device.QueryInterface<IDXGIDevice>();
        using var adapter = dxgi.GetAdapter();
        using var factory = adapter.GetParent<IDXGIFactory2>();
        var size = Interlocked.Read(ref _size);
        int width = (int)(size >> 32), height = (int)size;
        const SwapChainFlags flags = SwapChainFlags.FrameLatencyWaitableObject;
        using var first = factory.CreateSwapChainForHwnd(renderer.Device, _window, new SwapChainDescription1
        {
            Width = (uint)width, Height = (uint)height, Format = Format.B8G8R8A8_UNorm, BufferCount = 2,
            BufferUsage = Usage.RenderTargetOutput, SampleDescription = new SampleDescription(1, 0),
            SwapEffect = SwapEffect.FlipDiscard, Scaling = Scaling.Stretch, Flags = flags,
        });
        factory.MakeWindowAssociation(_window, WindowAssociationFlags.IgnoreAll);
        using var chain = first.QueryInterface<IDXGISwapChain2>();
        chain.MaximumFrameLatency = 1;
        var ready = chain.FrameLatencyWaitableObject;
        ID3D11RenderTargetView? target = null;
        Anchor? anchor = null;
        try
        {
            while (_running)
            {
                WaitForSingleObject(ready, 100);
                var wanted = Interlocked.Read(ref _size);
                if (wanted != size)
                {
                    size = wanted;
                    (width, height) = ((int)(size >> 32), (int)size);
                    target?.Dispose();
                    target = null;
                    renderer.Device.ImmediateContext.ClearState();
                    renderer.Device.ImmediateContext.Flush();
                    chain.ResizeBuffers(0, (uint)width, (uint)height, Format.Unknown, flags).CheckError();
                }
                if (target == null)
                {
                    using var back = chain.GetBuffer<ID3D11Texture2D>(0);
                    target = renderer.Device.CreateRenderTargetView(back);
                }

                var screens = _screens;
                renderer.Update(screens);
                // Read the head's position as late as possible. Without one, the picture is fixed to the glasses.
                var pose = _pose();
                var head = pose?.Predict(PredictionSeconds) ?? Quat.Identity;
                if (pose == null) { anchor = null; _recentre = false; }
                else if (anchor == null || _recentre) { anchor = Anchor.Facing(head); _recentre = false; }
                var ahead = anchor ?? default;
                var looked = screens.MinBy(s => Placement.AngleTo(head, ahead, s.Yaw, s.Pitch));
                _lookedAt = looked;
                renderer.Draw(target, width, height, Hidden ? [] : screens.OrderBy(s => s == looked), head, ahead);
                chain.Present(1, PresentFlags.None).CheckError();
                if (_glasses is { } g) Desktop.KeepMouseOff(g, _otherDisplays);
            }
        }
        finally
        {
            target?.Dispose();
            CloseHandle(ready);
        }
    }

    public void Dispose()
    {
        _running = false;
        _thread.Join(3000);
    }

    [DllImport("kernel32")] private static extern uint WaitForSingleObject(nint handle, uint millis);
    [DllImport("kernel32")] private static extern bool CloseHandle(nint handle);
}

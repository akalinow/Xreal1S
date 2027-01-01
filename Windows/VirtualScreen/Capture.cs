using System.Runtime.InteropServices;
using Vortice.Direct3D11;
using Vortice.DXGI;
using ApiInformation = Windows.Foundation.Metadata.ApiInformation;
using Windows.Graphics;
using Windows.Graphics.Capture;
using Windows.Graphics.DirectX;
using Windows.Graphics.DirectX.Direct3D11;
using WinRT;

namespace VirtualScreen;

/// <summary>A live picture of one monitor or window, kept on the graphics card.</summary>
public sealed class Capture : IDisposable
{
    private readonly ID3D11Device _device;
    private readonly IDirect3DDevice _winrtDevice;
    private readonly Direct3D11CaptureFramePool _pool;
    private readonly GraphicsCaptureSession _session;
    private SizeInt32 _poolSize;
    private ID3D11Texture2D? _texture;

    public Capture(ID3D11Device device, SourceKind kind, nint handle)
    {
        _device = device;
        Handle = handle;
        var item = CreateItem(kind, handle);
        using (var dxgi = device.QueryInterface<IDXGIDevice>())
        {
            Marshal.ThrowExceptionForHR(CreateDirect3D11DeviceFromDXGIDevice(dxgi.NativePointer, out var p));
            try { _winrtDevice = MarshalInterface<IDirect3DDevice>.FromAbi(p); }
            finally { Marshal.Release(p); }
        }
        _poolSize = item.Size;
        _pool = Direct3D11CaptureFramePool.CreateFreeThreaded(_winrtDevice, DirectXPixelFormat.B8G8R8A8UIntNormalized, 2, _poolSize);
        _session = _pool.CreateCaptureSession(item);
        // Older Windows versions always draw a yellow border around what is captured.
        if (ApiInformation.IsPropertyPresent("Windows.Graphics.Capture.GraphicsCaptureSession", "IsBorderRequired"))
            _session.IsBorderRequired = false;
        _session.StartCapture();
    }

    public nint Handle { get; }
    /// <summary>Null until the first picture arrives.</summary>
    public ID3D11ShaderResourceView? View { get; private set; }
    public double Aspect { get; private set; } = 1;

    /// <summary>Takes the newest picture, if there is a new one.</summary>
    public void Update(ID3D11DeviceContext context)
    {
        Direct3D11CaptureFrame? newest = null;
        while (_pool.TryGetNextFrame() is { } f)
        {
            newest?.Dispose();
            newest = f;
        }
        if (newest == null) return;
        var size = newest.ContentSize;
        using (newest)
        {
            var access = newest.Surface.As<IDirect3DDxgiInterfaceAccess>();
            var id = typeof(ID3D11Texture2D).GUID;
            using var source = new ID3D11Texture2D(access.GetInterface(ref id));
            // After a window grows, the first pictures are still cut to the old size.
            var w = Math.Min(size.Width, (int)source.Description.Width);
            var h = Math.Min(size.Height, (int)source.Description.Height);
            if (w > 0 && h > 0) Copy(context, source, w, h);
        }
        if (size.Width > 0 && size.Height > 0 && (size.Width != _poolSize.Width || size.Height != _poolSize.Height))
        {
            _poolSize = size;
            _pool.Recreate(_winrtDevice, DirectXPixelFormat.B8G8R8A8UIntNormalized, 2, size);
        }
    }

    private void Copy(ID3D11DeviceContext context, ID3D11Texture2D source, int w, int h)
    {
        if (_texture == null || _texture.Description.Width != w || _texture.Description.Height != h)
        {
            View?.Dispose();
            _texture?.Dispose();
            // Smaller versions of the picture keep text from shimmering when it is shown smaller than it is.
            _texture = _device.CreateTexture2D(new Texture2DDescription(Format.B8G8R8A8_UNorm, (uint)w, (uint)h, 1, 0,
                BindFlags.ShaderResource | BindFlags.RenderTarget, miscFlags: ResourceOptionFlags.GenerateMips));
            View = _device.CreateShaderResourceView(_texture);
            Aspect = (double)w / h;
        }
        context.CopySubresourceRegion(_texture, 0, 0, 0, 0, source, 0, new Vortice.Mathematics.Box(0, 0, 0, w, h, 1));
        context.GenerateMips(View!);
    }

    public void Dispose()
    {
        _session.Dispose();
        _pool.Dispose();
        View?.Dispose();
        _texture?.Dispose();
    }

    private static GraphicsCaptureItem CreateItem(SourceKind kind, nint handle)
    {
        var interop = GraphicsCaptureItem.As<IGraphicsCaptureItemInterop>();
        var id = new Guid("79C3F95B-31F7-4EC2-A464-632EF5D30760");
        var p = kind == SourceKind.Monitor ? interop.CreateForMonitor(handle, ref id) : interop.CreateForWindow(handle, ref id);
        try { return GraphicsCaptureItem.FromAbi(p); }
        finally { Marshal.Release(p); }
    }

    [DllImport("d3d11")] private static extern int CreateDirect3D11DeviceFromDXGIDevice(nint dxgiDevice, out nint device);

    [ComImport, Guid("3628E81B-3CAC-4C60-B7F4-23CE0E0C3356"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IGraphicsCaptureItemInterop
    {
        nint CreateForWindow(nint window, ref Guid id);
        nint CreateForMonitor(nint monitor, ref Guid id);
    }

    [ComImport, Guid("A9B3D012-3DF2-4EE3-B8D1-8695F457D3C1"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IDirect3DDxgiInterfaceAccess
    {
        nint GetInterface(ref Guid id);
    }
}

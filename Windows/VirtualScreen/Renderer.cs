using System.Numerics;
using System.Runtime.InteropServices;
using Vortice.D3DCompiler;
using Vortice.Direct3D;
using Vortice.Direct3D11;
using Vortice.DXGI;
using Vortice.Mathematics;

namespace VirtualScreen;

/// <summary>Draws the virtual screens as seen from the head. Use from one thread.</summary>
public sealed class Renderer : IDisposable
{
    private const int Points = 2 * (Placement.Strips + 1);
    private static readonly string Shader = $"static const uint strips = {Placement.Strips};\n" + """
        cbuffer Screen : register(b0) { float4 points[2 * (strips + 1)]; };
        Texture2D picture : register(t0);
        SamplerState smooth : register(s0);
        struct V { float4 pos : SV_Position; float2 uv : TEXCOORD0; };
        V vs(uint i : SV_VertexID) {
            V v;
            v.pos = points[i];
            v.uv = float2((i >> 1) / (float)strips, i & 1);
            return v;
        }
        float4 ps(V v) : SV_Target {
            // Fades the last pixel of each edge so that tilted edges are not jagged.
            float2 edge = min(v.uv, 1 - v.uv) / max(fwidth(v.uv), 1e-6);
            return float4(picture.Sample(smooth, v.uv).rgb, 1) * saturate(min(edge.x, edge.y));
        }
        """;

    private readonly ID3D11DeviceContext _context;
    private readonly ID3D11VertexShader _vs;
    private readonly ID3D11PixelShader _ps;
    private readonly ID3D11Buffer _points;
    private readonly ID3D11SamplerState _sampler;
    private readonly ID3D11BlendState _blend;
    private readonly ID3D11RasterizerState _raster;
    private readonly Dictionary<ScreenState, Capture> _captures = [];

    public Renderer()
    {
        D3D11.D3D11CreateDevice(null, DriverType.Hardware, DeviceCreationFlags.BgraSupport,
            [FeatureLevel.Level_11_0], out ID3D11Device? device, out ID3D11DeviceContext? context).CheckError();
        Device = device!;
        _context = context!;
        // Windows delivers captured pictures from its own threads.
        using (var mt = Device.QueryInterface<ID3D11Multithread>()) mt.SetMultithreadProtected(true);
        _vs = Device.CreateVertexShader(Compiler.Compile(Shader, "vs", "screen", "vs_5_0").Span);
        _ps = Device.CreatePixelShader(Compiler.Compile(Shader, "ps", "screen", "ps_5_0").Span);
        _points = Device.CreateBuffer(new BufferDescription(Points * 16, BindFlags.ConstantBuffer));
        _sampler = Device.CreateSamplerState(new SamplerDescription(Filter.Anisotropic, TextureAddressMode.Clamp, 0, 8));
        _blend = Device.CreateBlendState(new BlendDescription(Blend.One, Blend.InverseSourceAlpha));
        _raster = Device.CreateRasterizerState(new RasterizerDescription(CullMode.None, FillMode.Solid));
    }

    public ID3D11Device Device { get; }

    /// <summary>Starts and stops captures to match the screens, and takes their newest pictures.</summary>
    public void Update(IReadOnlyCollection<ScreenState> screens)
    {
        foreach (var (s, c) in _captures.ToList())
        {
            if (screens.Contains(s) && s.Handle == c.Handle) continue;
            c.Dispose();
            _captures.Remove(s);
        }
        foreach (var s in screens)
        {
            if (s.Handle == 0 || s.Problem != null) continue;
            try
            {
                if (!_captures.TryGetValue(s, out var c)) _captures[s] = c = new Capture(Device, s.Kind, s.Handle);
                c.Update(_context);
            }
            catch (Exception e) when (e is COMException or ArgumentException or InvalidCastException or SharpGen.Runtime.SharpGenException)
            {
                Device.DeviceRemovedReason.CheckError(); // that is not this screen's fault
                s.Problem = "Windows does not allow capturing this";
                if (_captures.Remove(s, out var c)) c.Dispose();
            }
        }
    }

    /// <summary>Draws the screens in order, so the last one is on top. Black is see-through on the glasses.</summary>
    public void Draw(ID3D11RenderTargetView target, int width, int height, IEnumerable<ScreenState> screens, Quat head, Anchor anchor)
    {
        _context.ClearRenderTargetView(target, new Color4(0, 0, 0, 1));
        _context.OMSetRenderTargets(target);
        _context.OMSetBlendState(_blend);
        _context.RSSetState(_raster);
        _context.RSSetViewport(0, 0, width, height);
        _context.IASetPrimitiveTopology(PrimitiveTopology.TriangleStrip);
        _context.VSSetShader(_vs);
        _context.VSSetConstantBuffer(0, _points);
        _context.PSSetShader(_ps);
        _context.PSSetSampler(0, _sampler);
        foreach (var s in screens)
        {
            if (!_captures.TryGetValue(s, out var c) || c.View == null) continue;
            Vector4[] points = Placement.Outline(head, anchor, s.Yaw, s.Pitch, s.Size, s.Curve, s.Tilt, c.Aspect, width, height);
            _context.UpdateSubresource(points, _points);
            _context.PSSetShaderResource(0, c.View);
            _context.Draw(Points, 0);
        }
    }

    public void Dispose()
    {
        foreach (var c in _captures.Values) c.Dispose();
        foreach (var d in new IDisposable[] { _raster, _blend, _sampler, _points, _ps, _vs, _context, Device }) d.Dispose();
    }
}

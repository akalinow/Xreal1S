using System.Diagnostics;
using System.Drawing;
using System.Windows.Forms;
using Vortice.Direct3D11;
using Vortice.DXGI;
using Xunit;

namespace VirtualScreen.Tests;

/// <summary>Captures a real window and checks the drawn pixels. Needs a desktop and a graphics card.</summary>
public class PictureTests
{
    private const int W = 960, H = 600;

    [Fact]
    public void CapturedWindowIsDrawnWhereItHangsInTheRoom()
    {
        nint handle = 0;
        Form? form = null;
        using var shown = new ManualResetEventSlim();
        var ui = new Thread(() =>
        {
            // Left half red, right half blue.
            form = new Form { FormBorderStyle = FormBorderStyle.None, StartPosition = FormStartPosition.Manual, Bounds = new(40, 40, 320, 200), BackColor = Color.Blue, ShowInTaskbar = false };
            form.Controls.Add(new Panel { BackColor = Color.Red, Bounds = new(0, 0, form.ClientSize.Width / 2, 2000) });
            form.Shown += (_, _) => { handle = form.Handle; shown.Set(); };
            Application.Run(form);
        });
        ui.SetApartmentState(ApartmentState.STA);
        ui.Start();
        Assert.True(shown.Wait(10000));
        try
        {
            using var renderer = new Renderer();
            var screen = new ScreenState { Kind = SourceKind.Window, Handle = handle, Size = 100, Curve = 0, Tilt = 0 };
            using var texture = renderer.Device.CreateTexture2D(new Texture2DDescription(Format.B8G8R8A8_UNorm, W, H, 1, 1, BindFlags.RenderTarget));
            using var target = renderer.Device.CreateRenderTargetView(texture);

            Color[] Look(double yaw, params Point[] points)
            {
                renderer.Update([screen]);
                renderer.Draw(target, W, H, [screen], Placement.Direction(yaw, 0), default);
                return Read(renderer.Device, texture, points);
            }

            Point left = new(W / 4, H / 2), right = new(W * 3 / 4, H / 2);
            var clock = Stopwatch.StartNew();
            Color[] ahead;
            do { Thread.Sleep(20); ahead = Look(0, left, right); } while (ahead[0].R < 200 && clock.ElapsedMilliseconds < 5000);
            Assert.Null(screen.Problem);
            Assert.Equal([Color.Red.ToArgb(), Color.Blue.ToArgb()], ahead.Select(c => c.ToArgb()));
            // Looking right, the blue half moves to the left and nothing is to the right of it.
            Assert.Equal([Color.Blue.ToArgb(), Color.Black.ToArgb()], Look(0.4, left, right).Select(c => c.ToArgb()));
            // Nothing is drawn with the back turned to it.
            Assert.Equal([Color.Black.ToArgb(), Color.Black.ToArgb()], Look(Math.PI, left, right).Select(c => c.ToArgb()));

            // When curved, the sides come closer and look taller; the middle stays as it was.
            Point aboveSide = new(105, 50), aboveMiddle = new(W / 2 - 5, 50);
            screen.Size = 80;
            Assert.Equal([Color.Black.ToArgb(), Color.Black.ToArgb()], Look(0, aboveSide, aboveMiddle).Select(c => c.ToArgb()));
            screen.Curve = 100;
            Assert.Equal([Color.Red.ToArgb(), Color.Black.ToArgb()], Look(0, aboveSide, aboveMiddle).Select(c => c.ToArgb()));
            // Tilted with the top closer, the top edge looks higher and wider.
            (screen.Curve, screen.Tilt) = (0, 30);
            Assert.Equal([Color.Red.ToArgb(), Color.Black.ToArgb()], Look(0, new(90, 80), new(90, H - 80)).Select(c => c.ToArgb()));
            (screen.Size, screen.Tilt) = (100, 0);

            // The picture follows when the window changes size.
            form!.Invoke(() => form.Size = new(200, 400));
            clock.Restart();
            Color side;
            do { Thread.Sleep(20); side = Look(0, new Point(W / 8, H / 2))[0]; } while (side.ToArgb() != Color.Black.ToArgb() && clock.ElapsedMilliseconds < 5000);
            Assert.Equal(Color.Black.ToArgb(), side.ToArgb());
        }
        finally
        {
            form!.Invoke(form.Close);
            ui.Join(5000);
        }
    }

    private static unsafe Color[] Read(ID3D11Device device, ID3D11Texture2D texture, Point[] points)
    {
        var d = texture.Description;
        d.Usage = ResourceUsage.Staging;
        d.BindFlags = BindFlags.None;
        d.CPUAccessFlags = CpuAccessFlags.Read;
        using var copy = device.CreateTexture2D(d);
        var context = device.ImmediateContext;
        context.CopyResource(copy, texture);
        var map = context.Map(copy, 0, MapMode.Read);
        var colours = points.Select(p => Color.FromArgb(*(int*)(map.DataPointer + p.Y * (int)map.RowPitch + p.X * 4))).ToArray();
        context.Unmap(copy, 0);
        return colours;
    }
}

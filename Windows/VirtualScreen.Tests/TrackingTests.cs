using System.Net;
using System.Net.Sockets;
using Xunit;
using Xunit.Abstractions;

namespace VirtualScreen.Tests;

public class TrackingTests(ITestOutputHelper log)
{
    /// <summary>A record like the glasses send.</summary>
    private static byte[] Record(long nanos, Vec gyro, Vec accel, byte type = 11)
    {
        var r = new byte[RecordSplitter.Size];
        RecordSplitter.Header.CopyTo(r, 0);
        BitConverter.TryWriteBytes(r.AsSpan(14), nanos);
        r[30] = type;
        var at = 34;
        foreach (var v in new[] { gyro.X, gyro.Y, gyro.Z, accel.X, accel.Y, accel.Z })
        {
            BitConverter.TryWriteBytes(r.AsSpan(at), (float)v);
            at += 4;
        }
        return r;
    }

    /// <summary>Where the middle of a screen straight ahead appears, in pixels right and down from the view's middle.</summary>
    private static (double X, double Y) Shift(Quat head, Anchor anchor)
    {
        var c = Placement.Outline(head, anchor, 0, 0, 1, 0, 0, 1.6, 1920, 1200);
        return (c.Average(p => p.X / p.W) * 960, -c.Average(p => p.Y / p.W) * 600);
    }

    /// <summary>Turns at the given rad/s for one second.</summary>
    private static (Quat Head, Anchor Anchor) Turn(Vec rate)
    {
        var t = new HeadTracker();
        var pose = t.Update(new(0, default, new(0, -9.75, 0)));
        var anchor = Anchor.Facing(pose.Orientation);
        for (var ms = 1; ms <= 1000; ms++)
        {
            var up = pose.Orientation.Inverse().Rotate(new(0, -1, 0));
            pose = t.Update(new(ms * 1_000_000L, rate, up * 9.75));
        }
        return (pose.Orientation, anchor);
    }

    [Theory]
    [InlineData(0, 0.2, -470, 0)] // right: the picture goes left
    [InlineData(0.2, 0, 0, 470)]  // up: the picture goes down
    public void PictureMovesAgainstTheHead(double x, double y, double right, double down)
    {
        var (head, anchor) = Turn(new(x, y, 0));
        var s = Shift(head, anchor);
        Assert.Equal(right, s.X, 10.0);
        Assert.Equal(down, s.Y, 10.0);
    }

    [Theory]
    [InlineData(1.6, 1, 1)]
    [InlineData(16 / 9.0, 1, 0.9)]
    [InlineData(0.8, 0.5, 1)]
    public void ScreenAtSize100JustFits(double aspect, double right, double top)
    {
        var c = Placement.Outline(Quat.Identity, default, 0, 0, 100, 0, 0, aspect, 1920, 1200);
        Assert.Equal(right, c[^2].X / c[^2].W, 1e-5);
        Assert.Equal(top, c[^2].Y / c[^2].W, 1e-5);
    }

    [Fact]
    public void RecentringPutsTheScreenInTheMiddleAndLevel()
    {
        var head = Placement.Direction(2, 0.4);
        var s = Shift(head, Anchor.Facing(head));
        Assert.Equal(0, s.X, 0.01);
        Assert.Equal(0, s.Y, 0.01);
        // With the head tilted sideways, the anchor stays level.
        var tilted = Anchor.Facing(head * Quat.About(0, 0, 1, 0.5));
        Assert.Equal(2, tilted.Yaw, 1e-9);
        Assert.Equal(0.4, tilted.Pitch, 1e-9);
    }

    [Fact]
    public void ScreenBehindTheHeadIsCutOff() =>
        Assert.All(Placement.Outline(Placement.Direction(Math.PI, 0), default, 0, 0, 100, 50, 0, 1.6, 1920, 1200), c => Assert.True(c.Z < 0));

    [Fact]
    public void MiddleCurveKeepsEveryPartEquallyFar()
    {
        // X and W are the sideways and forward distances; X is scaled by half the view's width.
        var flat = Placement.Outline(Quat.Identity, default, 0, 0, 200, 0, 0, 1.6, 1920, 1200);
        var half = flat[^1].X / 2; // the same scale: a size 200 screen is twice the view
        var viewX = Math.Tan(26 * Math.PI / 180) * 1.6 / Math.Sqrt(1.6 * 1.6 + 1);
        Assert.Equal(1, half, 1e-5);
        var curved = Placement.Outline(Quat.Identity, default, 0, 0, 200, 50, 0, 1.6, 1920, 1200);
        Assert.All(curved, p => Assert.Equal(1, Math.Sqrt(Math.Pow(p.X * viewX, 2) + p.W * p.W), 1e-5));
        Assert.Equal(2 * viewX, Math.Atan2(curved[^1].X * viewX, curved[^1].W), 1e-5); // the width is kept along the curve
    }

    [Theory]
    [InlineData(20)]
    [InlineData(-20)]
    public void TiltMovesTheTopAndBottomEdgesOppositeWays(int tilt)
    {
        var p = Placement.Outline(Quat.Identity, default, 0, 0, 100, 0, tilt, 1.6, 1920, 1200);
        Assert.Equal(Math.Sign(tilt), Math.Sign(1 - p[0].W)); // above 0 the top is closer
        Assert.Equal(2, p[0].W + p[1].W, 1e-5); // the middle stays at a distance of one
    }

    [Theory]
    [InlineData(0)]
    [InlineData(ScreenState.MaxTilt)]
    [InlineData(-ScreenState.MaxTilt)]
    public void LargestTightestCurveStaysInFront(int tilt) =>
        Assert.All(Placement.Outline(Quat.Identity, default, 0, 0, ScreenState.MaxSize, 100, tilt, 1.6, 1920, 1200), p => Assert.True(p.Z > 0));

    [Fact]
    public void LookedAtScreenIsTheNearest()
    {
        var head = Placement.Direction(48 * Math.PI / 180, 0);
        Assert.Equal(0, Placement.AngleTo(head, default, 48, 0), 1e-4);
        Assert.Equal(48, Placement.AngleTo(head, default, 0, 0), 1e-4);
    }

    [Theory]
    [InlineData(1)]
    [InlineData(133)]
    [InlineData(135)]
    [InlineData(1000)]
    public void SplitterFindsRecordsInAnyChunks(int chunk)
    {
        var times = new List<long>();
        var s = new RecordSplitter(r => times.Add(MotionSample.Parse(r)!.Value.Nanos));
        byte[] data = [.. Record(1, default, default)[50..], 0x28, 0x28, 0x36, .. Record(2, default, default), .. Record(3, default, default)];
        foreach (var c in data.Chunk(chunk)) s.Feed(c);
        Assert.Equal([2, 3], times);
        Assert.Equal(87, s.SkippedBytes);
    }

    [Fact]
    public void OtherRecordTypesAreIgnored() => Assert.Null(MotionSample.Parse(Record(1, default, default, 4)));

    [Fact]
    public async Task ReaderTracksAndReconnects()
    {
        using var server = new TcpListener(IPAddress.Loopback, 0);
        server.Start();
        using var reader = new MotionReader((IPEndPoint)server.LocalEndpoint);
        for (var round = 0; round < 2; round++)
        {
            using (var client = await server.AcceptTcpClientAsync().WaitAsync(TimeSpan.FromSeconds(10)))
            {
                for (var i = 0; i < 100; i++) client.GetStream().Write(Record(i * 1_000_000L, new(0, 1, 0), new(0, -9.75, 0)));
                await Until(() => reader.Pose != null && Anchor.Facing(reader.Pose.Orientation).Yaw > 0.098);
            }
            await Until(() => reader.Pose == null);
        }
    }

    private static async Task Until(Func<bool> done)
    {
        for (var i = 0; i < 500 && !done(); i++) await Task.Delay(10);
        Assert.True(done());
    }

    /// <summary>Replays the guided recording made with the Android app, if this PC has one.</summary>
    [Fact]
    public void RealRecordingMovesAsInstructed()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir != null && !Directory.Exists(Path.Combine(dir.FullName, "Android"))) dir = dir.Parent;
        var folder = dir == null ? "" : Path.Combine(dir.FullName, "Android", "recordings");
        var csv = Directory.Exists(folder) ? Directory.GetFiles(folder, "*.csv").Max() : null;
        if (csv == null) { log.WriteLine("NO RECORDING, NOTHING CHECKED"); return; }
        var tracker = new HeadTracker();
        var poses = new List<(int At, Quat Head)>();
        var at = 0;
        new RecordSplitter(r =>
        {
            if (MotionSample.Parse(r) is { } s) poses.Add((at, tracker.Update(s).Orientation));
            at += RecordSplitter.Size;
        }).Feed(File.ReadAllBytes(Path.ChangeExtension(csv, "bin")));
        var peaks = File.ReadLines(csv).Skip(1).Select(l => l.Split(',')).ToDictionary(l => l[0], l =>
        {
            var part = poses.Where(p => p.At >= int.Parse(l[1]) && p.At < int.Parse(l[2])).Select(p => p.Head).ToList();
            var shifts = part.Select(h => Shift(h, Anchor.Facing(part[0]))).ToList();
            var peak = (X: shifts.MaxBy(s => Math.Abs(s.X)).X, Y: shifts.MaxBy(s => Math.Abs(s.Y)).Y);
            log.WriteLine($"{l[0]}: {peak}");
            return peak;
        });
        Assert.True(peaks["turn_left"].X > 800);
        Assert.True(peaks["turn_right"].X < -800);
        Assert.True(peaks["look_up"].Y > 800);
        Assert.True(peaks["look_down"].Y < -800);
        Assert.True(Math.Abs(peaks["still_end"].X) < 60);
    }
}

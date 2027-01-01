using System.Buffers.Binary;

namespace VirtualScreen;

public readonly record struct Vec(double X, double Y, double Z)
{
    public static Vec operator +(Vec a, Vec b) => new(a.X + b.X, a.Y + b.Y, a.Z + b.Z);
    public static Vec operator -(Vec a, Vec b) => new(a.X - b.X, a.Y - b.Y, a.Z - b.Z);
    public static Vec operator *(Vec a, double k) => new(a.X * k, a.Y * k, a.Z * k);
    public Vec Cross(Vec o) => new(Y * o.Z - Z * o.Y, Z * o.X - X * o.Z, X * o.Y - Y * o.X);
    public double Dot(Vec o) => X * o.X + Y * o.Y + Z * o.Z;
    public double Length => Math.Sqrt(Dot(this));
}

public readonly record struct Quat(double W, double X, double Y, double Z)
{
    public static readonly Quat Identity = new(1, 0, 0, 0);

    public static Quat operator *(Quat a, Quat b) => new(
        a.W * b.W - a.X * b.X - a.Y * b.Y - a.Z * b.Z,
        a.W * b.X + a.X * b.W + a.Y * b.Z - a.Z * b.Y,
        a.W * b.Y - a.X * b.Z + a.Y * b.W + a.Z * b.X,
        a.W * b.Z + a.X * b.Y - a.Y * b.X + a.Z * b.W);

    public Quat Inverse() => new(W, -X, -Y, -Z);

    public Quat Normalized()
    {
        var n = Math.Sqrt(W * W + X * X + Y * Y + Z * Z);
        return new(W / n, X / n, Y / n, Z / n);
    }

    public Vec Rotate(Vec v)
    {
        var u = new Vec(X, Y, Z);
        var t = u.Cross(v) * 2;
        return v + t * W + u.Cross(t);
    }

    public static Quat About(double x, double y, double z, double angle)
    {
        var s = Math.Sin(angle / 2);
        return new(Math.Cos(angle / 2), x * s, y * s, z * s);
    }

    /// <summary>A small rotation, given as an axis scaled by its angle in radians.</summary>
    public static Quat Small(Vec r) => new Quat(1, r.X / 2, r.Y / 2, r.Z / 2).Normalized();

    public static Quat Between(Vec a, Vec b)
    {
        // For exactly opposite vectors any perpendicular axis will do.
        if (a.Dot(b) < -0.999999) return new(0, 0, 0, 1);
        var c = a.Cross(b);
        return new Quat(1 + a.Dot(b), c.X, c.Y, c.Z).Normalized();
    }
}

/// <summary>
/// One motion sample. Axes: x right, y down, z forward. Rotation is in rad/s and acceleration in m/s².
/// </summary>
public readonly record struct MotionSample(long Nanos, Vec Gyro, Vec Accel)
{
    private const byte MotionType = 11;

    /// <summary>Returns null for the other record type (magnetometer).</summary>
    public static MotionSample? Parse(ReadOnlySpan<byte> record)
    {
        if (record[30] != MotionType) return null;
        return new(BinaryPrimitives.ReadInt64LittleEndian(record[14..]), ReadVec(record[34..]), ReadVec(record[46..]));
    }

    private static Vec ReadVec(ReadOnlySpan<byte> b) => new(
        BinaryPrimitives.ReadSingleLittleEndian(b),
        BinaryPrimitives.ReadSingleLittleEndian(b[4..]),
        BinaryPrimitives.ReadSingleLittleEndian(b[8..]));
}

/// <summary>Where the head points (glasses to world) and how fast it is turning.</summary>
public sealed record Pose(Quat Orientation, Vec Rate)
{
    /// <summary>Looks slightly ahead to hide the delay before a frame is visible.</summary>
    public Quat Predict(double seconds) => Orientation * Quat.Small(Rate * seconds);
}

/// <summary>
/// Combines rotation speed with gravity. Gravity stops tilt from drifting; left/right can still drift slowly.
/// The same method and constants as HeadTracking.kt in the Android app.
/// </summary>
public sealed class HeadTracker
{
    private const double Gravity = 9.75;
    private static readonly Vec WorldUp = new(0, -1, 0);

    private Quat? _q;
    private long _lastNanos;
    private Vec _bias;
    private Vec _sum;
    private double _sumSquares;
    private int _count;

    public Pose Update(MotionSample s)
    {
        var up = s.Accel * (1 / Math.Max(s.Accel.Length, 1e-6));
        if (_q == null) _lastNanos = s.Nanos;
        var previous = _q ?? Quat.Between(up, WorldUp);
        var dt = Math.Clamp((s.Nanos - _lastNanos) * 1e-9, 0, 0.05);
        _lastNanos = s.Nanos;
        LearnBias(s.Gyro);
        var rate = s.Gyro - _bias;
        var expectedUp = previous.Inverse().Rotate(WorldUp);
        // Only trust gravity while the head is not accelerating.
        var gain = Math.Abs(s.Accel.Length - Gravity) < 1 ? 0.5 : 0;
        var next = (previous * Quat.Small((rate + up.Cross(expectedUp) * gain) * dt)).Normalized();
        _q = next;
        return new(next, rate);
    }

    /// <summary>While the head is still, whatever the sensor reports is its own error.</summary>
    private void LearnBias(Vec gyro)
    {
        _sum += gyro;
        _sumSquares += gyro.Dot(gyro);
        if (++_count < 500) return;
        var mean = _sum * (1.0 / _count);
        var variance = _sumSquares / _count - mean.Dot(mean);
        if (variance < 0.0012 && mean.Length < 0.03) _bias += (mean - _bias) * 0.2;
        _sum = default;
        _sumSquares = 0;
        _count = 0;
    }
}

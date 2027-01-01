using System.Numerics;

namespace VirtualScreen;

/// <summary>Where "straight ahead" is, in radians. It has no sideways tilt, so screens always hang level.</summary>
public readonly record struct Anchor(double Yaw, double Pitch)
{
    public static Anchor Facing(Quat head)
    {
        var f = head.Rotate(new Vec(0, 0, 1));
        return new(Math.Atan2(f.X, f.Z), Math.Asin(Math.Clamp(-f.Y, -1, 1)));
    }
}

public static class Placement
{
    public const double DiagonalFovDegrees = 52;
    /// <summary>A curved screen is drawn as this many flat strips.</summary>
    public const int Strips = 32;
    private const double Degree = Math.PI / 180;

    /// <summary>A direction in the room; right and up are positive.</summary>
    public static Quat Direction(double yaw, double pitch) => Quat.About(0, 1, 0, yaw) * Quat.About(1, 0, 0, pitch);

    private static Quat Direction(Anchor anchor, int yaw, int pitch) =>
        Direction(anchor.Yaw + yaw * Degree, anchor.Pitch + pitch * Degree);

    /// <summary>
    /// The outline of a screen in Direct3D clip space: pairs of top and bottom points, from left to right. The screen
    /// faces the user from the given direction in degrees. At size 100 it just fits in the view when flat.
    /// Curve 0 is flat, at 50 every part is equally far from the user, and at 100 it bends twice as tightly.
    /// Tilt is in degrees around the middle of the screen: above 0 the top edge comes closer and the bottom moves away.
    /// </summary>
    public static Vector4[] Outline(Quat head, Anchor anchor, int yaw, int pitch, int size, int curve, int tilt, double aspect, int displayW, int displayH)
    {
        var focal = Math.Sqrt((double)displayW * displayW + (double)displayH * displayH) / 2 / Math.Tan(DiagonalFovDegrees / 2 * Degree);
        // Half the view at a distance of one.
        var viewX = displayW / 2.0 / focal;
        var viewY = displayH / 2.0 / focal;
        var halfH = Math.Min(viewY, viewX / aspect) * size / 100;
        var halfW = halfH * aspect;
        var r = head.Inverse() * Direction(anchor, yaw, pitch);
        var bend = curve / 50.0; // one divided by the radius
        var (sin, cos) = Math.SinCos(tilt * Degree);
        Vector4 At(double x, double y)
        {
            // The width is measured along the curve, so bending does not stretch the picture.
            var along = x * halfW;
            var (right, down) = (bend == 0 ? along : Math.Sin(along * bend) / bend, y * halfH);
            var back = bend == 0 ? 0 : (Math.Cos(along * bend) - 1) / bend; // from the middle of the screen
            var p = r.Rotate(new Vec(right, down * cos - back * sin, 1 + back * cos + down * sin));
            // Depth is only used to cut off what is beside or behind the head.
            return new((float)(p.X / viewX), (float)(-p.Y / viewY), (float)(p.Z - 0.05), (float)p.Z);
        }
        var points = new Vector4[2 * (Strips + 1)];
        for (var i = 0; i <= Strips; i++)
        {
            var x = 2.0 * i / Strips - 1;
            points[2 * i] = At(x, -1);
            points[2 * i + 1] = At(x, 1);
        }
        return points;
    }

    /// <summary>The angle in degrees between where the head points and a screen's middle.</summary>
    public static double AngleTo(Quat head, Anchor anchor, int yaw, int pitch)
    {
        var ahead = new Vec(0, 0, 1);
        return Math.Acos(Math.Clamp(head.Rotate(ahead).Dot(Direction(anchor, yaw, pitch).Rotate(ahead)), -1, 1)) / Degree;
    }
}

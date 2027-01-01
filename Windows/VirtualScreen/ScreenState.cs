using System.Text.Json;
using System.Text.Json.Serialization;

namespace VirtualScreen;

public enum SourceKind { Monitor, Window }

/// <summary>What a virtual screen shows and where it is. Angles are degrees from straight ahead: right and up are positive.</summary>
public sealed class ScreenState
{
    public const int MaxYaw = 120, MaxPitch = 60, MaxTilt = 45, MinSize = 25, MaxSize = 200;

    /// <summary>Middle, right, left, then the same above. A full-size screen is 45 degrees wide, so these sit side by side.</summary>
    public static readonly (int Yaw, int Pitch)[] Slots = [(0, 0), (48, 0), (-48, 0), (0, 32), (48, 32), (-48, 32)];

    public SourceKind Kind { get; set; }
    /// <summary>The monitor's device name, or the name of the program that owns the window.</summary>
    public string Source { get; set; } = "";
    public string Title { get; set; } = "";
    public int Yaw { get; set; }
    public int Pitch { get; set; }
    // The default size, curve and tilt were chosen by eye on the glasses.
    public int Size { get; set; } = 101;
    /// <summary>0..100, from flat to tightly curved.</summary>
    public int Curve { get; set; } = 51;
    /// <summary>Degrees; above 0 the top edge is closer than the bottom.</summary>
    public int Tilt { get; set; } = 8;

    /// <summary>The monitor or window handle; zero while it cannot be found.</summary>
    [JsonIgnore] public nint Handle { get; set; }
    /// <summary>Why it cannot be shown, if so.</summary>
    [JsonIgnore] public string? Problem { get; set; }

    public static (int Yaw, int Pitch) FreeSlot(IEnumerable<ScreenState> screens) =>
        Slots.FirstOrDefault(s => screens.All(o => Math.Abs(o.Yaw - s.Yaw) > 20 || Math.Abs(o.Pitch - s.Pitch) > 15));

    private void Limit()
    {
        Yaw = Math.Clamp(Yaw, -MaxYaw, MaxYaw);
        Pitch = Math.Clamp(Pitch, -MaxPitch, MaxPitch);
        Size = Math.Clamp(Size, MinSize, MaxSize);
        Curve = Math.Clamp(Curve, 0, 100);
        Tilt = Math.Clamp(Tilt, -MaxTilt, MaxTilt);
    }

    public static string Save(IEnumerable<ScreenState> screens) => JsonSerializer.Serialize(screens);

    public static List<ScreenState> Load(string? json)
    {
        try
        {
            var all = (JsonSerializer.Deserialize<List<ScreenState?>>(json ?? "[]") ?? [])
                .OfType<ScreenState>().Take(Slots.Length).ToList();
            all.ForEach(s => s.Limit());
            return all;
        }
        catch (JsonException) { return []; }
    }
}

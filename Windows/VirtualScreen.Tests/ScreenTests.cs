using System.Drawing;
using Xunit;

namespace VirtualScreen.Tests;

public class ScreenTests
{
    [Fact]
    public void ScreensSurviveSavingAndBadValuesAreLimited()
    {
        var saved = ScreenState.Save([new() { Kind = SourceKind.Window, Source = "notepad", Title = "Żółw", Yaw = 48, Pitch = 500, Size = 1, Curve = 101, Tilt = -90 }]);
        var s = Assert.Single(ScreenState.Load(saved));
        Assert.Equal((SourceKind.Window, "notepad", "Żółw", 48, 60, 25, 100, -45), (s.Kind, s.Source, s.Title, s.Yaw, s.Pitch, s.Size, s.Curve, s.Tilt));
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("[null]")]
    [InlineData("{broken")]
    public void DamagedSettingsGiveNoScreens(string? json) => Assert.Empty(ScreenState.Load(json));

    [Fact]
    public void NewScreensTakeFreePlaces()
    {
        var all = new List<ScreenState>();
        foreach (var slot in ScreenState.Slots)
        {
            Assert.Equal(slot, ScreenState.FreeSlot(all));
            all.Add(new() { Yaw = slot.Yaw, Pitch = slot.Pitch });
        }
    }

    [Fact]
    public void GlassesAreFoundByNameOrAsTheOnlyOtherDisplay()
    {
        DisplayInfo D(string name, bool primary) => new(name, name, default, primary, 0);
        Assert.Equal("XREAL 1S", Desktop.GuessGlasses([D("Main", true), D("TV", false), D("XREAL 1S", false)])?.Name);
        Assert.Equal("TV", Desktop.GuessGlasses([D("Main", true), D("TV", false)])?.Name);
        Assert.Null(Desktop.GuessGlasses([D("Main", true), D("TV", false), D("Side", false)]));
        Assert.Null(Desktop.GuessGlasses([D("Main", true)]));
    }

    [Fact]
    public void MouseGoesBackToTheNearestDisplay() =>
        Assert.Equal(new Point(1919, 500), Desktop.NearestPoint(new(2500, 500), [new(0, 0, 1920, 1080), new(-1920, 0, 1920, 1080)]));
}

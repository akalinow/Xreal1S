namespace VirtualScreen;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        using var single = new Mutex(true, "VirtualScreenForXreal", out var isFirst);
        ApplicationConfiguration.Initialize();
        if (!isFirst)
        {
            MessageBox.Show("Virtual Screen is already running.", "Virtual Screen");
            return;
        }
        Application.Run(new MainForm());
    }
}

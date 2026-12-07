namespace NetPulse;

internal static class Program
{
    private static Mutex? _singleInstanceMutex;

    [STAThread]
    private static void Main(string[] args)
    {
        _singleInstanceMutex = new Mutex(true, @"Global\NetPulse_Windows_SingleInstance", out bool createdNew);
        if (!createdNew)
        {
            MessageBox.Show("NetPulse is already running in the Windows System Tray.", "NetPulse", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }

        ApplicationConfiguration.Initialize();
        bool minimized = args.Any(a => a.Equals("--minimized", StringComparison.OrdinalIgnoreCase));
        Application.Run(new MainForm(minimized));
    }
}

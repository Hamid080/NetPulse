namespace NetPulse;

internal static class Program
{
    internal const string ShowEventName = @"Local\NetPulse_Windows_ShowEvent";
    private static Mutex? _singleInstanceMutex;

    [STAThread]
    private static void Main(string[] args)
    {
        _singleInstanceMutex = new Mutex(true, @"Global\NetPulse_Windows_SingleInstance", out bool createdNew);
        if (!createdNew)
        {
            try
            {
                using var ev = EventWaitHandle.OpenExisting(ShowEventName);
                ev.Set();
                return;
            }
            catch
            {
                MessageBox.Show("NetPulse is already running in the Windows System Tray.", "NetPulse", MessageBoxButtons.OK, MessageBoxIcon.Information);
                return;
            }
        }

        using var showEvent = new EventWaitHandle(false, EventResetMode.AutoReset, ShowEventName);
        ApplicationConfiguration.Initialize();
        bool minimized = args.Any(a => a.Equals("--minimized", StringComparison.OrdinalIgnoreCase));
        Application.Run(new MainForm(minimized, showEvent));
    }
}

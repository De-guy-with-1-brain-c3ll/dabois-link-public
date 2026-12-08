using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Windows.Forms;

internal static class WindowsBootstrap
{
    [STAThread]
    private static int Main(string[] args)
    {
        bool verify = args.Length >= 1 && args[0] == "/verify";
        try
        {
            var assembly = Assembly.GetExecutingAssembly();
            string key;
            using (var bundle = assembly.GetManifestResourceStream("DABOIS.Payload"))
            using (var sha = SHA256.Create())
                key = BitConverter.ToString(sha.ComputeHash(bundle)).Replace("-", "").Substring(0, 24);

            var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Dabois", "Setup");
            Directory.CreateDirectory(root);
            var installed = Path.Combine(root, key);
            var ready = Path.Combine(installed, "ready");
            using (var gate = new System.Threading.Mutex(false, "Local\\DaboisSetup-" + key))
            {
                try { gate.WaitOne(); }
                catch (System.Threading.AbandonedMutexException) { }
                try
                {
                    if (!File.Exists(ready))
                    {
                        Directory.CreateDirectory(installed);
                        using (var bundle = assembly.GetManifestResourceStream("DABOIS.Payload"))
                        using (var zip = new ZipArchive(bundle, ZipArchiveMode.Read))
                        {
                            foreach (var entry in zip.Entries)
                            {
                                var target = Path.GetFullPath(Path.Combine(installed, entry.FullName));
                                if (!target.StartsWith(installed + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
                                    throw new IOException("Invalid installer file path.");
                                if (entry.Name.Length == 0) Directory.CreateDirectory(target);
                                else
                                {
                                    Directory.CreateDirectory(Path.GetDirectoryName(target));
                                    entry.ExtractToFile(target, true);
                                }
                            }
                        }
                        File.WriteAllText(ready, key);
                    }
                }
                finally { gate.ReleaseMutex(); }
            }
#if HOST
            const string role = "quick-server";
#else
            const string role = "quick-play";
#endif
            var java = Path.Combine(installed, "runtime", "bin", verify ? "java.exe" : "javaw.exe");
            var start = new ProcessStartInfo(java, "--enable-native-access=ALL-UNNAMED -jar DABOIS-Setup.jar " + (verify ? "--verify" : role));
            start.WorkingDirectory = installed;
            start.UseShellExecute = false;
            start.CreateNoWindow = true;
            if (verify) start.RedirectStandardError = true;
            using (var process = Process.Start(start))
            {
                if (!verify) return 0;
                string diagnostics = process.StandardError.ReadToEnd();
                process.WaitForExit();
                if (args.Length == 2) File.WriteAllText(args[1], diagnostics);
                return process.ExitCode;
            }
        }
        catch (Exception error)
        {
            if (verify && args.Length == 2) File.WriteAllText(args[1], error.ToString());
            else if (!verify) MessageBox.Show(error.Message, "DABOIS Setup", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }
}

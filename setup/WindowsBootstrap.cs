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
            if (!Directory.Exists(installed))
            {
                var scratch = Path.Combine(root, Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(scratch);
                try
                {
                    using (var bundle = assembly.GetManifestResourceStream("DABOIS.Payload"))
                    using (var zip = new ZipArchive(bundle, ZipArchiveMode.Read))
                        zip.ExtractToDirectory(scratch);
                    try { Directory.Move(scratch, installed); }
                    catch (IOException) { if (!Directory.Exists(installed)) throw; }
                }
                finally { if (Directory.Exists(scratch)) Directory.Delete(scratch, true); }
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

using System.Security.Cryptography;
using System.Text;
namespace BranchMacro;

static class Program
{
    [STAThread]
    static int Main(string[] args)
    {
        ApplicationConfiguration.Initialize();
        Log.InstallCrashHandlers();
        if (args is ["--self-test", var report]) return Verification.Run(report);
        if (args is ["--check-local", var local]) return Verification.Local(local).GetAwaiter().GetResult();
        Application.Run(new Studio());
        return 0;
    }
}

static class KeysStore
{
    static readonly string Local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
    static readonly string Own = Path.Combine(Local, "BranchMacro", "api-key.bin");
    public static string Saved() => File.Exists(Own) ? Read(Own) : "";
    public static string FromMirror() => Read(Path.Combine(Local, "iPhoneMirror", "automation-key.bin"), "iPhoneMirror.Automation.v1"u8.ToArray());

    static string Read(string path, byte[]? entropy = null)
    {
        var bytes = ProtectedData.Unprotect(File.ReadAllBytes(path), entropy, DataProtectionScope.CurrentUser);
        try { return Encoding.UTF8.GetString(bytes).Trim(); }
        finally { CryptographicOperations.ZeroMemory(bytes); }
    }

    public static void Save(string key)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(Own)!);
        var bytes = Encoding.UTF8.GetBytes(key);
        var temp = Own + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllBytes(temp, ProtectedData.Protect(bytes, null, DataProtectionScope.CurrentUser));
            File.Move(temp, Own, true);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(bytes);
            File.Delete(temp);
        }
    }
}

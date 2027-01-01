using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Web.Script.Serialization;
using System.Windows.Forms;

[assembly: AssemblyTitle("Daggry Installer")]
[assembly: AssemblyProduct("Daggry")]
[assembly: AssemblyVersion("0.1.0.0")]

static class Installer
{
    const string Minecraft = "26.4.1";
    const string Id = "daggry-loader-" + Minecraft;
    static readonly string[] Profiles = { "launcher_profiles.json", "launcher_profiles_microsoft_store.json" };

    [STAThread]
    static int Main(string[] args)
    {
        if (args.Length == 2 && (args[0] == "--install" || args[0] == "--remove"))
        {
            try
            {
                if (args[0] == "--install") Install(args[1]);
                else Remove(args[1]);
                return 0;
            }
            catch (Exception error)
            {
                Console.Error.WriteLine(error.Message);
                return 1;
            }
        }
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        Application.Run(new Window());
        return 0;
    }

    public static string Folder()
    {
        return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), ".minecraft");
    }

    public static string Game(string minecraft)
    {
        return Path.Combine(minecraft, "daggry");
    }

    static List<string> Lists(string minecraft)
    {
        var found = Profiles.Select(p => Path.Combine(minecraft, p)).Where(File.Exists).ToList();
        if (found.Count == 0) throw new Exception("There's no Minecraft launcher data in this folder. Open the Minecraft launcher once first.");
        return found;
    }

    public static bool LauncherOpen()
    {
        return Process.GetProcessesByName("MinecraftLauncher").Length > 0;
    }

    public static void Install(string minecraft)
    {
        minecraft = Path.GetFullPath(minecraft);
        var lists = Lists(minecraft).ToDictionary(f => f, Read);

        string jar = Path.Combine(minecraft, "libraries", "daggry", "daggry-loader.jar");
        Directory.CreateDirectory(Path.GetDirectoryName(jar));
        using (var from = Assembly.GetExecutingAssembly().GetManifestResourceStream("daggry-loader.jar"))
        using (var to = File.Create(jar)) from.CopyTo(to);

        string now = DateTime.UtcNow.ToString("yyyy-MM-dd'T'HH:mm:ss.fff'Z'");
        var version = new Dictionary<string, object> {
            { "id", Id },
            { "inheritsFrom", Minecraft },
            { "type", "release" },
            { "time", now },
            { "releaseTime", now },
            { "mainClass", "net.minecraft.client.main.Main" },
            { "libraries", new object[0] },
            { "arguments", new Dictionary<string, object> {
                { "game", new object[0] },
                { "jvm", new object[] { "-javaagent:${library_directory}/daggry/daggry-loader.jar" } }
            } }
        };
        string folder = Path.Combine(minecraft, "versions", Id);
        Directory.CreateDirectory(folder);
        Write(Path.Combine(folder, Id + ".json"), version);

        Directory.CreateDirectory(Path.Combine(Game(minecraft), "mods"));

        foreach (var list in lists)
        {
            var profiles = (Dictionary<string, object>)list.Value["profiles"];
            object old;
            var profile = profiles.TryGetValue(Id, out old) ? (Dictionary<string, object>)old : new Dictionary<string, object> {
                { "created", now },
                { "icon", "Grass" },
                { "name", "Daggry" },
                { "type", "custom" },
                { "gameDir", Game(minecraft) }
            };
            profile["lastUsed"] = now;
            profile["lastVersionId"] = Id;
            profiles[Id] = profile;
            Save(list.Key, list.Value);
        }
    }

    public static void Remove(string minecraft)
    {
        minecraft = Path.GetFullPath(minecraft);
        foreach (string file in Lists(minecraft))
        {
            var list = Read(file);
            if (((Dictionary<string, object>)list["profiles"]).Remove(Id)) Save(file, list);
        }
        string version = Path.Combine(minecraft, "versions", Id);
        foreach (string file in new[] { Path.Combine(version, Id + ".json"), Path.Combine(version, Id + ".jar"), Path.Combine(minecraft, "libraries", "daggry", "daggry-loader.jar") })
            if (File.Exists(file)) File.Delete(file);
        foreach (string folder in new[] { version, Path.Combine(minecraft, "libraries", "daggry") })
            if (Directory.Exists(folder) && !Directory.EnumerateFileSystemEntries(folder).Any()) Directory.Delete(folder);
    }

    static JavaScriptSerializer Json()
    {
        return new JavaScriptSerializer { MaxJsonLength = int.MaxValue, RecursionLimit = 1000 };
    }

    static Dictionary<string, object> Read(string file)
    {
        try
        {
            var all = Json().Deserialize<Dictionary<string, object>>(File.ReadAllText(file, Encoding.UTF8));
            if (all["profiles"] is Dictionary<string, object>) return all;
        }
        catch (Exception) { }
        throw new Exception("Can't read " + Path.GetFileName(file) + ". Nothing was changed.");
    }

    static void Save(string file, Dictionary<string, object> all)
    {
        string backup = file + ".before-daggry";
        if (!File.Exists(backup)) File.Copy(file, backup);
        Write(file + ".new", all);
        File.Replace(file + ".new", file, null);
    }

    static void Write(string file, object value)
    {
        var text = new StringBuilder();
        Print(value, text, "");
        File.WriteAllText(file, text.ToString(), new UTF8Encoding(false));
    }

    static void Print(object value, StringBuilder to, string indent)
    {
        var map = value as Dictionary<string, object>;
        var list = value as IEnumerable;
        if (map != null && map.Count > 0)
        {
            string next = indent + "  ", split = "{\n";
            foreach (var entry in map)
            {
                to.Append(split).Append(next).Append(Json().Serialize(entry.Key)).Append(" : ");
                Print(entry.Value, to, next);
                split = ",\n";
            }
            to.Append('\n').Append(indent).Append('}');
        }
        else if (map == null && list != null && !(value is string) && list.Cast<object>().Any())
        {
            string next = indent + "  ", split = "[\n";
            foreach (object entry in list)
            {
                to.Append(split).Append(next);
                Print(entry, to, next);
                split = ",\n";
            }
            to.Append('\n').Append(indent).Append(']');
        }
        else to.Append(Json().Serialize(value));
    }
}

class Window : Form
{
    readonly TextBox folder = new TextBox { Text = Installer.Folder(), AccessibleName = "Minecraft folder" };
    readonly Button browse = new Button { Text = "&Browse..." };
    readonly Button install = new Button { Text = "&Install" };
    readonly Button remove = new Button { Text = "&Remove" };

    public Window()
    {
        Text = "Daggry Installer";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        Font = SystemFonts.MessageBoxFont;
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(440, 134);

        var version = new Label { Text = "Minecraft 26.4.1", AutoSize = true, Location = new Point(12, 14) };
        var label = new Label { Text = "Minecraft &folder", AutoSize = true, Location = new Point(12, 42) };
        folder.SetBounds(12, 62, 326, 23);
        browse.SetBounds(346, 61, 82, 25);
        install.SetBounds(258, 98, 82, 25);
        remove.SetBounds(346, 98, 82, 25);
        Controls.AddRange(new Control[] { version, label, folder, browse, install, remove });
        AcceptButton = install;
        ActiveControl = install;

        browse.Click += delegate
        {
            using (var pick = new FolderBrowserDialog { SelectedPath = folder.Text })
                if (pick.ShowDialog(this) == DialogResult.OK) folder.Text = pick.SelectedPath;
        };
        install.Click += delegate
        {
            if (!Run(() => Installer.Install(folder.Text))) return;
            if (MessageBox.Show(this, "Installed. Pick Daggry in the Minecraft launcher.\n\nOpen the mods folder?", Text, MessageBoxButtons.YesNo, MessageBoxIcon.Information) == DialogResult.Yes)
                Process.Start("explorer.exe", "\"" + Path.Combine(Installer.Game(Path.GetFullPath(folder.Text)), "mods") + "\"");
        };
        remove.Click += delegate
        {
            if (Run(() => Installer.Remove(folder.Text))) MessageBox.Show(this, "Removed. Your worlds and mods are still in the daggry folder.", Text, MessageBoxButtons.OK, MessageBoxIcon.Information);
        };
    }

    bool Run(Action work)
    {
        while (Installer.LauncherOpen())
            if (MessageBox.Show(this, "Close the Minecraft launcher first.", Text, MessageBoxButtons.RetryCancel, MessageBoxIcon.Warning) != DialogResult.Retry) return false;
        try
        {
            work();
            return true;
        }
        catch (Exception error)
        {
            MessageBox.Show(this, error.Message, Text, MessageBoxButtons.OK, MessageBoxIcon.Error);
            return false;
        }
    }
}

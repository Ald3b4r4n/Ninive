using System;
using System.IO;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

class Online : Form {
    readonly WebView2 view = new WebView2 { Dock = DockStyle.Fill };
    readonly ToolStripLabel address = new ToolStripLabel();
    readonly string[] blocked;
    readonly bool comix;
    static bool IsComix(string host) {
        return host == "comix.li" || host.EndsWith(".comix.li", StringComparison.OrdinalIgnoreCase);
    }
    bool Block(string url, bool navigation = false, bool script = false) {
        Uri uri;
        if (!Uri.TryCreate(url, UriKind.Absolute, out uri)) return true;
        var host = uri.Host.TrimEnd('.');
        if (comix && !IsComix(host) && (navigation || (script && host != "challenges.cloudflare.com"))) return true;
        return Array.Exists(blocked, d => host == d || host.EndsWith("." + d, StringComparison.OrdinalIgnoreCase));
    }
    Online(string url, string[] domains) {
        blocked = domains;
        comix = IsComix(new Uri(url).Host);
        Text = "Nínive · Fontes online";
        Width = 1100; Height = 820;
        var bar = new ToolStrip();
        bar.Items.Add("Voltar", null, (s,e) => { if (view.CanGoBack) view.GoBack(); });
        bool nozomanu = url == "https://nozomanu-fushi.online/";
        string origin = new Uri(url).GetLeftPart(UriPartial.Authority) + "/";
        bar.Items.Add("Capítulos", null, async (s,e) => {
            var browser = view.CoreWebView2;
            if (nozomanu) browser.Navigate(url + "#Chapters_List");
            else if (!browser.Source.StartsWith(origin, StringComparison.Ordinal)) browser.Navigate(url);
            else try { await browser.ExecuteScriptAsync("window.niniveMenu?.()"); }
                 catch (InvalidOperationException) { }
        });
        bar.Items.Add("Recarregar", null, (s,e) => view.Reload());
        bar.Items.Add("Downloads", null, (s,e) => view.CoreWebView2.OpenDefaultDownloadDialog());
        bar.Items.Add(address);
        bar.Enabled = false;
        Controls.Add(view); Controls.Add(bar);
        Shown += async (s,e) => {
            try {
                var profile = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Ninive", "WebView");
                await view.EnsureCoreWebView2Async(await CoreWebView2Environment.CreateAsync(null, profile));
                var web = view.CoreWebView2;
                {
                    string script;
                    using (var stream = typeof(Online).Assembly.GetManifestResourceStream(nozomanu ? "nozomanu.js" : "online-reader.js"))
                    using (var input = new StreamReader(stream)) script = input.ReadToEnd();
                    bool first = true;
                    web.NavigationCompleted += async (_,a) => {
                        if (!a.IsSuccess || !web.Source.StartsWith(origin, StringComparison.Ordinal)) return;
                        var prefix = first ? "window.niniveAutoResume=true;" : "window.niniveAutoResume=false;";
                        first = false;
                        try { await web.ExecuteScriptAsync(prefix + script); }
                        catch (InvalidOperationException) { /* Closed during navigation. */ }
                    };
                }
                web.Settings.IsWebMessageEnabled = false;
                web.PermissionRequested += (_,a) => a.State = CoreWebView2PermissionState.Deny;
                web.NavigationStarting += (_,a) => a.Cancel = !a.Uri.StartsWith("https://") || Block(a.Uri, true);
                web.SourceChanged += (_,a) => address.Text = web.Source.Replace("&","&&");
                web.NewWindowRequested += (_,a) => {
                    a.Handled = true;
                    if (a.IsUserInitiated && a.Uri.StartsWith("https://") && !Block(a.Uri, true)) web.Navigate(a.Uri);
                };
                web.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All);
                web.WebResourceRequested += (_,a) => {
                    if (Block(a.Request.Uri, false, a.ResourceContext == CoreWebView2WebResourceContext.Script)) a.Response = web.Environment.CreateWebResourceResponse(null,403,"Blocked","");
                };
                web.DownloadStarting += async (_,a) => {
                    var deferral = a.GetDeferral();
                    try {
                    await System.Threading.Tasks.Task.Yield();
                    var op = a.DownloadOperation;
                    if (!System.Text.RegularExpressions.Regex.IsMatch(a.ResultFilePath, @"(?i)\.(pdf|epub|cbz|cbr|cb7|cbt|mobi|djvu)$")) {
                        a.Cancel = true; MessageBox.Show("Formato de download não suportado."); return;
                    }
                    if (MessageBox.Show("Baixar " + Path.GetFileName(a.ResultFilePath) + "?", Text, MessageBoxButtons.YesNo) != DialogResult.Yes) {
                        a.Cancel = true; return;
                    }
                    op.StateChanged += (sender,args) => {
                        if (op.State == CoreWebView2DownloadState.Completed) {
                            Console.WriteLine(Convert.ToBase64String(System.Text.Encoding.UTF8.GetBytes(op.ResultFilePath)));
                        }
                    };
                    } finally { deferral.Complete(); }
                };
                bar.Enabled = true;
                web.Navigate(url);
            } catch (Exception ex) { MessageBox.Show(ex.Message, Text); Close(); }
        };
    }
    [STAThread] static void Main(string[] args) {
        Application.EnableVisualStyles();
        Application.Run(new Online(args[0], args[1].Split(',')));
    }
}

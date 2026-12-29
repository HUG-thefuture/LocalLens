using System;
using System.IO;
using System.Windows.Forms;
using System.Threading;
using System.Runtime.InteropServices;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

class LocalLens : Form {
    const string Origin = "https://locallens.invalid/";
    readonly WebView2 view = new WebView2();
    [DllImport("user32.dll")] static extern bool SetProcessDPIAware();

    [STAThread] static void Main(){
        SetProcessDPIAware();
        bool first;
        using(var mutex = new Mutex(true, "Local\\LocalLens.0.1"
#if SMOKE
           + ".Test"
#endif
           , out first)){
            if (!first){ MessageBox.Show("见图已打开，请从任务栏切换到见图。");return; }
            Application.EnableVisualStyles();
            Application.Run(new LocalLens());
        }
    }
    LocalLens(){
        Text="见图  ·  LocalLens";
        Icon=System.Drawing.Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        MinimumSize=new System.Drawing.Size(520,540);
        StartPosition=FormStartPosition.CenterScreen;
        Width=Math.Min(Screen.PrimaryScreen.WorkingArea.Width,1180);
        Height=Math.Min(Screen.PrimaryScreen.WorkingArea.Height,890);
        view.Dock=DockStyle.Fill;
        view.AllowExternalDrop=true;
        Controls.Add(view);
        Shown+=Open;
    }
    async void Open(object sender,EventArgs args){
        try {
            var root=AppDomain.CurrentDomain.BaseDirectory;
            var site=Path.Combine(root,"web");
            var profile=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"LocalLens","Profile");
#if SMOKE
            profile=Path.Combine(root,"test-profile");site=Path.Combine(root,"test-web");
            Opacity=0;
#endif
            var env=await CoreWebView2Environment.CreateAsync(null,profile);
            await view.EnsureCoreWebView2Async(env);
            var core=view.CoreWebView2;
            core.Settings.IsPasswordAutosaveEnabled=false;
            core.Settings.IsGeneralAutofillEnabled=false;
            core.Settings.AreDefaultContextMenusEnabled=false;
            core.Settings.IsStatusBarEnabled=false;
            core.Settings.AreDevToolsEnabled=false;
            core.Settings.IsWebMessageEnabled=false;
            core.Settings.AreHostObjectsAllowed=false;
            core.SetVirtualHostNameToFolderMapping("locallens.invalid",site,CoreWebView2HostResourceAccessKind.Deny);
            core.NavigationStarting+=(s,e)=>{ if(!e.Uri.StartsWith(Origin,StringComparison.Ordinal)) e.Cancel=true; };
            core.NewWindowRequested+=(s,e)=>e.Handled=true;
            core.DownloadStarting+=(s,e)=>e.Cancel=true;
            core.AddWebResourceRequestedFilter("*",CoreWebView2WebResourceContext.All);
            core.WebResourceRequested+=(s,e)=>{
                var uri=e.Request.Uri;
                if(!uri.StartsWith(Origin,StringComparison.Ordinal) && !uri.StartsWith("blob:"+Origin,StringComparison.Ordinal) && !uri.StartsWith("data:",StringComparison.Ordinal))
                    e.Response=env.CreateWebResourceResponse(null,403,"Offline","");
            };
#if SMOKE
            core.Settings.IsWebMessageEnabled=true;
            core.WebMessageReceived+=async (s,e)=>{
                var msg=e.TryGetWebMessageAsString();
                if(msg=="EMPTY" || msg=="RESULT"){
                    using(var png=File.Create(Path.Combine(root,msg+".png"))){
                        await core.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png,png);
                    }
                    return;
                }
                File.AppendAllText(Path.Combine(root,"smoke.log"),msg+Environment.NewLine);
                if(msg.StartsWith("PASS")||msg.StartsWith("FAIL"))Close();
            };
            core.Navigate(Origin+"test.html");
#else
            core.Navigate(Origin+"index.html");
#endif
        } catch(Exception e) {
#if SMOKE
            File.WriteAllText(Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"smoke.log"),"FAIL "+e.Message);
#else
            MessageBox.Show("启动失败，请确认电脑已安装 Microsoft Edge WebView2 运行时。\n"+e.Message,"见图");
#endif
            Close();
        }
    }
}

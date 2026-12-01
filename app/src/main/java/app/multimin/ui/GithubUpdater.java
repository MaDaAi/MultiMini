package app.multimin.ui;

import javax.swing.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import java.io.*;

/** Public checks are optional; private builds accept verified user-downloaded updates. */
public final class GithubUpdater {
    private static boolean busy;
    record Prepared(Path file, String hash, String version) {}
    static void checkOnLaunch(JFrame owner,Runnable save,Runnable exit){if(Boolean.getBoolean("multimin.publicUpdates"))check(owner,save,exit,true);}
    static void show(JFrame owner,Runnable save,Runnable exit){check(owner,save,exit,false);}
    private static void check(JFrame owner, Runnable save, Runnable exit, boolean startup) {
        if (app.multimin.backend.PlatformSupport.isPortable()) { portableCheck(owner, startup, save, exit); return; }
        if (busy && startup)return;
        if (busy) { message(owner,"An update operation is already in progress."); return; }
        Path install;
        try {
            Path jar=Path.of(GithubUpdater.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            install=jar.getParent().getParent();
            if(!Files.isRegularFile(install.resolve("MultiMini.exe")))throw new IOException();
        } catch(Exception error) { if(!startup)message(owner,"Installable updates work in the Windows EXE build. Download the installer from GitHub Releases.");return; }
        if(!Boolean.getBoolean("multimin.publicUpdates")){manual(owner,install,save,exit);return;}
        busy=true;
        new SwingWorker<String[],Void>() {
            Path script;
            protected String[] doInBackground()throws Exception{script=extractScript();return runScript(script,"-CurrentVersion",current(),"-Details");}
            protected void done(){try{String[] result=get();if(startup&&(!owner.isShowing()||!owner.isDisplayable())){busy=false;return;}if(result.length>0&&result[0].equals("PRIVATE")){busy=false;if(!startup)manual(owner,install,save,exit);return;}if(result.length==0||result[0].equals("NONE")){busy=false;if(!startup)message(owner,"Congrats, you are on the latest available version");return;}String notes=result.length>1?new String(Base64.getDecoder().decode(result[1]),StandardCharsets.UTF_8):"";Palette palette=owner instanceof MainWindow main?main.uiPalette():new Palette();if(!UpdateDialog.offer(owner,palette,current(),result[0],notes)){busy=false;return;}download(owner,script,install,save,exit,result[0]);}catch(Exception error){busy=false;if(!startup)message(owner,"Update check failed: "+cause(error));}}
        }.execute();
    }
    private static String current(){return System.getProperty("jpackage.app-version","0.03");}

    /**
     * Linux and macOS share the Windows release stream (same GitHub releases and
     * notes). Flatpak installs update through the Flatpak portal from the signed
     * MultiMini repository; macOS downloads the .dmg, verifies its SHA-256 and
     * replaces the app after exit. Drafts and prereleases are never "latest".
     */
    static final String RELEASES_API="https://api.github.com/repos/MaDaAi/MultiMini/releases/latest";
    static String platformAssetPattern(){
        // Windows installs update through updater.ps1; this pattern is used there only by --check-updates.
        if(app.multimin.backend.PlatformSupport.isWindows())return "MultiMini-([0-9]+(?:\\.[0-9]+){0,3})-Windows-x64\\.zip";
        return app.multimin.backend.PlatformSupport.isMac()
            ? "MultiMini-([0-9]+(?:\\.[0-9]+){0,3})-macOS-[A-Za-z0-9_]+\\.dmg"
            : "MultiMini-([0-9]+(?:\\.[0-9]+){0,3})-Linux-x86_64\\.flatpak";
    }
    record PortableRelease(String version,String notes,String page,String assetName,String assetUrl,String sumUrl){
        PortableRelease(String version,String notes,String page){this(version,notes,page,"","","");}
    }
    static final String DOWNLOAD_PREFIX="https://github.com/MaDaAi/MultiMini/releases/download/";
    /** Parse GitHub's latest-release JSON; null when it has no asset for this OS. */
    static PortableRelease parseLatest(String json,String assetPattern){
        var asset=Pattern.compile("\"name\"\\s*:\\s*\""+assetPattern+"\"").matcher(json);
        if(!asset.find())return null;
        var page=Pattern.compile("\"html_url\"\\s*:\\s*\"(https://github\\.com/MaDaAi/MultiMini/releases/tag/[^\"]+)\"").matcher(json);
        String name=asset.group().substring(asset.group().indexOf("MultiMini-"),asset.group().length()-1);
        return new PortableRelease(asset.group(1),unescapeJson(jsonString(json,"body")),page.find()?page.group(1):"https://github.com/MaDaAi/MultiMini/releases",
            name,downloadUrl(json,name),downloadUrl(json,name+".sha256"));
    }
    /** Only accept download URLs on this repository's release host for the exact asset name. */
    private static String downloadUrl(String json,String name){
        var url=Pattern.compile("\"browser_download_url\"\\s*:\\s*\"("+Pattern.quote(DOWNLOAD_PREFIX)+"[^\"/]+/"+Pattern.quote(name)+")\"").matcher(json);
        return url.find()?url.group(1):"";
    }
    /**
     * The raw (still escaped) value of the first string field `key`, or "".
     * Scanned by hand: a regex over long release notes overflowed the stack,
     * which surfaced as "Update check failed: null".
     */
    static String jsonString(String json,String key){
        var start=Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"").matcher(json);
        if(!start.find())return "";
        int from=start.end();
        for(int i=from;i<json.length();i++){
            char c=json.charAt(i);
            if(c=='\\'){i++;continue;}
            if(c=='"')return json.substring(from,i);
        }
        return "";
    }
    static String unescapeJson(String text){
        StringBuilder out=new StringBuilder(text.length());
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(c!='\\'||i+1>=text.length()){out.append(c);continue;}
            char n=text.charAt(++i);
            switch(n){
                case 'n'->out.append('\n');
                case 'r'->{}
                case 't'->out.append('\t');
                case 'u'->{if(i+4<text.length()){out.append((char)Integer.parseInt(text.substring(i+1,i+5),16));i+=4;}}
                default->out.append(n);
            }
        }
        return out.toString();
    }
    private static void portableCheck(JFrame owner,boolean startup,Runnable save,Runnable exit){
        if(busy)return;
        busy=true;
        new SwingWorker<PortableRelease,Void>(){
            protected PortableRelease doInBackground()throws Exception{return fetchLatest();}
            protected void done(){
                busy=false;
                try{
                    PortableRelease release=get();
                    if(startup&&(!owner.isShowing()||!owner.isDisplayable()))return;
                    if(release==null||compareVersions(release.version(),current())<=0){if(!startup)message(owner,"Congrats, you are on the latest available version");return;}
                    Palette palette=owner instanceof MainWindow main?main.uiPalette():new Palette();
                    if(!UpdateDialog.offer(owner,palette,current(),release.version(),release.notes()))return;
                    if(app.multimin.backend.PlatformSupport.isMac()){MacUpdater.install(owner,release,save,exit);return;}
                    if(System.getenv("FLATPAK_ID")!=null&&owner instanceof MainWindow main){flatpakInstall(main,save,exit);return;}
                    openPage(owner,release.page());
                    message(owner,"This copy runs from source. Pull the latest code and rebuild, or install the Flatpak to get automatic updates.");
                }catch(Exception error){
                    if(startup)return;
                    // GitHub can be unreachable from the sandbox (proxy, IPv6, DNS) while the
                    // Flatpak repository still works, so offer the Flatpak update instead.
                    if(System.getenv("FLATPAK_ID")!=null&&owner instanceof MainWindow main){
                        int choice=AppNotice.show(owner,main.uiPalette(),"MultiMini updates","Could not reach GitHub to check for updates ("+cause(error)+").\nFlatpak can still look for a newer version itself.","Update through Flatpak","Close");
                        if(choice==0)flatpakInstall(main,save,exit);
                        return;
                    }
                    message(owner,"Update check failed: "+cause(error));
                }
            }
        }.execute();
    }
    /**
     * GitHub's latest release for this OS, or null when it has none. Uses HttpURLConnection
     * (java.base): the bundled Windows runtime has no java.net.http module, so HttpClient made
     * every Windows update check fail with NoClassDefFoundError. One retry covers a dropped connection.
     */
    static PortableRelease fetchLatest()throws Exception{
        IOException last=null;
        for(int attempt=0;attempt<2;attempt++){
            java.net.HttpURLConnection connection=null;
            try{
                connection=(java.net.HttpURLConnection)java.net.URI.create(RELEASES_API).toURL().openConnection();
                connection.setConnectTimeout(8_000);connection.setReadTimeout(15_000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("Accept","application/vnd.github+json");
                connection.setRequestProperty("User-Agent","MultiMini-update-check");
                int status=connection.getResponseCode();
                if(status==404)return null;
                if(status==403||status==429)throw new IOException("GitHub is limiting update checks from this network for now; try again in an hour");
                if(status!=200)throw new IOException("GitHub answered "+status);
                String body;
                try(var in=connection.getInputStream()){body=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
                return parseLatest(body,platformAssetPattern());
            }catch(IOException error){
                last=error;
                if(error.getMessage()!=null&&error.getMessage().startsWith("GitHub "))throw error; // an answer, not a network failure
            }finally{if(connection!=null)connection.disconnect();}
        }
        throw last;
    }
    /** Prints the update check result for `multimini --check-updates` and the packaging checks. */
    public static int probe(){
        try{
            PortableRelease release=fetchLatest();
            System.out.println(release==null?"No release asset for this platform":"Latest "+release.version()+" ("+release.assetName()+"), running "+current());
            return 0;
        }catch(Exception error){System.out.println("Update check failed: "+describe(error));return 1;}
    }
    /** Linux Flatpak: update through the Flatpak portal, then relaunch the newest version. */
    private static void flatpakInstall(MainWindow owner,Runnable save,Runnable exit){
        var backend=owner.backendBridge();
        JDialog progress=progress(owner,"Updating MultiMini through Flatpak…");
        busy=true;
        backend.setFlatpakUpdateHandler((state,percent,text)->SwingUtilities.invokeLater(()->{
            if("progress".equals(state))return;
            progress.dispose();backend.setFlatpakUpdateHandler(null);busy=false;
            if("done".equals(state)){
                try{save.run();}catch(Exception error){message(owner,"The update is installed, but saving failed: "+cause(error)+"\nRestart MultiMini yourself to use the new version.");return;}
                backend.send("{\"command\":\"flatpak_restart\"}");
                exit.run();
            } else {
                message(owner,"none".equals(state)?"Flatpak reports MultiMini is already up to date. Restart MultiMini if a new version was installed in the background.":text);
            }
        }));
        backend.send("{\"command\":\"flatpak_update\"}");
    }
    static JDialog progressDialog(JFrame owner,String text){return progress(owner,text);}
    static void notice(JFrame owner,String text){message(owner,text);}
    static String failure(Exception error){return cause(error);}
    private static void openPage(JFrame owner,String page){
        try{
            if(java.awt.Desktop.isDesktopSupported()&&java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)){java.awt.Desktop.getDesktop().browse(java.net.URI.create(page));return;}
            new ProcessBuilder(app.multimin.backend.PlatformSupport.isMac()?"open":"xdg-open",page).start();
        }catch(Exception error){message(owner,"Open "+page+" in your browser.");}
    }
    private static void manual(JFrame owner,Path install,Runnable save,Runnable exit){
        Object[] choices={"Open releases","Close"};
        int choice=AppNotice.show(owner,owner instanceof MainWindow main?main.uiPalette():new Palette(),"MultiMini updates","Updates are not publicly accessible yet. Sign in to an authorized GitHub account,\ndownload the newer installer and run it over the existing installation.\nYour saved views, sources, settings and screenshots are preserved.\nOnce releases are public, MultiMini can download and apply updates for you.","Open releases","Close");
        if(choice==0)try{java.awt.Desktop.getDesktop().browse(java.net.URI.create("https://github.com/MaDaAi/MultiMini/releases"));}catch(Exception error){message(owner,"Open https://github.com/MaDaAi/MultiMini/releases in your browser.");}
    }
    static Prepared stageLocal(Path selected,Path cache,String current)throws Exception{
        String name=selected.getFileName().toString();var match=Pattern.compile("^MultiMini-Setup-([0-9.]+)-Windows-x64\\.exe$").matcher(name);
        if(!match.matches())throw new IOException("Select an original MultiMini installer filename; remove any browser-added (1) suffix.");
        String version=match.group(1);if(compareVersions(version,current)<=0)throw new IOException("Select a newer version than "+current+". Downgrades are not applied.");
        Path sidecar=selected.resolveSibling(name+".sha256");if(!Files.isRegularFile(sidecar)||Files.size(sidecar)>4096)throw new IOException("Place the matching "+name+".sha256 file beside the installer.");
        var sum=Pattern.compile("(?i)^([0-9a-f]{64})\\s+\\*?"+Pattern.quote(name)+"$").matcher(Files.readString(sidecar,StandardCharsets.UTF_8).trim());
        if(!sum.matches())throw new IOException("The checksum file has an invalid filename or format.");
        String expected=sum.group(1).toLowerCase(Locale.ROOT);Files.createDirectories(cache);Path stage=Files.createTempDirectory(cache,"local-");Path file=stage.resolve(name);
        try{Files.copy(selected,file);String actual=digest(file);if(!actual.equals(expected))throw new IOException("Checksum mismatch. Download both files again from your authorized GitHub release.");return new Prepared(file,actual,version);}
        catch(Exception error){Files.deleteIfExists(file);Files.deleteIfExists(stage);throw error;}
    }
    static int compareVersions(String a,String b)throws IOException{try{String[] x=a.split("\\.",-1),y=b.split("\\.",-1);if(x.length>4||y.length>4)throw new NumberFormatException();for(int i=0;i<Math.max(x.length,y.length);i++){long left=i<x.length?Long.parseLong(x[i]):0,right=i<y.length?Long.parseLong(y[i]):0;if(left<0||right<0)throw new NumberFormatException();if(left!=right)return Long.compare(left,right);}return 0;}catch(NumberFormatException error){throw new IOException("Invalid update version",error);}}
    private static String digest(Path path)throws Exception{MessageDigest sum=MessageDigest.getInstance("SHA-256");try(var in=Files.newInputStream(path)){byte[] bytes=new byte[1024*1024];for(int n;(n=in.read(bytes))>=0;)sum.update(bytes,0,n);}return HexFormat.of().formatHex(sum.digest());}
    private static Path cache()throws IOException{String base=System.getenv("LOCALAPPDATA");if(base==null)throw new IOException("Local application data folder unavailable");Path path=Path.of(base,"MultiMin","updates");Files.createDirectories(path);return path;}
    private static Path extractScript()throws Exception{Path file=Files.createTempFile(cache(),"updater-",".ps1");try(var in=GithubUpdater.class.getResourceAsStream("/app/multimin/updater.ps1")){if(in==null)throw new IOException("Updater resource missing");Files.copy(in,file,StandardCopyOption.REPLACE_EXISTING);}return file;}
    private static String[] runScript(Path script,String... args)throws Exception{List<String> command=new ArrayList<>(List.of("powershell.exe","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",script.toString()));command.addAll(Arrays.asList(args));Process p=new ProcessBuilder(command).redirectErrorStream(true).start();String output=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8).trim();if(p.waitFor()!=0)throw new IOException(output);return output.lines().filter(s->!s.isBlank()).toArray(String[]::new);}
    static void apply(Path script,Path file,String hash,Path install,Runnable save,Runnable exit)throws Exception{save.run();new ProcessBuilder("powershell.exe","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",script.toString(),"-Apply","-Prepared",file.toString(),"-ExpectedHash",hash,"-AppPid",Long.toString(ProcessHandle.current().pid()),"-InstallDir",install.toString()).redirectErrorStream(true).redirectOutput(script.getParent().resolve("update.log").toFile()).start();exit.run();}
    private static void download(JFrame owner,Path script,Path install,Runnable save,Runnable exit,String version){JDialog progress=progress(owner,"Downloading and verifying update…");new SwingWorker<String[],Void>(){protected String[] doInBackground()throws Exception{return runScript(script,"-Prepare","-CurrentVersion",current(),"-TargetVersion",version);}protected void done(){progress.dispose();try{String[] files=get();if(files.length!=2)throw new IOException("Release changed; check again");apply(script,Path.of(files[0]),files[1],install,save,exit);}catch(Exception error){busy=false;message(owner,"Update was not applied: "+cause(error));}}}.execute();}
    private static JDialog progress(JFrame owner,String text){Palette palette=owner instanceof MainWindow main?main.uiPalette():new Palette();JDialog dialog=new JDialog(owner,"Updating MultiMini",false);JPanel body=new JPanel(new java.awt.BorderLayout(12,16));body.setBackground(palette.background);body.setBorder(BorderFactory.createEmptyBorder(24,24,24,24));JLabel label=new JLabel(text);label.setForeground(palette.text);label.setFont(new java.awt.Font(java.awt.Font.DIALOG,java.awt.Font.PLAIN,14));JProgressBar bar=new JProgressBar();bar.setIndeterminate(true);bar.setForeground(palette.accent);bar.setBackground(palette.controlSurface());bar.setBorderPainted(false);body.add(label,java.awt.BorderLayout.NORTH);body.add(bar);dialog.setContentPane(body);dialog.setSize(440,140);dialog.setLocationRelativeTo(owner);dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);dialog.setVisible(true);return dialog;}
    private static String cause(Exception error){return describe(error);}
    /** A readable reason. Some network exceptions carry no message, which used to show as "null". */
    static String describe(Throwable error){
        Throwable root=error;
        while((root instanceof java.util.concurrent.ExecutionException||root.getMessage()==null||root.getMessage().isBlank())&&root.getCause()!=null&&root.getCause()!=root)root=root.getCause();
        String text=root.getMessage();
        if(text==null||text.isBlank()){
            // By name: the Windows runtime has no java.net.http module, so referencing its classes fails there.
            if(root instanceof java.net.SocketTimeoutException||root.getClass().getName().equals("java.net.http.HttpTimeoutException"))return "the connection timed out";
            if(root instanceof java.net.ConnectException)return "could not connect to GitHub";
            if(root instanceof java.net.UnknownHostException)return "GitHub's address could not be resolved";
            return root.getClass().getSimpleName();
        }
        return root instanceof java.net.UnknownHostException?"could not resolve "+text:text;
    }
    private static void message(JFrame owner,String message){AppNotice.show(owner,owner instanceof MainWindow main?main.uiPalette():new Palette(),"MultiMini updates",message,"Close");}
}

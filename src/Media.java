package otw.music;

import com.google.gson.Gson;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;

/**
 * Songs that other apps play on this computer, such as Spotify or a browser. Only while the listener has
 * switched it on. Windows offers this through WinRT, which Java cannot call, so a PowerShell process reads
 * it and writes one line per change. The process ends as soon as its input closes, also when the game crashes.
 */
final class Media {
    static final boolean AVAILABLE=System.getProperty("os.name","").startsWith("Windows 1");
    private static final Gson GSON=new Gson();
    /** One line of the process. at is when Windows measured pos, both in milliseconds. */
    private record News(String app,String title,String artist,Boolean playing,long pos,long end,long at,String cover,String error) {}

    private final Music music;
    private Process process;
    private Writer commands;
    private boolean browsers;
    private long retryAt;
    private int failures;
    private volatile String app="";
    private Track track;
    private String cover;
    String trouble="";

    Media(Music music) { this.music=music; }

    Track track() { return track; }
    String app() { return app; }

    void tick(boolean inWorld) {
        Style style=music.lyricsHud.looks.style;
        boolean wanted=AVAILABLE && inWorld && style.useWindowsMedia;
        if (process!=null && (!wanted || browsers==style.ignoreBrowsers)) { close(); retryAt=0; }
        if (!wanted) { trouble=""; failures=0; return; }
        if (process!=null || System.nanoTime()<retryAt && retryAt!=0 || failures>=3) return;
        open(!style.ignoreBrowsers);
    }

    private void open(boolean withBrowsers) {
        browsers=withBrowsers;
        try {
            var started=new ProcessBuilder(System.getenv().getOrDefault("SystemRoot","C:\\Windows")+"\\System32\\WindowsPowerShell\\v1.0\\powershell.exe",
                "-NoProfile","-NonInteractive","-Command",script(withBrowsers)).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            process=started;
            commands=new OutputStreamWriter(started.getOutputStream(),StandardCharsets.US_ASCII);
            Thread.ofPlatform().daemon().name("OTW Music media").start(()->{
                try (var lines=new BufferedReader(new InputStreamReader(started.getInputStream(),StandardCharsets.UTF_8))) {
                    for (String line;(line=lines.readLine())!=null;) {
                        News news;
                        try { news=GSON.fromJson(line,News.class); } catch (RuntimeException e) { continue; }
                        if (news==null) continue;
                        BufferedImage picture=picture(news);
                        Minecraft.getInstance().execute(()->{ if (process==started) accept(news,picture); });
                    }
                } catch (IOException ignored) {}
                Minecraft.getInstance().execute(()->{ if (process==started) ended(); });
            });
        } catch (IOException e) { ended(); }
    }
    private void ended() {
        close();
        failures++;
        retryAt=System.nanoTime()+5_000_000_000L;
        if (failures>=3) trouble="Windows tidak mengizinkan membaca musik dari aplikasi lain.";
    }
    private void close() {
        track=null;
        app="";
        if (process==null) return;
        try { commands.close(); } catch (IOException ignored) {}
        process.destroy();
        process=null;
    }
    void seek(long ms) {
        if (track==null) return;
        var clock=(Position)track.clock;
        clock.set(ms,System.currentTimeMillis(),track.durationMs,!clock.paused()); // until the app reports it
        send("seek "+ms);
    }
    /** toggle, next, prev or seek with milliseconds, for the app that plays. */
    void send(String command) {
        if (process==null) return;
        try { commands.write(command+"\n"); commands.flush(); } catch (IOException ignored) {}
    }

    private static BufferedImage picture(News news) {
        if (news.cover==null || news.cover.isEmpty()) return null;
        try {
            var image=javax.imageio.ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(news.cover)));
            if (image==null) return null;
            // Spotify hands Windows a square with its own logo under the cover.
            if (news.app!=null && news.app.toLowerCase(Locale.ROOT).contains("spotify") && image.getWidth()==300 && image.getHeight()==300)
                image=image.getSubimage(33,0,234,234);
            return image;
        } catch (IOException | IllegalArgumentException bad) { return null; }
    }

    /** What the app reported last. Between reports the time runs on by itself. */
    static final class Position implements Track.Clock {
        private final LongSupplier now;
        private long pos,at,end;
        private boolean playing;
        Position(LongSupplier now) { this.now=now; }
        void set(long pos,long at,long end,boolean playing) {
            long time=now.getAsLong();
            // Some browsers never send a time. Then the song counts from when it was first seen.
            boolean known=at>time-24*3600_000L && at<=time+5000;
            if (!known) { pos=this.at==0 ? 0 : ms(); at=time; }
            this.pos=pos; this.at=at; this.end=end; this.playing=playing;
        }
        public long ms() {
            long value=Math.max(0,pos+(playing ? now.getAsLong()-at : 0));
            return end>0 ? Math.min(end,value) : value;
        }
        public boolean paused() { return !playing; }
    }

    private void accept(News news,BufferedImage picture) {
        failures=0;
        if (news.error!=null) { trouble="Windows tidak mengizinkan membaca musik dari aplikasi lain."; return; }
        trouble="";
        if (news.title==null || news.title.isBlank()) { track=null; return; }
        app=name(news.app);
        String artist=news.artist==null ? "" : news.artist.replaceAll(" - Topic$","");
        String key="app:"+news.title+"|"+artist;
        if (track==null || !track.key.equals(key) || track.durationMs==0 && news.end>0) {
            boolean same=track!=null && track.key.equals(key);
            if (!same) cover=null;
            var clock=new Position(System::currentTimeMillis);
            clock.set(news.pos,news.at,news.end,Boolean.TRUE.equals(news.playing));
            track=new Track(key,news.title,artist,same?cover:key,news.end,false,clock);
            music.lyrics(track,null);
        } else ((Position)track.clock).set(news.pos,news.at,news.end,Boolean.TRUE.equals(news.playing));
        if (picture!=null) { cover=key; Covers.give(key,picture); }
    }
    static String name(String id) {
        String low=id==null ? "" : id.toLowerCase(Locale.ROOT);
        String[][] names={{"spotify","Spotify"},{"chrome","Chrome"},{"msedge","Edge"},{"firefox","Firefox"},{"308046b0af4a39cb","Firefox"},
            {"opera","Opera"},{"brave","Brave"},{"vivaldi","Vivaldi"},{"applemusic","Apple Music"},{"zune","Media Player"},{"vlc","VLC"},
            {"tidal","TIDAL"},{"deezer","Deezer"},{"foobar","foobar2000"},{"aimp","AIMP"}};
        for (String[] name:names) if (low.contains(name[0])) return name[1];
        String plain=id==null ? "" : id.replaceAll("!.*|_.*|\\.exe$","").replaceAll(".*[.\\\\]","");
        return plain.isBlank() || plain.length()>24 ? "PC" : plain;
    }

    /**
     * Single quotes only: Windows passes the text on as one argument, and double quotes would end it.
     * The first loaded type of each kind makes PowerShell find the WinRT classes.
     */
    private static String script(boolean withBrowsers) {
        return """
            $ErrorActionPreference='Stop'
            $out=New-Object IO.StreamWriter([Console]::OpenStandardOutput(),(New-Object Text.UTF8Encoding $false))
            $out.AutoFlush=$true
            $in=New-Object IO.StreamReader([Console]::OpenStandardInput())
            function Say($o){$out.WriteLine((ConvertTo-Json $o -Compress))}
            try {
              Add-Type -AssemblyName System.Runtime.WindowsRuntime
              $kind=[Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager,Windows.Media.Control,ContentType=WindowsRuntime]
              $props=[Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties,Windows.Media.Control,ContentType=WindowsRuntime]
              $stream=[Windows.Storage.Streams.IRandomAccessStreamWithContentType,Windows.Storage.Streams,ContentType=WindowsRuntime]
              $as=([System.WindowsRuntimeSystemExtensions].GetMethods()|Where-Object{$_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'})[0]
              function Wait($op,$type){$t=$as.MakeGenericMethod($type).Invoke($null,@($op));if(-not $t.Wait(3000)){throw 'slow'};$t.Result}
              $all=Wait ($kind::RequestAsync()) $kind
            } catch { Say @{error='unavailable'}; exit }
            $web='chrome|msedge|firefox|308046B0AF4A39CB|opera|brave|vivaldi'
            $skip=SKIP
            $line=$in.ReadLineAsync()
            $song='';$last='';$tries=0
            while($true){
              try {
                $list=@($all.GetSessions()|Where-Object{-not $skip -or $_.SourceAppUserModelId -notmatch $web})
                $s=$list|Where-Object{$_.GetPlaybackInfo().PlaybackStatus -eq 'Playing'}|Select-Object -First 1
                if(-not $s){
                  $now=$all.GetCurrentSession()
                  if($now){$s=$list|Where-Object{$_.SourceAppUserModelId -eq $now.SourceAppUserModelId}|Select-Object -First 1}
                }
                while($line.IsCompleted){
                  $do=$line.Result
                  if($do -eq $null){exit}
                  if($s){switch -regex ($do){'^toggle$'{$null=$s.TryTogglePlayPauseAsync()}'^next$'{$null=$s.TrySkipNextAsync()}'^prev$'{$null=$s.TrySkipPreviousAsync()}
                    '^seek \\d+$'{$null=$s.TryChangePlaybackPositionAsync($s.GetTimelineProperties().StartTime.Ticks+10000*[long]$do.Substring(5))}}}
                  $line=$in.ReadLineAsync()
                }
                if($s){
                  $p=Wait ($s.TryGetMediaPropertiesAsync()) $props
                  $t=$s.GetTimelineProperties()
                  $o=[ordered]@{app=[string]$s.SourceAppUserModelId;title=[string]$p.Title;artist=[string]$p.Artist
                    playing=($s.GetPlaybackInfo().PlaybackStatus -eq 'Playing')
                    pos=[long]($t.Position-$t.StartTime).TotalMilliseconds;end=[long]($t.EndTime-$t.StartTime).TotalMilliseconds
                    at=[Math]::Max([long]0,$t.LastUpdatedTime.ToUnixTimeMilliseconds())}
                  $id=$o.app+'|'+$o.title+'|'+$o.artist
                  if($id -ne $song){$song=$id;$tries=8}
                  if($tries -gt 0 -and $p.Thumbnail){
                    try {
                      $r=Wait ($p.Thumbnail.OpenReadAsync()) $stream
                      if($r.Size -gt 0 -and $r.Size -lt 4000000){
                        $m=New-Object IO.MemoryStream
                        [System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead($r).CopyTo($m)
                        $o.cover=[Convert]::ToBase64String($m.ToArray());$tries=0
                      }
                      $r.Dispose()
                    } catch {}
                  }
                  $tries--
                  $key=$id+'|'+$o.playing+'|'+$o.pos+'|'+$o.at+'|'+$o.end
                  if($key -ne $last -or $o.cover){$last=$key;Say $o}
                } elseif($last -ne 'none'){$last='none';$song='';Say @{title=''}}
              } catch {}
              $null=$line.Wait(400)
            }
            """.replace("SKIP",withBrowsers?"$false":"$true");
    }
}

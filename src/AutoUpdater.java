package otw.music;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/** Downloads a newer release in the background and swaps the JAR once the game has closed. */
final class AutoUpdater {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("OTW Music");
    static final String MANIFEST = "https://raw.githubusercontent.com/aqky29/otw-music-mod/main/version.json";
    private static final long INTERVAL = Duration.ofHours(3).toNanos();
    private static final long MAX_BYTES = 32L << 20;

    record Build(String url, String rawUrl, String sha256, Long size) {}
    record Manifest(String version, String url, String rawUrl, String sha256, Long size, Build neoforge) {
        Build build(boolean neo) { return neo ? neoforge : new Build(url,rawUrl,sha256,size); }
    }

    final String version;
    private final boolean neo;
    private final Path jar, settings;
    private final HttpClient http = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(8)).build();
    private final AtomicBoolean checking = new AtomicBoolean(), armed = new AtomicBoolean();
    private volatile String ready;
    private volatile boolean announced;
    private boolean polled;
    private long lastPoll;

    /** jar is null when the mod does not run from a JAR, which leaves only the version number. */
    AutoUpdater(boolean neo, Path jar, Path config) {
        this(neo,jar,config,bundledVersion());
    }
    AutoUpdater(boolean neo, Path jar, Path config, String version) {
        this.neo = neo;
        this.jar = jar!=null && Files.isRegularFile(jar) && jar.toString().toLowerCase(Locale.ROOT).endsWith(".jar")
            ? jar.toAbsolutePath() : null;
        this.settings = config.resolve("otwmusic-update.txt");
        this.version = version;
    }

    private static String bundledVersion() {
        try (InputStream in = AutoUpdater.class.getResourceAsStream("/assets/otwmusic/version.txt")) {
            return in==null ? "0" : new String(in.readAllBytes(),StandardCharsets.UTF_8).strip();
        } catch (IOException e) { return "0"; }
    }

    /** Version waiting for a restart, or null. */
    String ready() { return ready; }
    boolean busy() { return checking.get(); }

    /** True once per downloaded version, for the chat notice. */
    boolean announce() {
        if (ready==null || announced) return false;
        return announced = true;
    }

    /** First line of the settings file: "off", or an address that replaces the public manifest. */
    private String setting() {
        try { return Files.isRegularFile(settings) ? Files.readString(settings).replace("\uFEFF","").strip() : ""; }
        catch (IOException e) { return ""; }
    }
    private static boolean off(String setting) {
        return setting.toLowerCase(Locale.ROOT).matches("(off|false|disabled)(\\s.*)?");
    }
    boolean enabled() { return !off(setting()); }
    void enable(boolean on) throws IOException {
        String now = setting(), address = off(now) ? now.replaceFirst("^\\S+\\s*","") : now;
        polled = !on; // switching it on checks right away
        if (!on) Files.writeString(settings,("off "+address).strip());
        else if (address.isEmpty()) Files.deleteIfExists(settings);
        else Files.writeString(settings,address);
    }

    /** Called every tick. Checks at startup and then every three hours. */
    void poll() {
        long now = System.nanoTime();
        if (polled && now-lastPoll<INTERVAL) return;
        polled = true;
        lastPoll = now;
        if (enabled()) check(text -> {});
    }

    void check(Consumer<String> report) {
        if (jar==null) { report.accept("Update otomatis hanya berjalan dari file JAR."); return; }
        if (!checking.compareAndSet(false,true)) { report.accept("Masih memeriksa update…"); return; }
        CompletableFuture.runAsync(() -> {
            try {
                String address = setting();
                if (off(address)) address = address.replaceFirst("^\\S+\\s*","");
                report.accept(run(address.isEmpty() ? MANIFEST : address));
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                LOG.warn("Update check failed: {}",e.toString());
                report.accept("Gagal memeriksa update. Coba lagi nanti.");
            } finally { checking.set(false); }
        });
    }

    private String run(String manifestUrl) throws Exception {
        var res = http.send(request(manifestUrl+(manifestUrl.contains("?")?"&":"?")+"t="+System.currentTimeMillis()),
            HttpResponse.BodyHandlers.ofString());
        if (res.statusCode()!=200) throw new IOException("HTTP "+res.statusCode());
        Manifest manifest = new Gson().fromJson(res.body(),Manifest.class);
        Build build = manifest==null ? null : manifest.build(neo);
        if (build==null || manifest.version==null || build.sha256==null || !build.sha256.matches("(?i)[a-f0-9]{64}"))
            throw new IOException("version.json tidak valid");
        if (compare(manifest.version,version)<=0) return "OTW Music sudah versi terbaru ("+version+").";
        if (manifest.version.equals(ready)) return "Versi "+ready+" sudah siap. Buka ulang Minecraft untuk memakainya.";

        Path pending = sibling(".pending"), partial = sibling(".downloading");
        if (!Files.isRegularFile(pending) || !verified(pending,build)) {
            IOException last = new IOException("Alamat unduhan kosong");
            boolean done = false;
            for (String url : new String[]{build.url,build.rawUrl}) {
                if (url==null || url.isBlank()) continue;
                try {
                    download(url,partial);
                    if (!verified(partial,build)) throw new IOException("Unduhan tidak cocok dengan checksum");
                    Files.move(partial,pending,StandardCopyOption.REPLACE_EXISTING);
                    done = true;
                    break;
                } catch (IOException e) { last = e; }
                finally { Files.deleteIfExists(partial); }
            }
            if (!done) throw last;
        }
        arm(pending);
        announced = false;
        ready = manifest.version;
        LOG.info("Version {} is ready and replaces {} when the game closes",ready,version);
        return "Versi "+ready+" sudah siap. Buka ulang Minecraft untuk memakainya.";
    }

    /** Numeric comparison, so 0.10.0 is newer than 0.9.2. Local builds are never downgraded. */
    static int compare(String a, String b) {
        String[] x = a.split("[^0-9]+"), y = b.split("[^0-9]+");
        for (int i=0;i<Math.max(x.length,y.length);i++) {
            int left = i<x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int right = i<y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (left!=right) return Integer.compare(left,right);
        }
        return 0;
    }

    private Path sibling(String suffix) { return jar.resolveSibling("."+jar.getFileName()+suffix); }

    private HttpRequest request(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
            .header("Cache-Control","no-cache").header("User-Agent","OTWMusic/"+version).build();
    }
    private void download(String url, Path target) throws IOException, InterruptedException {
        var res = http.send(request(url),HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = res.body(); var out = Files.newOutputStream(target)) {
            if (res.statusCode()!=200) throw new IOException("HTTP "+res.statusCode());
            byte[] buf = new byte[65536];
            long total = 0;
            for (int n; (n=in.read(buf))>0;) {
                if ((total+=n)>MAX_BYTES) throw new IOException("Unduhan terlalu besar");
                out.write(buf,0,n);
            }
        }
    }

    private boolean verified(Path file, Build build) throws IOException {
        if (!sha256(file).equalsIgnoreCase(build.sha256)) return false;
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return zip.getEntry(neo ? "META-INF/neoforge.mods.toml" : "fabric.mod.json")!=null;
        } catch (IOException e) { return false; }
    }
    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int n; (n=in.read(buf))>0;) md.update(buf,0,n);
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private void arm(Path pending) {
        if (armed.compareAndSet(false,true))
            Runtime.getRuntime().addShutdownHook(new Thread(() -> swap(pending),"otwmusic-update"));
    }

    /** Windows keeps the JAR locked until the game exits, so a small script finishes the job. */
    private void swap(Path pending) {
        if (!Files.isRegularFile(pending)) return;
        Path backup = sibling(".bak");
        try {
            if (!System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("win")) {
                Files.copy(jar,backup,StandardCopyOption.REPLACE_EXISTING);
                Files.move(pending,jar,StandardCopyOption.REPLACE_EXISTING);
                return;
            }
            var script = new ProcessBuilder("powershell.exe","-NoProfile","-NonInteractive","-WindowStyle","Hidden","-Command",
                "$game=Get-Process -Id $env:OTW_PID -ErrorAction SilentlyContinue;" +
                "if($game){[void]$game.WaitForExit(120000)};" +
                "for($i=0;$i -lt 60;$i++){" +
                "try{[IO.File]::Replace($env:OTW_SRC,$env:OTW_DST,$env:OTW_BAK);break}catch{Start-Sleep -Milliseconds 500}}");
            script.environment().putAll(Map.of("OTW_PID",Long.toString(ProcessHandle.current().pid()),
                "OTW_SRC",pending.toString(),"OTW_DST",jar.toString(),"OTW_BAK",backup.toString()));
            script.redirectInput(ProcessBuilder.Redirect.PIPE)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException e) { LOG.warn("Update stays pending until the next start: {}",e.toString()); }
    }
}

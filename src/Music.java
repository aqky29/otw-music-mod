package otw.music;

import com.google.gson.Gson;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.*;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundSource;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Music {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("OTW Music");
    private final Path configDir;
    Music() { this(Path.of("config")); }
    Music(Path configDir) {
        this.configDir=configDir;
        lyricsHud=new LyricsHud(configDir);
        lyricsHud.media=media::track;
        lyricsHud.origin=this::origin;
    }
    record Local(String id, String name) {}
    record Video(String video, String title, String artist, String duration, String id, Boolean streamable) {}
    record ResolveInfo(String video, String title, String artist, int duration, String client, int kbps, String mimeType, Double loudnessDb, boolean live, String error) {}
    record PartyTrack(String video, String title, String artist, String duration, int durationSec, boolean live) {}
    record PartySnapshot(int revision, boolean active, boolean paused, String host, int index, int queueCount, Boolean radio, PartyTrack track, long positionMs) {}
    record PartyResponse(Boolean ok, PartySnapshot party, String error) {}
    record ZoneResponse(Boolean ok, Area zone, List<Area> zones, String deleted, String error) {}
    record Area(
        String name,
        String server,
        String dimension,
        double x,
        double z,
        Double size,
        double radius,
        String folder,
        List<String> youtube,
        String title,
        String artist,
        String duration, long startedAtMs, List<Video> zoneTracks, ZoneMix mix
    ) {
        Area withMix(ZoneMix value) {
            return new Area(name,server,dimension,x,z,size,radius,folder,youtube,title,artist,duration,startedAtMs,zoneTracks,value);
        }
        int zoneVolume() { return mix==null ? 100 : Math.clamp(mix.volume(),0,100); }
        float gain(double x,double z) { return spatialGain(x,z)*zoneVolume()/100f; }
        String displayName() {
            if (name != null && !name.isBlank()) return name;
            if (folder != null && !folder.isBlank()) return folder;
            return "Area";
        }

        double halfExtent() {
            if (size != null && size > 0) return size / 2.0;
            return Math.max(1.0, radius);
        }

        boolean isSquare() {
            return size != null && size > 0;
        }

        String sizeLabel() {
            if (isSquare()) {
                int s = (int) Math.round(size);
                return s + "x" + s + " blok";
            }
            return "r=" + (int) Math.round(radius) + " blok";
        }

        double distanceFromCenter(double px, double pz) {
            return isSquare()
                ? Math.max(Math.abs(px - x), Math.abs(pz - z))
                : Math.hypot(px - x, pz - z);
        }

        boolean matchesServer(String host) {
            return server == null || server.isBlank() || server.equals("*") || host.equalsIgnoreCase(server);
        }

        boolean contains(String host, String dim, double px, double pz) {
            return matchesServer(host) && dim.equals(dimension) && distanceFromCenter(px, pz) <= halfExtent();
        }

        float spatialGain(double px, double pz) {
            double half = halfExtent();
            double dist = distanceFromCenter(px, pz);
            if (dist > half) return 0.0f;
            double inner = half * 0.72;
            if (dist <= inner) return 1.0f;
            double t = (dist - inner) / Math.max(0.01, half - inner);
            return (float) Math.max(0.15, 1.0 - 0.85 * t);
        }

        String songSummary() {
            if (title != null && !title.isBlank()) {
                return artist != null && !artist.isBlank() ? title + " — " + artist : title;
            }
            if (youtube != null && !youtube.isEmpty()) return "YouTube:" + youtube.get(0);
            if (folder != null && !folder.isBlank()) return "Folder:" + folder;
            return "(kosong)";
        }
    }
    record Catalog(List<Local> tracks, List<Area> areas, Boolean streaming, String engine) {}
    record QueueItem(String title, String artist, String localId, String videoId, String duration, int durationSec, boolean live) {
        boolean pending() { return localId==null && videoId==null; }
        String cacheKey() { return title.length()+":"+title+artist; }
        boolean muzo() { return videoId!=null && videoId.startsWith("mz_") && videoId.length()>36; }
        boolean isStream() { return videoId != null && !videoId.isBlank(); }
        String label() {
            return artist != null && !artist.isBlank() ? title + " — " + artist : title;
        }
    }

    private static final String DEFAULT_PUBLIC_URL = "https://music.kabanan.web.id";
    private static final String LOCAL_FALLBACK_URL = "http://127.0.0.1:8787";
    private static final Pattern VIDEO_ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern YT_URL = Pattern.compile(
        "(?:youtu\\.be/|youtube\\.com/(?:watch\\?(?:.*&)?v=|shorts/|live/|embed/)|music\\.youtube\\.com/watch\\?(?:.*&)?v=)([A-Za-z0-9_-]{11})"
    );
    private static final Pattern SIZE_TOKEN = Pattern.compile("^(\\d{1,3})(?:x\\d{1,3}|c|ch|chunk|chunks|b|blok|block|blocks)?$");

    final Audio audio = new Audio();
    final LyricsHud lyricsHud;
    final Media media = new Media(this);
    final Keys keys = new Keys(this);
    /** Set when LyricsPlus is loaded too. It has the same key shortcuts. */
    boolean rival;
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(6))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();
    private final Gson gson = new Gson();
    private Catalog catalog;
    private List<Area> zones = List.of();
    private List<QueueItem> queue = new ArrayList<>();
    private List<Video> lastSearch = List.of();
    private int index, generation, request, ticks, search;
    private int partyRevision = -1;
    private long lastCorrection;
    private volatile long serverOffset;
    private long provisionalStart,partyRetryAt;
    private int zoneRevision;
    private boolean clockSet;

    // Legacy servers only provide a Date header rounded down to whole seconds.
    // Average samples at alternating intervals so we don't keep sampling one phase.
    static long clockSample(long prior,long sample,boolean initialized,boolean precise) {
        if (!initialized || Math.abs(sample-prior)>1800) return sample;
        return prior+(sample-prior)/(precise?2:6);
    }

    private synchronized void observeClock(HttpResponse<?> response,long sent) {
        long rtt=(System.nanoTime()-sent)/1000000;
        if (rtt>1200) return;
        try {
            var precise=response.headers().firstValueAsLong("X-OTW-Time-Ms");
            long stamp=precise.isPresent()?precise.getAsLong():
                java.time.ZonedDateTime.parse(response.headers().firstValue("Date").orElse(""),
                    java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()+500;
            long delta=stamp+rtt/2-System.currentTimeMillis();
            serverOffset=clockSample(serverOffset,delta,clockSet,precise.isPresent());
            clockSet=true;
        } catch (java.time.DateTimeException | NumberFormatException ignored) {}
    }

    static long zonePosition(long now, long origin, long duration) {
        if (duration<=0) return 0;
        return Math.floorMod(Math.max(0,now-origin),duration);
    }

    record ZoneCursor(int index,long offset) {}
    static ZoneCursor zoneCursor(List<QueueItem> songs,long now,long origin) {
        long total=0;
        for (QueueItem s:songs) total+=s.durationSec*1000L;
        long phase=zonePosition(now,origin,total);
        for (int i=0;i<songs.size();i++) {
            long length=songs.get(i).durationSec*1000L;
            if (phase<length) return new ZoneCursor(i,phase);
            phase-=length;
        }
        return new ZoneCursor(0,0);
    }
    private boolean timedZone() {
        if (area==null || queue.isEmpty()) return false;
        for (QueueItem item:queue)
            if (!item.isStream() || item.live || item.durationSec<=0) return false;
        return true;
    }
    private ZoneCursor zoneTime() {
        long anchor=area.startedAtMs>0 ? area.startedAtMs : provisionalStart;
        return zoneCursor(queue,System.currentTimeMillis()+serverOffset,anchor);
    }
    private long zoneRetryAt;
    private void syncZonePlayer(boolean entering) {
        ZoneCursor at=zoneTime();
        if (entering || at.index!=index || drifting(at.offset) ||
            (!audio.playing && !audio.buffering && System.nanoTime()>=zoneRetryAt)) {
            zoneRetryAt=System.nanoTime()+10000000000L;
            play(at.index,at.offset,false);
        }
    }

    private boolean drifting(long expected) {
        return audio.playing && !audio.buffering && !audio.paused
            && Math.abs(audio.elapsedMs()-expected)>650
            && System.nanoTime()/1000000-lastCorrection>5000;
    }
    private String partyVideoId = "";
    private String partyHost = "";
    private Area area;
    private String base;
    private static final List<String> QUALITIES=List.of("auto","low","medium","high","lossless");
    private String quality="auto";
    String qualityLabel() {
        return switch (quality) {
            case "low" -> "Hemat data";
            case "medium" -> "Sedang";
            case "high" -> "Tinggi";
            case "lossless" -> "Lossless";
            default -> "Auto";
        };
    }
    String qualityDescription() {
        return switch (quality) {
            case "low" -> "Prioritaskan hemat kuota, tanpa FLAC";
            case "medium" -> "Hingga 128 kbps dari sumber awal";
            case "high" -> "Kualitas tinggi dari sumber awal";
            case "lossless" -> "Tunggu FLAC hingga 8 detik, lalu gunakan sumber awal";
            default -> "Putar segera dan beralih saat FLAC siap";
        };
    }
    void cycleQuality() {
        command("quality "+QUALITIES.get((QUALITIES.indexOf(quality)+1)%QUALITIES.size()));
    }
    private String preset() {
        return quality.equals("auto") || quality.equals("lossless") ? "high" : quality;
    }
    private boolean auto = true, followParty = true, personal, radio=true, connected, zoneSyncInFlight, partySyncInFlight, inPartyMode;

    private int partyEpoch, zoneEpoch, radioEpoch;
    private Path preferences;
    static final class Library {
        List<QueueItem> recent=new ArrayList<>();
        Map<String,List<QueueItem>> playlists=new LinkedHashMap<>();
        Map<String,Play> plays=new LinkedHashMap<>();
        List<Kept> kept=new ArrayList<>();
        /** Lyric timing and pasted lyrics of single songs, by song key. */
        Map<String,Long> offsets=new LinkedHashMap<>();
        Map<String,String> lyrics=new LinkedHashMap<>();
        /** The source of lyrics the listener picked for single songs, by song key. */
        Map<String,String> sources=new LinkedHashMap<>();
        Map<String,QueueItem> spotify=new LinkedHashMap<>();
        Library() { playlists.put("Favorit",new ArrayList<>()); }
        /** Files of older versions lack the newer parts. */
        void repair() {
            playlists.putIfAbsent("Favorit",new ArrayList<>());
            if (spotify==null) spotify=new LinkedHashMap<>();
            spotify.values().removeIf(v->v==null || v.videoId==null || !VIDEO_ID.matcher(v.videoId).matches());
            if (plays==null) plays=new LinkedHashMap<>();
            if (kept==null) kept=new ArrayList<>();
            if (offsets==null) offsets=new LinkedHashMap<>();
            if (lyrics==null) lyrics=new LinkedHashMap<>();
            if (sources==null) sources=new LinkedHashMap<>();
            plays.values().removeIf(play->play==null || play.title==null);
            kept.removeIf(line->line==null || line.text==null || line.title==null);
            offsets.values().removeIf(Objects::isNull);
            lyrics.values().removeIf(Objects::isNull);
            sources.values().removeIf(id->LyricSource.of(id)==null);
        }
    }
    static final class Play {
        String title,artist,video;
        int count;
        long ms,last;
    }
    /** A lyric line the listener saved. */
    record Kept(String text,String title,String artist,String video,long at) {}
    Library library=new Library();
    private Path libraryFile;
    private void readLibrary() {
        library=new Library();
        libraryFile=preferences.resolveSibling(preferences.getFileName()+".library.json");
        if (!Files.exists(libraryFile)) return;
        try {
            Library data=gson.fromJson(Files.readString(libraryFile),Library.class);
            if (data==null || data.recent==null || data.playlists==null || data.playlists.isEmpty())
                throw new IllegalArgumentException();
            data.repair();
            library=data;
        } catch(Exception ex) { libraryFile=null; msg("Pustaka tidak terbaca, perubahan hanya untuk sesi ini."); }
    }
    void saveLibrary() { writeLibrary(); }
    private boolean writeLibrary() {
        if (libraryFile==null) return false;
        try {
            Path tmp=libraryFile.resolveSibling(libraryFile.getFileName()+".tmp");
            Files.writeString(tmp,gson.toJson(library));
            Files.move(tmp,libraryFile,StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch(Exception ex) { msg("Gagal menyimpan playlist."); return false; }
    }
    QueueItem current() { return index>=0 && index<queue.size()?queue.get(index):null; }
    private boolean singleSelection;
    private List<QueueItem> alternatives=List.of();
    boolean inZone() { return area!=null && !personal && !inPartyMode; }
    String zoneName() { return inZone()?area.displayName():""; }
    QueueItem upcoming(int distance) {
        if (distance<0 || distance>=queue.size() || current()==null) return null;
        int i=index+distance;
        return i<queue.size()?queue.get(i):inZone()?queue.get(i%queue.size()):null;
    }
    List<QueueItem> playOrder() {
        List<QueueItem> items=new ArrayList<>();
        for(int i=0;i<queue.size();i++) {
            QueueItem item=upcoming(i);
            if(item==null) break;
            items.add(item);
        }
        return items;
    }
    QueueItem upNext() {
        return upcoming(1);
    }
    /** Plays a later song from the listener's own queue. Shared queues follow the server. */
    void jump(int distance) { if (personal && upcoming(distance)!=null) play(index+distance); }
    boolean ownQueue() { return personal; }
    List<QueueItem> zoneSongs() {
        var songs=new ArrayList<QueueItem>();
        for (Area zone:zones) songs.addAll(buildZoneQueue(zone));
        return songs;
    }
    void choose(QueueItem song,List<QueueItem> candidates) {
        if (base==null) return;
        beginPersonal();
        singleSelection=true;
        alternatives=List.copyOf(candidates);
        queue=new ArrayList<>(List.of(song));
        play(0);
    }
    void playList(List<QueueItem> songs,int at) {
        if (songs.isEmpty() || base==null) return;
        beginPersonal();
        queue=new ArrayList<>(songs);
        play(at);

    }
    String importStatus="", importedName="";
    void importPlaylist(PlaylistImport.Source source) {
        if (!importStatus.isEmpty()) { msg(importStatus); return; }
        if (!canStream() || base==null || libraryFile==null) { msg("Periksa koneksi musik dan pustaka lokal."); return; }
        importedName="";
        importStatus="Membaca playlist…";
        Library target=library;
        int session=request;
        Thread.startVirtualThread(()->{
            try {
                var batch=PlaylistImport.fetch(source);
                Minecraft.getInstance().execute(()->collectSongs(batch,target,session));
            } catch (Exception error) {
                Minecraft.getInstance().execute(()->{
                    importStatus="";
                    msg("Playlist tidak terbaca. Periksa link dan akses publik.");
                });
            }
        });
    }

    private final SpotifyMatches matches=new SpotifyMatches(this::lookup,this::matched);
    private int waitingMatch=-1, dirtyMatches;
    private void resetMatches() {
        if (dirtyMatches>0) saveLibrary();
        dirtyMatches=0;
        waitingMatch=-1;
        matches.reset();
    }

    private void matched(QueueItem original,QueueItem result) {
        if (result!=null) {
            library.spotify.put(original.cacheKey(),result);
            while (library.spotify.size()>2000) library.spotify.remove(library.spotify.keySet().iterator().next());
            for (var songs:library.playlists.values()) Collections.replaceAll(songs,original,result);
            if (personal) Collections.replaceAll(queue,original,result);
            dirtyMatches++;
        }
        if (dirtyMatches>=10 || (dirtyMatches>0 && !matches.busy())) {
            saveLibrary();
            dirtyMatches=0;
        }
        if (waitingMatch!=generation || !personal) return;
        if (result!=null && result.equals(current())) play(index);
        else if (result==null && original.equals(current())) {
            msg("Tidak ditemukan: "+original.title);
            int next=index+1;
            while (next<queue.size() && matches.failed(queue.get(next))) next++;
            if (next<queue.size()) play(next);
            else stop();
        }
    }

    String playlistInfo(List<QueueItem> songs) {
        int pending=0, failed=0;
        for (var song:songs) if (song.pending()) {
            if (matches.failed(song)) failed++;
            else pending++;
        }
        return songs.size()+" lagu"+(pending>0?" · "+pending+" menunggu":"")
            +(failed>0?" · "+failed+" belum cocok":"");
    }
    String matchStatus(QueueItem item) { return matches.failed(item)?"Ulang":"…"; }

    private void collectSongs(PlaylistImport.Batch batch,Library target,int session) {
        importStatus="";
        if (session!=request || target!=library) {
            msg("Koneksi berubah. Silakan impor ulang.");
            return;
        }
        var items=new ArrayList<QueueItem>();
        for (var song:batch.songs()) {
            var item=new QueueItem(song.title(),song.artist(),null,song.video(),"",0,false);
            items.add(item.pending()?target.spotify.getOrDefault(item.cacheKey(),item):item);
        }
        if (items.isEmpty()) { msg("Playlist kosong."); return; }
        String name=batch.name();
        for (int n=2;target.playlists.containsKey(name);n++) name=batch.name()+" ("+n+")";
        target.playlists.put(name,items);
        if (!writeLibrary()) { target.playlists.remove(name); return; }
        importedName=name;
        msg("Diimpor "+items.size()+" lagu · "+name);
        matches.enqueue(items);
    }

    void lookup(String term,java.util.function.Consumer<List<QueueItem>> callback) {
        if (catalog==null || base==null) { callback.accept(null); return; }
        boolean addon = term.regionMatches(true,0,"muzo:",0,5);
        String query = addon ? term.substring(5).strip() : term;
        if (query.isEmpty()) { callback.accept(List.of()); return; }
        List<QueueItem> matches=new ArrayList<>();
        for (Local track:catalog.tracks)
            if (!addon && track.name.toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT))) matches.add(fromLocal(track));
        String vid=YT_URL.matcher(term).find()?extractVideoId(term):null;
        if (vid!=null) {
            matches.addFirst(new QueueItem(vid,"YouTube",null,vid,"",0,false));
            callback.accept(matches); return;
        }
        if (!canStream()) { callback.accept(matches); return; }
        int version=request;
        var req=HttpRequest.newBuilder(URI.create(base+(addon?"/addon/search?q=":"/youtube?q=")+URLEncoder.encode(query,StandardCharsets.UTF_8)))
            .timeout(Duration.ofSeconds(12)).build();
        http.sendAsync(req,HttpResponse.BodyHandlers.ofString()).whenComplete((res,err)->
            Minecraft.getInstance().execute(()->{
                if (version!=request) { callback.accept(null); return; }
                try {
                    if (err!=null || res.statusCode()!=200) throw new IllegalStateException();
                    for (Video v:gson.fromJson(res.body(),Video[].class)) {
                        if (v!=null && v.video!=null && (addon ? v.video.matches("mz_[a-f0-9]{32}_[A-Za-z0-9_-]{1,100}") : VIDEO_ID.matcher(v.video).matches()))
                            matches.add(fromVideo(v,v.id!=null && !v.id.isBlank()));
                    }
                } catch(RuntimeException e) { if (matches.isEmpty()) { callback.accept(null); return; } }
                callback.accept(matches);
            }));
    }
    private boolean openPanel,openEditor;
    boolean partyEnabled() { return followParty; }
    boolean zonesEnabled() { return auto; }
    boolean radioEnabled() { return radio; }
    boolean global() { return inPartyMode; }
    String mode() { return inPartyMode ? "Party" : area!=null ? "Zona" : "Pribadi"; }
    String notice="";
    long noticeUntil;

    private void loadPreferences(Minecraft mc) {
        preferences = configDir.resolve("otwmusic-" + mc.player.getUUID() + ".properties");
        audio.cache.clear();
        readLibrary();
        Properties prefs = new Properties();
        if (Files.exists(preferences)) {
            try (var input = Files.newInputStream(preferences)) {
                prefs.load(input);
            } catch (Exception e) { msg("Gagal membaca preferensi musik."); }
        }
        followZoneLyrics=Boolean.parseBoolean(prefs.getProperty("followZoneLyrics","true"));
        quality=prefs.getProperty("quality","auto");
        if (!QUALITIES.contains(quality)) quality="auto";
        try { lyricsHud.offsetMs=Long.parseLong(prefs.getProperty("offset","0")); }
        catch (NumberFormatException e) { lyricsHud.offsetMs=0; }
        lyricsHud.enabled=Boolean.parseBoolean(prefs.getProperty("hud","true"));
        sources.load(prefs.getProperty("sources",""),Boolean.parseBoolean(prefs.getProperty("wordsFirst","true")));
        String corner=prefs.getProperty("position",""); // written by 0.10 and older
        if (lyricsHud.looks.fresh && CORNERS.containsKey(corner)) corner(corner);
        auto = Boolean.parseBoolean(prefs.getProperty("zones", "true"));
        followParty = Boolean.parseBoolean(prefs.getProperty("party", "true"));
        radio = Boolean.parseBoolean(prefs.getProperty("radio", "true"));
        personal = false;
    }

    static final Map<String,float[]> CORNERS=new LinkedHashMap<>();
    static {
        CORNERS.put("tl",new float[]{0,0}); CORNERS.put("top",new float[]{.5f,0}); CORNERS.put("tr",new float[]{1,0});
        CORNERS.put("bl",new float[]{0,1}); CORNERS.put("br",new float[]{1,1});
    }
    void corner(String name) {
        float[] at=CORNERS.get(name);
        lyricsHud.looks.style.cardX=at[0];
        lyricsHud.looks.style.cardY=at[1];
    }
    /** The corner the card is in, or an empty text when it was dragged elsewhere. */
    String corner() {
        Style style=lyricsHud.looks.style;
        for (var entry:CORNERS.entrySet()) if (entry.getValue()[0]==style.cardX && entry.getValue()[1]==style.cardY) return entry.getKey();
        return "";
    }

    void savePreferences() {
        if (preferences == null) return;
        Properties prefs = new Properties();
        prefs.setProperty("followZoneLyrics",Boolean.toString(followZoneLyrics));
        prefs.setProperty("quality",quality);
        prefs.setProperty("offset",Long.toString(lyricsHud.offsetMs));
        prefs.setProperty("hud",Boolean.toString(lyricsHud.enabled));
        prefs.setProperty("sources",sources.save());
        prefs.setProperty("wordsFirst",Boolean.toString(sources.wordsFirst));
        prefs.setProperty("party", Boolean.toString(followParty));
        prefs.setProperty("zones", Boolean.toString(auto));
        prefs.setProperty("radio", Boolean.toString(radio));
        try (var output = Files.newOutputStream(preferences)) {
            prefs.store(output, "OTW Music");
        } catch (Exception e) { msg("Preferensi musik hanya berlaku selama sesi ini."); }
    }

    private void beginPersonal() {
        singleSelection=false;
        alternatives=List.of();
        ++search;
        ++partyEpoch;
        ++zoneEpoch;
        personal = true;
        inPartyMode = false;
        area = null;
        audio.spatialGain = 1.0f;
    }

    private void listen(boolean party, boolean join) {
        if (join && personal) stop();
        if (join) {
            ++search;
            personal = false;
        }
        if (party) {
            ++partyEpoch;
            followParty = join;
            partyRevision = -1;
            if (!join && inPartyMode) {
                inPartyMode = false;
                stop();
            }
            if (join) syncPartyQuietly();
        } else {
            ++zoneEpoch;
            auto = join;
            if (!join && area != null) stop();
        }
        savePreferences();
        msg((party ? "Siaran global" : "Musik zona") + (join ? " aktif" : " nonaktif") + " untukmu.");
    }

    <S> void registerCommands(com.mojang.brigadier.CommandDispatcher<S> dispatcher) {
        dispatcher.register(LiteralArgumentBuilder.<S>literal("music")
            .executes(c -> command("panel"))
            .then(RequiredArgumentBuilder.<S,String>argument("action",StringArgumentType.greedyString())
                .executes(c -> command(StringArgumentType.getString(c,"action")))));
    }

    void msg(String text) {
        notice=text.replaceAll("§.","");
        noticeUntil=System.currentTimeMillis()+3500;
        var player = Minecraft.getInstance().player;
        if (player != null && !panelOpen) player.sendSystemMessage(Component.literal("§b[OTW Music] §f" + text));
    }

    void msgComponent(Component component) {
        var player = Minecraft.getInstance().player;
        if (player != null) {
            MutableComponent line = Component.literal("§b[OTW Music] ").append(component);
            player.sendSystemMessage(line);
        }
    }

    private boolean canStream() {
        return catalog != null && Boolean.TRUE.equals(catalog.streaming);
    }

    private String savedAddress;
    private String address() {
        if (savedAddress==null) try {
            savedAddress=Files.exists(urlConfigFile()) ? cleanAddress(Files.readString(urlConfigFile())) : DEFAULT_PUBLIC_URL;
            URI.create(savedAddress+"/lyrics");
        } catch (Exception e) { savedAddress=""; }
        return savedAddress.startsWith("http") ? savedAddress : null;
    }
    private static String cleanAddress(String text) {
        // Windows editors may prefix the URL with a UTF-8 BOM, which strip() leaves in place.
        String url=text.strip().replaceFirst("^\uFEFF","").strip().replaceAll("/+$","");
        return url.isBlank() ? DEFAULT_PUBLIC_URL : url;
    }
    private Path urlConfigFile() {
        return configDir.resolve("otwmusic-url.txt");
    }

    private void load() {
        resetMatches();
        int token = ++request;
        try {
            Path file = urlConfigFile();
            if (Files.notExists(file)) Files.writeString(file, DEFAULT_PUBLIC_URL);
            String url = cleanAddress(Files.readString(file));
            loadFromUrl(url, token, !url.equalsIgnoreCase(LOCAL_FALLBACK_URL));
        } catch (Exception e) { msg("Periksa config/otwmusic-url.txt atau pakai /music url <alamat>"); }
    }

    /** The listener wants to know how loading went. */
    private boolean asked;
    private void loadFromUrl(String url, int token, boolean allowLocalFallback) {
        long sent=System.nanoTime();
        var req = HttpRequest.newBuilder(URI.create(url + "/catalog")).timeout(Duration.ofSeconds(10)).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenApply(res -> {
                if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode());
                observeClock(res,sent);
                Catalog data = gson.fromJson(res.body(), Catalog.class);
                if (data == null || data.tracks() == null || data.areas() == null || data.areas().contains(null) ||
                    data.tracks().stream().anyMatch(t -> t == null || t.id == null || !t.id.matches("[a-f0-9]{64}") || t.name == null))
                    throw new IllegalArgumentException();
                return data;
            }).whenComplete((data, err) -> Minecraft.getInstance().execute(() -> {
                if (request != token) return;
                if (err != null) {
                    if (allowLocalFallback) {
                        loadFromUrl(LOCAL_FALLBACK_URL, token, false);
                        return;
                    }
                    msg("Katalog gagal dimuat (" + url + "). Periksa URL dengan /music url <alamat> lalu /music reload.");
                    return;
                }
                stop();
                base = url;
                zoneKey=null;
                if (preferences!=null) try { zoneKey=ZoneMix.key(preferences,base,false); }
                catch (java.io.IOException e) { msg("Kunci host zona tidak bisa dibaca."); }
                Covers.addonBase = url;
                catalog = data;
                if (canStream()) for (var songs:library.playlists.values()) matches.enqueue(songs);
                zones = List.copyOf(data.areas);
                partyRevision = -1;
                partyVideoId = "";
                inPartyMode = false;
                // Only someone who has never played a song needs to be told about the menu.
                if (asked) msg("Katalog dimuat: " + data.tracks.size() + " lagu lokal, " + zones.size() + " zona.");
                else if (library.recent.isEmpty()) msg("Ketik §e/music §funtuk membuka musik.");
                asked = false;
                syncPartyQuietly();
            }));
    }

    private void syncZonesQuietly() {
        if (base == null || catalog == null || zoneSyncInFlight) return;
        zoneSyncInFlight = true;
        long sent=System.nanoTime();
        int version=request, revision=zoneRevision;
        var req = HttpRequest.newBuilder(URI.create(base + "/zones")).header("Cache-Control","no-cache").timeout(Duration.ofSeconds(3)).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) ->
            Minecraft.getInstance().execute(() -> {
                zoneSyncInFlight = false;
                if (revision!=zoneRevision || version != request || err != null || res.statusCode() != 200) return;
                try {
                    observeClock(res,sent);
                    Area[] arr = gson.fromJson(res.body(), Area[].class);
                    if (arr != null) {
                        List<Area> fresh = Arrays.stream(arr).filter(Objects::nonNull).toList();
                        if (!fresh.equals(zones)) {
                            zones = fresh;
                        }
                    }
                } catch (RuntimeException ignored) {}
            }));
    }

    private void syncPartyQuietly() {
        if (!followParty || personal || base == null || catalog == null || partySyncInFlight) return;
        partySyncInFlight = true;
        int version = request, epoch = partyEpoch;
        long sent=System.nanoTime();
        var req = HttpRequest.newBuilder(URI.create(base + "/party")).header("Cache-Control","no-cache").timeout(Duration.ofSeconds(3)).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) ->
            Minecraft.getInstance().execute(() -> {
                partySyncInFlight = false;
                if (epoch != partyEpoch || version != request || err != null || res.statusCode() != 200) return;
                try {
                    PartySnapshot snap = gson.fromJson(res.body(), PartySnapshot.class);
                    if (snap != null) {
                        long latency=Math.clamp((System.nanoTime()-sent)/2000000,0L,500L);
                        if (snap.active && !snap.paused) snap=new PartySnapshot(snap.revision,true,false,snap.host,
                            snap.index,snap.queueCount,snap.radio,snap.track,snap.positionMs+latency);
                        applyPartySnapshot(snap);
                    }
                } catch (RuntimeException ignored) {}
            }));
    }

    private void applyPartySnapshot(PartySnapshot snap) {
        if (!followParty || personal) return;
        if (snap.revision==partyRevision && !inPartyMode) return;
        boolean changed=snap.revision!=partyRevision;
        if (!changed && (snap.paused || (!audio.playing && !audio.buffering &&
                (partyRetryAt==0 || System.nanoTime()<partyRetryAt)))) return;
        if (changed) partyRetryAt=0;
        boolean wasParty = inPartyMode;
        String prevVid = partyVideoId;
        partyRevision = snap.revision;
        partyHost = nonNull(snap.host);

        if (!snap.active || snap.track == null || snap.track.video == null || snap.track.video.isBlank()) {
            partyVideoId = "";
            if (wasParty) {
                inPartyMode = false;
                stop();
                msg("§7[Server] Musik global dihentikan" + (!partyHost.isBlank() ? " oleh §e" + partyHost : "") + "§7.");
            }
            return;
        }

        inPartyMode = true;
        PartyTrack pt = snap.track;
        String vid = pt.video;
        String title = pt.title != null && !pt.title.isBlank() ? pt.title : vid;
        String artist = nonNull(pt.artist);
        String dur = nonNull(pt.duration);
        int durSec = pt.durationSec > 0 ? pt.durationSec : parseDurationSec(dur);

        // Position advances even when the revision stays unchanged.
        if (wasParty && vid.equals(prevVid) && (audio.playing || audio.buffering)) {
            if (!snap.paused && !pt.live && drifting(snap.positionMs)) {
                play(0,Math.max(0L,snap.positionMs),true);
                return;
            }
            if (changed && snap.paused != audio.paused) {
                audio.setPaused(snap.paused);
                msg(snap.paused
                    ? "§7[Server] Musik global dijeda oleh §e" + partyHost
                    : "§7[Server] Musik global dilanjutkan oleh §e" + partyHost);
            }
            return;
        }

        partyVideoId = vid;
        area = null;
        audio.spatialGain = 1.0f;
        queue = new ArrayList<>(List.of(new QueueItem(title, artist, null, vid, dur, durSec, pt.live)));
        index = 0;

        if (snap.paused) {
            ++generation;
            audio.stop();
            show(queue.getFirst(),generation);
            return;
        }

        long posMs = Math.max(0L, snap.positionMs);
        String who = partyHost.isBlank() ? "Server" : partyHost;
        // Said once, because the music starts by itself. The songs after it change silently.
        if (!wasParty) msg("Musik server dari §e" + who + "§f. Berhenti dengan §e/music party leave§f.");
        play(0, posMs, true);
    }

    AutoUpdater updater; // null in tests
    boolean panelOpen;

    private void updateCommand(String arg) {
        if (updater==null) return;
        if (arg.equals("on") || arg.equals("off")) {
            try {
                updater.enable(arg.equals("on"));
                msg("Update otomatis " + (arg.equals("on") ? "aktif." : "nonaktif."));
            } catch (java.io.IOException e) { msg("Gagal menyimpan config/otwmusic-update.txt"); }
        } else updater.check(text -> Minecraft.getInstance().execute(() -> msg(text)));
    }

    void tick(Minecraft mc) {
        if (updater!=null) {
            updater.poll();
            if (mc.player!=null && updater.announce())
                msg("Versi §a" + updater.ready() + "§f sudah siap. Buka ulang Minecraft untuk memakainya.");
        }
        if (openPanel || openEditor) {
            boolean editor=openEditor;
            openPanel=openEditor=false;
            if (mc.player!=null) mc.gui.setScreen(editor ? new HudEditor(this,null) : new MusicPanel(this));
        }
        media.tick(mc.player!=null);
        keys.tick(mc);
        lyricsHud.tick(mc);
        Postcard.tick(this,mc);
        remember(lyricsHud.playing());
        if (mc.player == null || mc.level == null || mc.getCurrentServer() == null) {
            if (connected) {
                resetMatches();
                ++request;
                stop();
                audio.cache.clear();
                catalog = null;
                zones = List.of();
                partyRevision = -1;
                partyVideoId = "";
                inPartyMode = false;
                connected = false;
            }
            return;
        }
        // Individual player volume: follows each player's own Minecraft Master * Jukebox/Records volume!
        audio.clientVolume = mc.options.getFinalSoundSourceVolume(SoundSource.RECORDS);

        if (!connected) { connected = true; loadPreferences(mc); load(); }
        Track.frames(mc.getFps());
        if (catalog == null) return;
        ++ticks;
        if (ticks % (inPartyMode?7:11) == 0) syncPartyQuietly();
        if (ticks % (area!=null && auto && !personal && !inPartyMode?9:60) == 0) syncZonesQuietly();
        if (personal || inPartyMode || !auto) return;
        if (ticks%4!=0 && (area==null || !timedZone())) return;

        String host = mc.getCurrentServer().ip;
        String dim = mc.level.dimension().identifier().toString();
        double px = mc.player.getX(), pz = mc.player.getZ();

        Area next = zones.stream()
            .filter(a -> a.contains(host, dim, px, pz))
            .min(Comparator.comparingDouble(a -> a.distanceFromCenter(px, pz)))
            .orElse(null);

        if (next!=null && area!=null && !Objects.equals(next.mix,area.mix) && next.equals(area.withMix(next.mix))) {
            applyMix(next);
        }
        if (Objects.equals(next, area)) {
            if (area != null) {
                audio.spatialGain = area.gain(px, pz);
                if (timedZone() && !audio.paused) syncZonePlayer(false);
            } else {
                audio.spatialGain = 1.0f;
            }
            return;
        }

        Area previous = area;
        // A single-track zone can gain its recommendations a few seconds later.
        // Replace the queue without restarting the already audible first track.
        if (next!=null && previous!=null && Objects.equals(previous.name,next.name)
                && (audio.playing || audio.buffering) && current()!=null && current().isStream()) {
            List<QueueItem> refreshed=buildZoneQueue(next);
            if (adoptSchedule(next,refreshed,System.currentTimeMillis()+serverOffset)) {
                audio.spatialGain=area.gain(px,pz);
                return;
            }
        }
        stop();
        area = next;
        provisionalStart=System.currentTimeMillis()+serverOffset;

        if (area == null) {
            if (previous != null) {
                msg("§7Keluar dari area §e" + previous.displayName() + " §7— musik berhenti.");
            }
            return;
        }

        List<QueueItem> list = buildZoneQueue(area);
        if (!list.isEmpty()) {
            audio.spatialGain = area.gain(px, pz);
            msg("§d♫ Memasuki area §e" + area.displayName() + " §7(" + area.sizeLabel() + ")");
            queue = list;
            if (timedZone()) syncZonePlayer(true);
            else play(0);
        }
    }

    boolean adoptSchedule(Area fresh,List<QueueItem> songs,long now) {
        if (fresh.startedAtMs<=0 || songs.isEmpty() || current()==null) return false;
        ZoneCursor cursor=zoneCursor(songs,now,fresh.startedAtMs);
        if (!Objects.equals(current().videoId,songs.get(cursor.index).videoId)) return false;
        applyMix(fresh);
        queue=new ArrayList<>(songs);
        index=cursor.index;
        return true;
    }

    private List<QueueItem> buildZoneQueue(Area zone) {
        var list = new ArrayList<QueueItem>();
        if (zone.folder != null && !zone.folder.isBlank() && catalog != null) {
            for (Local t : catalog.tracks) {
                if (t.name.startsWith(zone.folder + "/")) {
                    list.add(fromLocal(t));
                }
            }
        }
        if (list.isEmpty() && canStream() && zone.youtube != null) {
            for (int i = 0; i < zone.youtube.size(); i++) {
                String vid = zone.youtube.get(i);
                if (vid == null || !VIDEO_ID.matcher(vid).matches()) continue;
                if (zone.zoneTracks!=null && i<zone.zoneTracks.size()) {
                    Video meta=zone.zoneTracks.get(i);
                    if (meta!=null && vid.equals(meta.video)) {
                        list.add(fromVideo(meta,false));
                        continue;
                    }
                }
                String title = (i == 0 && zone.title != null && !zone.title.isBlank()) ? zone.title : ("Area " + zone.displayName());
                String artist = (i == 0 && zone.artist != null) ? zone.artist : "";
                String dur = (i == 0 && zone.duration != null) ? zone.duration : "";
                list.add(new QueueItem(title, artist, null, vid, dur, parseDurationSec(dur), false));
            }
        }
        return list;
    }

    private void stop() {
        singleSelection=false;
        waitingNext=false;
        loadingRadio=-1;
        alternatives=List.of();
        ++generation;
        audio.stop();
        audio.spatialGain = 1.0f;
        lyricsHud.clear();
        queue = new ArrayList<>();
        area = null;
    }

    /** Songs whose Opus could not be played here. */
    private final Set<String> mp3Only = new HashSet<>();
    private int resumeTries;
    private boolean resuming;

    /** Milliseconds to wait before reconnecting, or -1 after three attempts without progress. */
    long resumeDelay(long progressMs) {
        if (progressMs>=10000) resumeTries=0;
        return resumeTries>=3 ? -1 : 1000L<<resumeTries++;
    }

    private void resumeLater(int token, long atMs, long delay) {
        audio.buffering=true;
        java.util.concurrent.CompletableFuture.delayedExecutor(delay,java.util.concurrent.TimeUnit.MILLISECONDS)
            .execute(() -> Minecraft.getInstance().execute(() -> {
                if (generation!=token) return;
                boolean paused=audio.paused;
                resuming=true;
                play(index,atMs,false);
                if (paused) audio.setPaused(true);
            }));
    }

    /** Whether this listener may move through the song. Party and zones follow the clock of the server. */
    boolean canSeek() {
        return !inPartyMode && !inZone() && current()!=null && !current().live && current().durationSec>0 && (audio.playing || audio.buffering);
    }
    void seek(long ms) {
        if (!canSeek()) return;
        boolean paused=audio.paused;
        resumeTries=0;
        resuming=true;
        play(index,Math.clamp(ms,0,Math.max(0,current().durationSec*1000L-1000)),false);
        if (paused) audio.setPaused(true);
    }

    private void play(int position) {
        play(position, 0L, false);
    }

    private void play(int position, long startMs, boolean isParty) {
        boolean resumed=resuming;
        resuming=false;
        if (!resumed) resumeTries=0;
        if (queue.isEmpty()) { msg("Antrean kosong."); return; }
        index = Math.floorMod(position, queue.size());
        QueueItem song = queue.get(index);
        int token = ++generation;
        partyRetryAt=0;
        waitingNext=false;
        loadingRadio=-1;
        waitingMatch=-1;
        if (song.pending()) {
            audio.stop();
            lyricsHud.clear();
            if (!personal || !canStream()) { msg("Katalog musik belum tersedia."); return; }
            waitingMatch=token;
            msg("Mencocokkan "+song.title+"…");
            matches.prioritize(song);
            return;
        }
        boolean shared = song.isStream() && !song.live && (isParty || timedZone());
        if (shared) lastCorrection=System.nanoTime()/1000000;
        long from = song.isStream() && !song.live && startMs>=1500 ? Math.min(startMs,36000000L) : 0;
        boolean upgrade = personal && !isParty && song.isStream() && !song.muzo() && !song.live
            && !resumed && !mp3Only.contains(song.videoId)
            && (quality.equals("auto") || quality.equals("lossless"));
        String alternative=upgrade ? base+"/stream/"+song.videoId+"?auto=1&only=flac&title="
            +URLEncoder.encode(nonNull(song.title),StandardCharsets.UTF_8)
            +"&artist="+URLEncoder.encode(nonNull(song.artist),StandardCharsets.UTF_8)
            +"&dur="+song.durationSec : null;
        String endpoint;
        if (song.muzo()) {
            endpoint = base + "/addon/stream/" + song.videoId;
            alternative = endpoint;
        } else if (song.isStream()) {
            endpoint = base + "/stream/" + song.videoId + "?q=" + preset() +
                (song.live || mp3Only.contains(song.videoId) ? "" : "&fmt=opus") +
                (from > 0 ? "&start_ms=" + from : "");
        } else {
            endpoint = base + "/audio/" + song.localId;
        }
        show(song,token);
        if (personal && singleSelection && radio && upNext()==null && !song.live) {
            loadRadio(song.videoId,token);
        }
        audio.start(endpoint, alternative, song.muzo() || quality.equals("lossless"), from,
            shared || !song.isStream() && startMs>0 ? startMs : -1, // the server sends its own files from the start
            () -> Minecraft.getInstance().execute(() -> {
                if (generation!=token) return;
                if (library.recent.isEmpty() || !song.equals(library.recent.getFirst())) {
                    library.recent.remove(song);
                    library.recent.addFirst(song);
                    if (library.recent.size()>40) library.recent.removeLast();
                    saveLibrary();
                }
            }),
            () -> Minecraft.getInstance().execute(() -> {
                if (generation != token) return;
                if (isParty) {
                    partyRetryAt=System.nanoTime()+2500000000L;
                    syncPartyQuietly();
                } else if (timedZone()) {
                    ZoneCursor cursor=zoneTime();
                    long left=queue.get(index).durationSec*1000L-cursor.offset;
                    zoneRetryAt=System.nanoTime()+(left<2000?left:3500)*1000000L;
                    if (cursor.index!=index) syncZonePlayer(false);
                } else if (personal) {
                    advancePersonal(false);
                } else {
                    play(index + 1);
                }
            }),
            (heardMs, cause) -> Minecraft.getInstance().execute(() -> {
                if (generation == token) {
                    LOG.warn("{} berhenti di {} ms: {}", song.isStream() ? song.videoId : song.localId, heardMs, cause.toString());
                    if (upgrade && "Muzo".equals(audio.streamClient)) {
                        msg("§eFLAC terputus, melanjutkan dari sumber awal…");
                        resumeLater(token,heardMs,0);
                        return;
                    }
                    boolean damaged=cause instanceof Sound.Damaged && song.isStream() && !song.muzo() && mp3Only.add(song.videoId);
                    boolean refused=cause instanceof Audio.Refused, synced=isParty || timedZone();
                    if (isParty) partyRetryAt=System.nanoTime()+(refused?30000:2500)*1000000L;
                    if (timedZone()) zoneRetryAt=System.nanoTime()+(refused?30000:3500)*1000000L;
                    if (!refused && !synced && song.isStream()) {
                        long delay=resumeDelay(heardMs-from);
                        if (delay>=0) {
                            if (resumeTries==1 && !damaged) msg("§eStream terputus, menyambung lagi…");
                            resumeLater(token,heardMs,delay);
                            return;
                        }
                    }
                    lyricsHud.clear();
                    if (synced && !refused) { msg("§eStream terputus, menyambung lagi…"); return; }
                    msg("§cGagal memutar " + (song.isStream() ? "stream" : "MP3") + (isParty ? " server." : ". Coba /music next."));
                }
            }));
    }

    /** Follows the player as long as the song with this token is the last one started. */
    private Track.Clock clock(int token) {
        return new Track.Clock() {
            public long ms() { return audio.elapsedMs(); }
            public boolean paused() { return audio.paused; }
            public boolean waiting() { return audio.buffering; }
            public boolean on() { return generation==token && (audio.playing || audio.buffering); }
            public float level() { return audio.level(); }
            public BeatDetector.Pulse pulse() { return audio.pulse(); }
        };
    }
    private void show(QueueItem song,int token) {
        String key=song.isStream() ? song.videoId : "local:"+song.localId;
        var track=new Track(key,song.title,song.artist,song.videoId,song.durationSec*1000L,song.live,clock(token));
        lyricsHud.play(track);
        if (song.live) track.lyrics(null);
        else lyrics(track,song.videoId);
    }
    private String origin(Track track) {
        if (track==media.track()) return media.app();
        return inPartyMode ? "Party" : inZone() ? "Zona "+zoneName() : "";
    }

    // Zone edits use a separate client so redirects can never forward the host credential.
    private final HttpClient zoneHttp=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String zoneKey;
    private boolean followZoneLyrics=true;
    private record ZoneEdit(int session,Area target,Map<String,Object> changes,HttpRequest request) {}
    private final Deque<ZoneEdit> edits=new ArrayDeque<>();

    private boolean owns(Area z) {
        return z!=null && z.mix!=null && zoneKey!=null && ZoneMix.digest(zoneKey).equals(z.mix.owner());
    }
    boolean zoneHost() { return inZone() && owns(area); }
    boolean hasMix() { return inZone() && area.mix!=null; }
    boolean followsZoneLyrics() { return followZoneLyrics; }
    boolean zoneSong(Track t) {
        return hasMix() && lyricsHud.internal(t) && !t.live && area.youtube!=null && area.youtube.contains(t.key);
    }
    boolean sharing(Track t) { return zoneSong(t) && followZoneLyrics && zoneHost(); }
    private ZoneMix.Correction correction(Track t) {
        return followZoneLyrics && zoneSong(t) ? area.mix.forSong(t.key) : ZoneMix.EMPTY;
    }
    boolean pasted(Track t) {
        if (zoneSong(t) && followZoneLyrics && (zoneHost() || correction(t).source()!=null))
            return correction(t).paste()!=null;
        return library.lyrics.containsKey(t.key);
    }
    void followZoneLyrics(boolean on) {
        followZoneLyrics=on;
        savePreferences();
        Track t=lyricsHud.playing();
        if (zoneSong(t)) again(t);
        msg(on?"Mengikuti lirik zona.":"Lirik pribadi aktif.");
    }
    private void personalEdit(Track t) {
        if (followZoneLyrics && zoneSong(t) && !zoneHost()) {
            followZoneLyrics=false;
            savePreferences();
            msg("Lirik pribadi aktif. Aktifkan lagi lirik zona untuk mengikuti host.");
        }
    }
    void applyMix(Area fresh) {
        Track t=lyricsHud.playing();
        var before=correction(t);
        area=fresh;
        var after=correction(t);
        if (!before.sameWords(after)) again(t);
        else if (!Objects.equals(before.offset(),after.offset()))
            t.offsetMs=after.offset()!=null ? after.offset() : library.offsets.getOrDefault(t.key,0L);
    }
    private boolean sameSession(Area target) {
        return inZone() && target.startedAtMs==area.startedAtMs && Objects.equals(target.name,area.name);
    }
    int zoneVolume() {
        if (!hasMix()) return 100;
        int value=area.zoneVolume();
        for (ZoneEdit edit:edits) if (sameSession(edit.target) && edit.changes.get("volume") instanceof Integer v) value=v;
        return value;
    }
    long shownOffset(Track t) {
        long value=t.offsetMs;
        if (sharing(t)) for (ZoneEdit edit:edits)
            if (sameSession(edit.target) && t.key.equals(edit.changes.get("song")) && edit.changes.get("offset") instanceof Long ms) value=ms;
        return value;
    }
    void zoneVolume(int value) {
        if (value<0 || value>100) { msg("Volume zona harus 0 sampai 100."); return; }
        editZone(Map.of("volume",value));
    }
    private void editZone(Map<String,Object> changes) {
        if (!zoneHost()) { msg("Hanya host zona yang bisa mengubahnya."); return; }
        if (edits.size()>=40) { msg("Tunggu perubahan sebelumnya tersimpan."); return; }
        var data=new LinkedHashMap<>(changes);
        data.put("name",area.name);
        data.put("startedAtMs",area.startedAtMs);
        var req=HttpRequest.newBuilder(URI.create(base+"/zones/control"))
            .timeout(Duration.ofSeconds(7)).header("Content-Type","application/json")
            .header("X-OTW-Zone-Key",zoneKey).POST(HttpRequest.BodyPublishers.ofString(gson.toJson(data))).build();
        edits.add(new ZoneEdit(request,area,changes,req));
        if (edits.size()==1) sendEdit();
    }
    private void sendEdit() {
        while (!edits.isEmpty() && (edits.getFirst().session!=request || !sameSession(edits.getFirst().target))) edits.removeFirst();
        if (edits.isEmpty()) return;
        var edit=edits.getFirst();
        zoneHttp.sendAsync(edit.request,HttpResponse.BodyHandlers.ofString()).whenComplete((res,err)->
            Minecraft.getInstance().execute(()->{
                edits.removeFirst();
                if (edit.session==request && sameSession(edit.target)) {
                    ZoneResponse result=null;
                    if (err==null) try { result=gson.fromJson(res.body(),ZoneResponse.class); } catch (RuntimeException ignored) {}
                    if (result!=null && Boolean.TRUE.equals(result.ok) && result.zone!=null && sameSession(result.zone)) {
                        ++zoneRevision;
                        Area fresh=result.zone;
                        zones=zones.stream().map(z->sameSession(z)?fresh:z).toList();
                        applyMix(fresh);
                        if (edits.isEmpty()) msg(edit.changes.containsKey("volume")?"Volume zona "+fresh.zoneVolume()+"%":"Lirik zona diperbarui.");
                    } else msg("Perubahan zona gagal. "+(result!=null && result.error!=null?result.error:"Coba lagi."));
                }
                sendEdit();
            }));
    }

    // Lyrics -------------------------------------------------------------------

    private final Map<String,LyricsHud.Payload> known=new LinkedHashMap<>(32,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,LyricsHud.Payload> e) { return size()>40; }
    };
    /** The sources for all songs. A song can have one of its own. */
    final LyricSource.Choice sources=new LyricSource.Choice();
    LyricSource picked(Track track) {
        var cue=correction(track);
        return LyricSource.of(cue.source()!=null ? cue.source() : library.sources.get(track.key));
    }
    /** Lyrics from one source for this song only. Null stands for automatic. */
    void pick(Track track,LyricSource source) {
        if (sharing(track)) {
            editZone(Map.of("song",track.key,"source",source==null?"auto":source.id));
            return;
        }
        personalEdit(track);
        library.sources.remove(track.key);
        if (source!=null) library.sources.put(track.key,source.id);
        while (library.sources.size()>500) library.sources.remove(library.sources.keySet().iterator().next());
        library.lyrics.remove(track.key);
        saveLibrary();
        known.remove(track.key);
        again(track);
    }
    /** After a change of the sources for all songs. */
    void sourcesChanged() {
        known.clear();
        Track track=lyricsHud.playing();
        if (track!=null && !track.live && picked(track)==null && !library.lyrics.containsKey(track.key)) again(track);
    }
    private void again(Track track) {
        if (correction(track).alternative()==null) others=null;
        track.loading=true;
        track.source="";
        track.lines=List.of();
        lyrics(track,video(track));
    }
    private static String video(Track track) { return track.key.matches("[A-Za-z0-9_-]{11}") ? track.key : null; }
    /** The address that tells the server which song is meant, or null without a server. */
    private StringBuilder about(String path,Track track,String video) {
        String url=base!=null ? base : address();
        if (url==null) return null;
        var qs=new StringBuilder(url).append(path).append('?');
        if (video!=null && !video.isBlank()) qs.append("v=").append(URLEncoder.encode(video,StandardCharsets.UTF_8)).append("&");
        qs.append("title=").append(URLEncoder.encode(track.title,StandardCharsets.UTF_8));
        if (!track.artist.isBlank()) qs.append("&artist=").append(URLEncoder.encode(track.artist,StandardCharsets.UTF_8));
        if (track.durationMs>0) qs.append("&dur=").append(track.durationMs/1000);
        return qs;
    }
    private record Has(String id,String kind) {}
    /** What every source has for this song: word, line, plain or none. Null when the server does not say. */
    void check(Track track,java.util.function.Consumer<Map<String,String>> use) {
        var qs=about("/lyrics/sources",track,video(track));
        if (qs==null) { use.accept(null); return; }
        var req=HttpRequest.newBuilder(URI.create(qs.toString())).timeout(Duration.ofSeconds(15)).build();
        http.sendAsync(req,HttpResponse.BodyHandlers.ofString()).whenComplete((res,err)->
            Minecraft.getInstance().execute(()->{
                Map<String,String> kinds=null;
                if (err==null && res.statusCode()==200) try {
                    var all=new HashMap<String,String>();
                    for (Has one:gson.fromJson(res.body(),Has[].class)) if (one!=null && one.id!=null && one.kind!=null) all.put(one.id,one.kind);
                    kinds=all;
                } catch (RuntimeException ignored) {}
                use.accept(kinds);
            }));
    }
    /** Finds the lyrics of a song: pasted by the listener, seen before, or from the music server. */
    void lyrics(Track track,String video) {
        int asked=++track.asked;
        var cue=correction(track);
        track.offsetMs=cue.offset()!=null ? cue.offset() : library.offsets.getOrDefault(track.key,0L);
        if (cue.source()!=null) {
            zoneWords(track,asked,cue);
            return;
        }
        String own=library.lyrics.get(track.key);
        var payload=own==null ? known.get(track.key) : Track.parse(own,"Lirikmu");
        if (payload!=null) { track.lyrics(payload); return; }
        var qs=about("/lyrics",track,video);
        if (qs==null) { track.lyrics(null); return; }
        var source=picked(track);
        qs.append(source==null ? sources.query() : "&sources="+source.id);
        var req=HttpRequest.newBuilder(URI.create(qs.toString())).timeout(Duration.ofSeconds(12)).build();
        http.sendAsync(req,HttpResponse.BodyHandlers.ofString()).whenComplete((res,err)->
            Minecraft.getInstance().execute(()->{
                if (!track.loading || track.asked!=asked) return; // pasted or asked again in the meantime
                LyricsHud.Payload found=null;
                if (err==null && res.statusCode()==200) try { found=gson.fromJson(res.body(),LyricsHud.Payload.class); }
                catch (RuntimeException ignored) {}
                track.lyrics(found);
                if (!track.lines.isEmpty()) known.put(track.key,found);
            }));
    }
    /** Null stands for no lyrics. */
    void pasteLyrics(Track track,String text) {
        var payload=text==null ? null : Track.parse(text.length()>40000?text.substring(0,40000):text,"Lirikmu");
        if (text!=null && payload==null) { msg("Papan klip tidak berisi lirik."); return; }
        if (sharing(track)) {
            if (text!=null && text.length()>40000) { msg("Teks zona maksimal 40.000 karakter."); return; }
            editZone(text==null ? Map.of("song",track.key,"source","auto") :
                Map.of("song",track.key,"source","paste","text",text));
            return;
        }
        personalEdit(track);
        track.offsetMs=library.offsets.getOrDefault(track.key,0L);
        library.lyrics.remove(track.key);
        others=null;
        if (payload==null) {
            again(track);
            msg("Memakai lirik otomatis lagi.");
        } else {
            library.lyrics.put(track.key,text.length()>40000?text.substring(0,40000):text);
            while (library.lyrics.size()>60) library.lyrics.remove(library.lyrics.keySet().iterator().next());
            track.lyrics(payload);
            msg(payload.synced()?"Lirikmu dipakai untuk lagu ini.":"Lirikmu dipakai, tanpa waktu per baris.");
        }
        saveLibrary();
    }
    private record Other(long id,String trackName,String artistName,Double duration,String plainLyrics,String syncedLyrics) {
        LyricsHud.Payload payload() {
            return Track.parse(syncedLyrics!=null && !syncedLyrics.isBlank() ? syncedLyrics : plainLyrics,"LRCLIB");
        }
    }
    private record Choice(long id,LyricsHud.Payload payload) {}
    private record ZoneText(String text) {}
    private URI alternativesUrl(Track track) {
        String artist=track.artist.replaceAll(" - Topic$","");
        return URI.create("https://lrclib.net/api/search?q="+
            URLEncoder.encode((plainTitle(track.title)+" "+artist).strip(),StandardCharsets.UTF_8));
    }
    private void zoneWords(Track track,int asked,ZoneMix.Correction cue) {
        URI uri;
        if (cue.paste()!=null) {
            uri=URI.create(base+"/zones/text?name="+URLEncoder.encode(area.name,StandardCharsets.UTF_8)
                +"&song="+URLEncoder.encode(track.key,StandardCharsets.UTF_8)+"&paste="+URLEncoder.encode(cue.paste(),StandardCharsets.UTF_8));
        } else if (cue.alternative()!=null) {
            if (track.key.equals(others)) for (Choice c:choices) if (c.id==cue.alternative()) {
                track.lyrics(c.payload); return;
            }
            uri=alternativesUrl(track);
        } else {
            var source=LyricSource.of(cue.source());
            if (source==null) { track.lyrics(null); return; }
            uri=URI.create(about("/lyrics",track,video(track))+"&sources="+source.id+"&words=1");
        }
        var req=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).build();
        http.sendAsync(req,HttpResponse.BodyHandlers.ofString()).whenComplete((res,err)->
            Minecraft.getInstance().execute(()->{
                if (track.asked!=asked || !zoneSong(track) || !track.loading) return;
                LyricsHud.Payload found=null;
                if (err==null && res.statusCode()==200) try {
                    if (cue.paste()!=null) found=Track.parse(gson.fromJson(res.body(),ZoneText.class).text,"Zona");
                    else if (cue.alternative()!=null) {
                        for (Other o:gson.fromJson(res.body(),Other[].class))
                            if (o!=null && o.id==cue.alternative()) { found=o.payload(); break; }
                    } else found=gson.fromJson(res.body(),LyricsHud.Payload.class);
                } catch (RuntimeException ignored) {}
                track.lyrics(found);
                if (track.lines.isEmpty()) msg("Lirik zona tidak tersedia. Coba sumber lain atau pakai lirik pribadi.");
            }));
    }
    private String others,searching;
    private List<Choice> choices=List.of();
    private int choice;
    /** Steps through what LRCLIB has for this title, for songs with the wrong lyrics. */
    void otherLyrics(Track track) {
        if (track.key.equals(others)) { nextChoice(track); return; }
        if (track.key.equals(searching)) return;
        searching=track.key;
        msg("Mencari lirik lain…");
        int asked=track.asked;
        boolean forZone=sharing(track);
        var req=HttpRequest.newBuilder(alternativesUrl(track)).timeout(Duration.ofSeconds(15)).build();
        http.sendAsync(req,HttpResponse.BodyHandlers.ofString()).whenComplete((res,err)->
            Minecraft.getInstance().execute(()->{
                searching=null;
                if (track.asked!=asked || track!=lyricsHud.playing() || sharing(track)!=forZone) return;
                var list=new ArrayList<Choice>();
                if (err==null && res.statusCode()==200) try {
                    var all=new ArrayList<>(Arrays.asList(gson.fromJson(res.body(),Other[].class)));
                    all.removeIf(Objects::isNull);
                    // Timed lyrics for the same length first.
                    double seconds=track.durationMs/1000.;
                    all.sort(Comparator.comparingDouble(o->(o.syncedLyrics==null||o.syncedLyrics.isBlank()?10000:0)
                        +(seconds<=0||o.duration==null?0:Math.abs(o.duration-seconds))));
                    var seen=new HashSet<String>();
                    for (Other other:all) {
                        boolean timed=other.syncedLyrics!=null && !other.syncedLyrics.isBlank();
                        String text=timed ? other.syncedLyrics : other.plainLyrics;
                        var payload=other.payload();
                        if (payload!=null && seen.add(text.strip())) list.add(new Choice(other.id,payload));
                        if (list.size()==12) break;
                    }
                } catch (RuntimeException ignored) {}
                if (list.isEmpty()) { msg(err!=null || res.statusCode()!=200 ? "LRCLIB tidak bisa dihubungi." : "Tidak ada lirik lain."); return; }
                others=track.key;
                choices=list;
                choice=-1;
                nextChoice(track);
            }));
    }
    private void nextChoice(Track track) {
        choice=(choice+1)%choices.size();
        var chosen=choices.get(choice);
        if (sharing(track)) {
            if (chosen.id<=0) { msg("Versi lirik ini tidak punya ID."); return; }
            editZone(Map.of("song",track.key,"source","alternative","alternative",chosen.id));
            return;
        }
        personalEdit(track);
        var selected=chosen.payload;
        var payload=new LyricsHud.Payload(selected.source(),selected.synced(),selected.lines(),"lrclib",chosen.id);
        track.offsetMs=library.offsets.getOrDefault(track.key,0L);
        library.lyrics.remove(track.key);
        track.lyrics(payload);
        known.put(track.key,payload);
        msg("Lirik "+(choice+1)+" dari "+choices.size()+(payload.synced()?"":" (tanpa waktu)"));
    }
    static String plainTitle(String title) {
        String plain=title.replaceAll("(?i)[(\\[][^)\\]]*(official|video|audio|lyric|lirik|visuali[sz]er|remaster|mv|hd)[^)\\]]*[)\\]]","").strip();
        return plain.isEmpty() ? title : plain;
    }
    /** For one song only. */
    void shiftSong(Track track,long ms) {
        if (sharing(track)) {
            editZone(Map.of("song",track.key,"offset",Math.clamp(ms,-99999L,99999L)));
            return;
        }
        boolean wasFollowing=followZoneLyrics && zoneSong(track);
        personalEdit(track);
        track.offsetMs=Math.clamp(ms,-99999L,99999L);
        library.offsets.remove(track.key);
        if (track.offsetMs!=0) library.offsets.put(track.key,track.offsetMs);
        while (library.offsets.size()>500) library.offsets.remove(library.offsets.keySet().iterator().next());
        saveLibrary();
        if (wasFollowing) again(track);
    }
    void keep(Track track,String text) {
        if (library.kept.removeIf(line->line.text.equals(text) && line.title.equals(track.title))) { saveLibrary(); return; }
        library.kept.addFirst(new Kept(text,track.title,track.artist,track.cover,System.currentTimeMillis()));
        while (library.kept.size()>200) library.kept.removeLast();
        saveLibrary();
        msg("Baris disimpan di Musikku.");
    }
    boolean kept(Track track,String text) {
        for (Kept line:library.kept) if (line.text.equals(text) && line.title.equals(track.title)) return true;
        return false;
    }

    // History ------------------------------------------------------------------

    private String heard="";
    private long heardMs,heardAt,unsavedMs;
    /** A song counts after fifteen seconds. Called every tick. */
    private void remember(Track track) {
        long now=System.nanoTime()/1000000, passed=Math.min(1000,now-heardAt);
        heardAt=now;
        if (track==null || !lyricsHud.looks.style.songHistory || track.clock.paused() || track.clock.waiting()) return;
        if (!track.key.equals(heard)) { heard=track.key; heardMs=0; }
        boolean counted=heardMs>=15000;
        heardMs+=passed;
        if (heardMs<15000) return;
        Play play=library.plays.get(track.key);
        if (play==null) library.plays.put(track.key,play=new Play());
        if (!counted) {
            play.title=track.title; play.artist=track.artist; play.video=track.cover;
            play.count++;
            play.ms+=heardMs-passed;
            play.last=System.currentTimeMillis();
            if (library.plays.size()>1000) library.plays.entrySet().stream()
                .min(Comparator.comparingLong(entry->entry.getValue().last)).ifPresent(oldest->library.plays.remove(oldest.getKey()));
            unsavedMs=60000;
        }
        play.ms+=passed;
        unsavedMs+=passed;
        if (unsavedMs>=60000) { unsavedMs=0; saveLibrary(); }
    }

    private boolean waitingNext;
    private int loadingRadio=-1;
    private void advancePersonal(boolean manual) {
        if (upNext()!=null) { play(index+1); return; }
        if (radio && singleSelection && loadingRadio==generation) {
            if (manual && !recommendations(queue,List.of(),alternatives).isEmpty()) {
                ++radioEpoch;
                waitingNext=false;
                finishRadio(List.of());
                play(index+1);
                return;
            }
            waitingNext=true;
        } else if (manual) msg("Antrean sudah habis.");
        else stop();
    }
    static List<QueueItem> recommendations(List<QueueItem> queue,List<QueueItem> related,List<QueueItem> fallback) {
        Set<String> seen=new HashSet<>();
        for (QueueItem item:queue) seen.add(item.isStream()?item.videoId:item.localId);
        List<QueueItem> fresh=new ArrayList<>();
        for (List<QueueItem> source:List.of(related,fallback)) {
            for (QueueItem item:source) {
                String id=item.isStream()?item.videoId:item.localId;
                if (id!=null && !item.live && seen.add(id)) fresh.add(item);
                if (fresh.size()==12) break;
            }
            if (!fresh.isEmpty()) break;
        }
        return fresh;
    }
    private void finishRadio(List<QueueItem> related) {
        loadingRadio=-1;
        List<QueueItem> fresh=recommendations(queue,related,alternatives);
        queue.addAll(fresh);
        if (fresh.isEmpty() && waitingNext) msg("Belum ada rekomendasi lain.");
        if (waitingNext) { waitingNext=false; advancePersonal(false); }
    }
    private void loadRadio(String videoId,int playToken) {
        waitingNext=false;
        if (videoId==null || !VIDEO_ID.matcher(videoId).matches() || !canStream()) { finishRadio(List.of()); return; }
        loadingRadio=playToken;
        int epoch=++radioEpoch, version=request;
        var req=HttpRequest.newBuilder(URI.create(base+"/radio?v="+videoId)).timeout(Duration.ofSeconds(8)).build();
        http.sendAsync(req,HttpResponse.BodyHandlers.ofString()).whenComplete((res,err)->
            Minecraft.getInstance().execute(()->{
                if (!personal || !singleSelection || !radio || epoch!=radioEpoch || version!=request || generation!=playToken) return;
                var related=new ArrayList<QueueItem>();
                if (err==null && res.statusCode()==200) try {
                    for (Video v:gson.fromJson(res.body(),Video[].class))
                        if (v!=null && v.video!=null && !Boolean.FALSE.equals(v.streamable) && VIDEO_ID.matcher(v.video).matches())
                            related.add(fromVideo(v,false));
                } catch(RuntimeException ignored) {}
                finishRadio(related);
            }));
    }

    private void partyCommand(String rawArg) {
        String sub = rawArg.trim().toLowerCase(Locale.ROOT);
        if (sub.equals("leave") || sub.equals("join")) {
            listen(true, sub.equals("join"));
            return;
        }
        if (catalog == null || base == null) {
            msg("Katalog belum tersedia. /music reload");
            return;
        }
        var player = Minecraft.getInstance().player;
        String playerName = player != null ? player.getName().getString() : "Player";
        String trimmed = rawArg.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("by", playerName);
        if (lower.equals("radio on") || lower.equals("radio off")) {
            body.put("action", lower.equals("radio on") ? "radio_on" : "radio_off");
            postParty(body);
            return;
        }
        if (lower.equals("radio") || lower.startsWith("radio ")) {
            msg("Pakai /music party radio on atau off (berlaku untuk semua pendengar).");
            return;
        }

        if (lower.equals("stop") || lower.equals("pause") || lower.equals("resume") || lower.equals("next") || lower.equals("skip") || lower.equals("prev")) {
            body.put("action", lower.equals("skip") ? "next" : lower);
            postParty(body);
            return;
        }

        body.put("action", "play");
        if (trimmed.isEmpty()) {
            // Share currently playing stream with the whole server
            if (!queue.isEmpty() && queue.get(Math.floorMod(index, queue.size())).isStream()) {
                QueueItem cur = queue.get(Math.floorMod(index, queue.size()));
                body.put("video", cur.videoId);
                body.put("title", cur.title);
                body.put("artist", cur.artist);
                body.put("duration", cur.duration);
                postParty(body);
                return;
            }
            msg("Pakai: §e/music all <judul / link YouTube> §7(putar 1 lagu untuk seluruh server)");
            msg("§7Kontrol server: §f/music all pause | resume | next | prev | stop §7| Volume sendiri: §f/music volume 0-100 §7atau §f/music mute");
            return;
        }

        // Check if picking #1-8 from last /music yt search
        String numStr = lower.startsWith("#") ? lower.substring(1) : lower;
        if (numStr.matches("[1-8]") && !lastSearch.isEmpty()) {
            int pick = Integer.parseInt(numStr) - 1;
            if (pick >= 0 && pick < lastSearch.size()) {
                Video v = lastSearch.get(pick);
                body.put("video", v.video);
                body.put("title", nonNull(v.title));
                body.put("artist", nonNull(v.artist));
                body.put("duration", nonNull(v.duration));
                postParty(body);
                return;
            }
        }

        String vid = extractVideoId(trimmed);
        if (vid != null) body.put("video", vid);
        else body.put("query", trimmed);

        msg("§7Menyiapkan siaran lagu satu server...");
        postParty(body);
    }

    private void postParty(Map<String, Object> body) {
        boolean start = "play".equals(body.get("action"));
        int version = request, epoch = start ? ++partyEpoch : partyEpoch;
        var req = HttpRequest.newBuilder(URI.create(base + "/party"))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(body), StandardCharsets.UTF_8))
            .build();
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) ->
            Minecraft.getInstance().execute(() -> {
                if (version != request) return;
                if (err != null) { msg("§cGagal menghubungi backend siaran server."); return; }
                PartyResponse pr = null;
                try { pr = gson.fromJson(res.body(), PartyResponse.class); } catch (RuntimeException ignored) {}
                if (res.statusCode() != 200 || pr == null || !Boolean.TRUE.equals(pr.ok)) {
                    String errMsg = pr != null && pr.error != null ? pr.error : ("HTTP " + res.statusCode());
                    msg("§c" + errMsg);
                    return;
                }
                if (pr.party == null) return;
                if (body.get("action").toString().startsWith("radio_")) {
                    msg("Radio global " + (Boolean.TRUE.equals(pr.party.radio) ? "aktif." : "nonaktif."));
                    return;
                }
                if (epoch != partyEpoch) return;
                ++partyEpoch;
                if (start) {
                    ++search;
                    followParty = true;
                    personal = false;
                    savePreferences();
                }
                applyPartySnapshot(pr.party);
            }));
    }

    private void youtube(String query, boolean playFirst) {
        if (catalog == null || query.isBlank() || query.length() > 120) {
            msg("Muat katalog lalu /music yt <judul atau artis> (maks. 120 karakter)");
            return;
        }
        int version = request, token = ++search;
        String q = URLEncoder.encode(query, StandardCharsets.UTF_8);
        var req = HttpRequest.newBuilder(URI.create(base + "/youtube?q=" + q))
            .timeout(Duration.ofSeconds(15)).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) ->
            Minecraft.getInstance().execute(() -> {
                if (version != request || token != search) return;
                if (err != null || res.statusCode() != 200) {
                    msg("Pencarian YouTube Music gagal. Periksa koneksi backend.");
                    return;
                }
                try {
                    Video[] videos = gson.fromJson(res.body(), Video[].class);
                    if (videos == null || videos.length == 0) {
                        msg("Tidak ada hasil untuk: " + query);
                        return;
                    }
                    lastSearch = List.of(videos);
                    if (playFirst) {
                        playVideo(videos[0]);
                        return;
                    }
                    msg("§eHasil YouTube Music §7(klik untuk putar sendiri atau 1 server):");
                    for (int idx = 0; idx < videos.length; idx++) {
                        Video v = videos[idx];
                        if (v == null || v.video == null) continue;
                        int num = idx + 1;
                        String cmdSolo = "/music ytplay " + num;
                        String cmdAll = "/music all " + num;
                        String dur = (v.duration != null && !v.duration.isBlank()) ? " [" + v.duration + "]" : "";
                        MutableComponent soloBtn = Component.literal("[▶ #" + num + "] ")
                            .withStyle(style -> style
                                .withColor(ChatFormatting.GREEN)
                                .withClickEvent(new ClickEvent.RunCommand(cmdSolo))
                                .withHoverEvent(new HoverEvent.ShowText(
                                    Component.literal("Putar sendiri: " + formatVideoLabel(v) + "\n" + cmdSolo))));
                        MutableComponent allBtn = Component.literal("[📢 All] ")
                            .withStyle(style -> style
                                .withColor(ChatFormatting.LIGHT_PURPLE)
                                .withClickEvent(new ClickEvent.RunCommand(cmdAll))
                                .withHoverEvent(new HoverEvent.ShowText(
                                    Component.literal("Putar untuk SATU SERVER: " + formatVideoLabel(v) + "\n" + cmdAll))));
                        MutableComponent info = Component.literal(formatVideoLabel(v) + dur)
                            .withStyle(style -> style
                                .withColor(ChatFormatting.WHITE)
                                .withClickEvent(new ClickEvent.RunCommand(cmdSolo))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Klik untuk putar " + cmdSolo))));
                        msgComponent(soloBtn.append(allBtn).append(info));
                    }
                } catch (RuntimeException bad) { msg("Respons pencarian tidak valid."); }
            }));
    }

    private void playVideo(Video v) {
        if (v==null) return;
        choose(fromVideo(v,v.id!=null && !v.id.isBlank()),lastSearch.stream()
            .filter(item->item.video!=null && VIDEO_ID.matcher(item.video).matches() && !Boolean.FALSE.equals(item.streamable))
            .map(item->fromVideo(item,item.id!=null && !item.id.isBlank())).toList());
    }

    private void streamById(String videoId) {
        if (!canStream()) {
            msg("§cBackend belum mendukung streaming. Jalankan catalog.py terbaru.");
            return;
        }
        int version = request, token = ++search;
        var req = HttpRequest.newBuilder(URI.create(base + "/resolve/" + videoId + "?q=" + preset()))
            .timeout(Duration.ofSeconds(20)).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) ->
            Minecraft.getInstance().execute(() -> {
                if (version != request || token != search) return;
                if (err != null) { msg("§cGagal menghubungi backend streaming."); return; }
                ResolveInfo info = null;
                try { info = gson.fromJson(res.body(), ResolveInfo.class); } catch (RuntimeException ignored) {}
                if (res.statusCode() != 200 || info == null) {
                    String reason = info != null && info.error != null ? info.error : ("HTTP " + res.statusCode());
                    msg("§cStream tidak tersedia: " + reason);
                    return;
                }
                String title = (info.title != null && !info.title.isBlank()) ? info.title : videoId;
                String artist = nonNull(info.artist);
                String dur = info.duration > 0 ? formatDuration(info.duration) : (info.live ? "LIVE" : "");
                choose(new QueueItem(title,artist,null,videoId,dur,info.duration,info.live),List.of());
            }));
    }

    private static Double parseZoneSizeBlocks(String token) {
        String low = token.toLowerCase(Locale.ROOT);
        Matcher m = SIZE_TOKEN.matcher(low);
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group(1));
        if (low.endsWith("c") || low.endsWith("ch") || low.endsWith("chunk") || low.endsWith("chunks")) {
            return Math.max(4.0, Math.min(512.0, n * 16.0));
        }
        return Math.max(4.0, Math.min(512.0, (double) n));
    }

    private void zoneCommand(String rawArg) {
        if (rawArg.equalsIgnoreCase("join") || rawArg.equalsIgnoreCase("leave")) {
            listen(false, rawArg.equalsIgnoreCase("join"));
            return;
        }
        if (catalog == null || base == null) {
            msg("Katalog belum tersedia. Jalankan /music reload dulu.");
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        String trimmed = rawArg.trim();
        if (trimmed.isEmpty()) {
            msg("§ePerintah Zona Area:");
            msg("§f/music zone set <nama> [ukuran/chunk] [judul/url] §7— buat zona musik di posisimu (contoh: /music zone set base 30 tulus)");
            msg("§f/music zone play [ukuran] <judul/url> §7— langsung buat/update zona 30x30 di posisimu");
            msg("§f/music zone here | list | join | leave | del <nama> | stop (hapus zona)");
            msg("§f/music zone volume <0-100> | lyrics <zone|personal> | offset <ms>");
            return;
        }

        String[] parts = trimmed.split("\\s+", 2);
        String sub = parts[0].toLowerCase(Locale.ROOT);
        String rest = parts.length > 1 ? parts[1].trim() : "";

        switch (sub) {
            case "volume","vol" -> {
                try { zoneVolume(Integer.parseInt(rest)); }
                catch (NumberFormatException e) { msg("Pakai /music zone volume 0-100"); }
            }
            case "lyrics","lirik" -> {
                if (rest.equalsIgnoreCase("zone")) followZoneLyrics(true);
                else if (rest.equalsIgnoreCase("personal")) followZoneLyrics(false);
                else msg("Pakai /music zone lyrics zone atau /music zone lyrics personal");
            }
            case "offset" -> {
                Track track=lyricsHud.playing();
                if (!sharing(track)) { msg("Aktifkan lirik zona sebagai host terlebih dahulu."); return; }
                try { shiftSong(track,Long.parseLong(rest)); }
                catch (NumberFormatException e) { msg("Pakai /music zone offset <ms>"); }
            }
            case "list" -> {
                if (zones.isEmpty()) {
                    msg("Belum ada zona musik. Buat dengan: §e/music zone set base 30 <judul lagu>");
                    return;
                }
                msg("§eDaftar Zona Musik (" + zones.size() + "):");
                for (Area z : zones) {
                    String pos = String.format(Locale.ROOT, "(%.0f, %.0f)", z.x, z.z);
                    String delCmd = "/music zone del " + z.displayName();
                    MutableComponent line = Component.literal("§e" + z.displayName() + " §7[" + z.sizeLabel() + " @ " + pos + "] §f" + z.songSummary() + " ");
                    MutableComponent delBtn = Component.literal("[✖ Hapus]")
                        .withStyle(st -> st
                            .withColor(ChatFormatting.RED)
                            .withClickEvent(new ClickEvent.RunCommand(delCmd))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("Klik untuk menghapus zona " + z.displayName()))));
                    msgComponent(line.append(delBtn));
                }
            }
            case "here", "info" -> {
                String host = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "";
                String dim = mc.level.dimension().identifier().toString();
                double px = mc.player.getX(), pz = mc.player.getZ();
                Area inside = zones.stream()
                    .filter(a -> a.contains(host, dim, px, pz))
                    .min(Comparator.comparingDouble(a -> a.distanceFromCenter(px, pz)))
                    .orElse(null);
                if (inside == null) {
                    msg("Kamu sedang di luar zona musik. Mode area: " + (auto ? "§aAKTIF" : "§cMATI"));
                } else {
                    double distEdge = Math.max(0.0, inside.halfExtent() - inside.distanceFromCenter(px, pz));
                    int pct = Math.round(inside.spatialGain(px, pz) * 100f);
                    msg("Zona §e" + inside.displayName() + " §7(" + inside.sizeLabel() + ") · jarak ke batas: §f" +
                        String.format(Locale.ROOT, "%.1f", distEdge) + " blok §7· volume area: §a" + pct + "%");
                    msg("§7Lagu zona: §f" + inside.songSummary());
                    if (inside.mix!=null) msg("Volume dasar "+inside.zoneVolume()+"% · "+(owns(inside)?"Host":"Pendengar")+
                        " · Lirik "+(followZoneLyrics?"zona":"pribadi"));
                }
            }
            case "del", "delete", "remove", "hapus" -> {
                if (rest.isBlank()) { msg("Pakai: /music zone del <nama>"); return; }
                deleteZone(rest.split("\\s+")[0]);
            }
            case "stop" -> {
                String host = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "";
                String dim = mc.level.dimension().identifier().toString();
                double px = mc.player.getX(), pz = mc.player.getZ();
                Area inside = zones.stream()
                    .filter(a -> a.contains(host, dim, px, pz))
                    .min(Comparator.comparingDouble(a -> a.distanceFromCenter(px, pz)))
                    .orElse(null);
                if (inside != null) {
                    deleteZone(inside.displayName());
                } else {
                    stop();
                    msg("Tidak ada zona di posisimu. Musik dihentikan.");
                }
            }
            case "play" -> {
                if (rest.isBlank()) {
                    msg("Pakai: /music zone play [ukuran] <judul lagu atau link YouTube>");
                    return;
                }
                String host = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "";
                String dim = mc.level.dimension().identifier().toString();
                double px = mc.player.getX(), pz = mc.player.getZ();
                Area inside = zones.stream()
                    .filter(a -> a.contains(host, dim, px, pz))
                    .min(Comparator.comparingDouble(a -> a.distanceFromCenter(px, pz)))
                    .orElse(null);
                String name = inside != null ? inside.displayName() : "base";
                double size = inside != null ? (inside.isSquare() ? inside.size : inside.radius * 2.0) : 30.0;
                double cx = inside != null ? inside.x : px;
                double cz = inside != null ? inside.z : pz;

                String[] toks = rest.split("\\s+", 2);
                Double maybeSize = parseZoneSizeBlocks(toks[0]);
                String songArg = rest;
                if (maybeSize != null && toks.length > 1) {
                    size = maybeSize;
                    cx = px;
                    cz = pz;
                    songArg = toks[1].trim();
                }
                saveZone(name, dim, cx, cz, size, songArg);
            }
            case "set" -> {
                if (rest.isBlank()) {
                    msg("Pakai: /music zone set <nama> [ukuran|2chunk] [judul/link YouTube]");
                    return;
                }
                String[] toks = rest.split("\\s+", 3);
                String name = toks[0];
                if (!name.matches("[A-Za-z0-9_-]{1,32}")) {
                    msg("§cNama zona hanya boleh huruf, angka, _ atau - (maks 32 karakter).");
                    return;
                }
                double size = 30.0;
                String songArg = "";
                if (toks.length >= 2) {
                    Double maybeSize = parseZoneSizeBlocks(toks[1]);
                    if (maybeSize != null) {
                        size = maybeSize;
                        songArg = toks.length >= 3 ? toks[2].trim() : "";
                    } else {
                        songArg = rest.substring(name.length()).trim();
                    }
                }
                String dim = mc.level.dimension().identifier().toString();
                saveZone(name, dim, mc.player.getX(), mc.player.getZ(), size, songArg);
            }
            default -> msg("Pakai: /music zone <set|play|here|list|join|leave|del|stop|volume|lyrics|offset>");
        }
    }

    QuickZone quickDraft() {
        QueueItem item=current();
        Track track=lyricsHud.playing();
        if (!personal || !QuickZone.eligible(item) || !lyricsHud.internal(track) || !track.key.equals(item.videoId)) {
            msg("Zona memerlukan lagu streaming pribadi dengan durasi yang diketahui.");
            return null;
        }
        if (!audio.playing || audio.buffering) { msg("Tunggu sampai lagu mulai diputar."); return null; }
        return new QuickZone(generation,track,playOrder(),picked(track),library.lyrics.get(track.key));
    }

    private Area namedZone(String name) {
        for (Area z:zones) if (z.displayName().equalsIgnoreCase(name)) return z;
        return null;
    }
    String availableZoneName() {
        String name="base";
        for (int n=2;namedZone(name)!=null;n++) name="base_"+n;
        return name;
    }

    private boolean quickPending;
    void createQuick(QuickZone draft,String name,String dimension,double x,double z,Runnable done) {
        if (draft.sending) return;
        if (quickPending) { draft.error="Zona lain masih diproses."; return; }
        if (!personal || draft.generation!=generation || draft.song!=lyricsHud.playing() || !audio.playing ||
                audio.buffering || !canStream() || base==null) {
            draft.error="Lagu berubah atau belum siap. Buka ulang Jadikan Zona.";
            return;
        }
        if (!name.matches("[A-Za-z0-9_-]{1,32}")) {
            draft.error="Nama harus 1–32 karakter berupa huruf, angka, _ atau -.";
            return;
        }
        Area prior=namedZone(name);
        if (prior!=null && !owns(prior)) { draft.error="Nama zona sudah dipakai. Gunakan nama lain."; return; }
        if (prior!=null && (draft.confirmed==null || !name.equalsIgnoreCase(draft.confirmed.name) ||
                draft.confirmed.startedAtMs!=prior.startedAtMs)) {
            draft.confirmed=prior;
            draft.error="Ganti lagu dan semua pengaturan zona "+name+"?";
            return;
        }
        if (zoneKey==null) try { zoneKey=ZoneMix.key(preferences,base,true); }
        catch (java.io.IOException e) { draft.error="Kunci host tidak bisa disimpan."; return; }
        if (prior==null) draft.confirmed=null;
        int session=request, epoch=++zoneEpoch;
        var data=draft.body(name,dimension,x,z,draft.song.elapsed(),clockSet?System.currentTimeMillis()+serverOffset:0);
        var req=HttpRequest.newBuilder(URI.create(base+"/zones/quick"))
            .header("X-OTW-Zone-Key",zoneKey).header("Content-Type","application/json")
            .timeout(Duration.ofSeconds(12)).POST(HttpRequest.BodyPublishers.ofString(gson.toJson(data))).build();
        draft.sending=quickPending=true;
        draft.error="";
        long sent=System.nanoTime();
        zoneHttp.sendAsync(req,HttpResponse.BodyHandlers.ofString()).whenComplete((res,err)->
            Minecraft.getInstance().execute(()->{
                draft.sending=quickPending=false;
                if (session!=request) { draft.error="Koneksi server berubah."; return; }
                ZoneResponse result=null;
                if (err==null) try { result=gson.fromJson(res.body(),ZoneResponse.class); } catch (RuntimeException ignored) {}
                if (result==null || !Boolean.TRUE.equals(result.ok) || result.zone==null || result.zones==null || !owns(result.zone)) {
                    draft.confirmed=null;
                    draft.error=err==null && res.statusCode()==404 ? "Backend belum mendukung Quick Zone. Perbarui server musik." :
                        result!=null && result.error!=null ? result.error : "Periksa zona dan koneksi sebelum mencoba lagi.";
                    msg(draft.error);
                    return;
                }
                observeClock(res,sent);
                ++zoneRevision;
                zones=List.copyOf(result.zones);
                if (epoch==zoneEpoch && personal && generation==draft.generation)
                    joinQuick(result.zone,draft);
                done.run();
                msg("Zona "+name+" aktif · "+result.zone.youtube.size()+" lagu · "+result.zone.zoneVolume()+"%");
            }));
    }

    /** Reuse the current decoder when it already plays the right point on the shared timeline. */
    private void joinQuick(Area target,QuickZone draft) {
        ++radioEpoch;
        ++partyEpoch;
        ++search;
        singleSelection=waitingNext=false;
        loadingRadio=-1;
        alternatives=List.of();
        personal=false;
        auto=true;
        if (draft.share) followZoneLyrics=true;
        savePreferences();
        List<QueueItem> list=buildZoneQueue(target);
        long now=System.currentTimeMillis()+serverOffset;
        ZoneCursor cursor=zoneCursor(list,now,target.startedAtMs);
        audio.spatialGain=target.zoneVolume()/100f;
        if (draft.resume && audio.playing && !audio.buffering && Math.abs(draft.song.elapsed()-cursor.offset())<=650 &&
                adoptSchedule(target,list,now)) {
            lastCorrection=System.nanoTime()/1000000;
            if (audio.paused) audio.setPaused(false);
        } else {
            area=target;
            queue=list;
            syncZonePlayer(true);
        }
    }

    private void saveZone(String name, String dim, double x, double z, double size, String songArg) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("server", "*");
        body.put("dimension", dim);
        body.put("x", x);
        body.put("z", z);
        body.put("size", size);

        if (songArg.isBlank()) {
            if (!queue.isEmpty()) {
                QueueItem cur = queue.get(Math.floorMod(index, queue.size()));
                if (cur.isStream()) {
                    body.put("video", cur.videoId);
                    body.put("title", cur.title);
                    body.put("artist", cur.artist);
                    body.put("duration", cur.duration);
                } else {
                    msg("§cSertakan judul lagu atau putar lagu streaming terlebih dahulu.");
                    return;
                }
            } else {
                msg("§cSertakan judul lagu/link YouTube, contoh: /music zone set " + name + " " + (int) size + " tulus");
                return;
            }
        } else {
            String vid = extractVideoId(songArg);
            if (vid != null) body.put("video", vid);
            else body.put("query", songArg);
        }

        int version = request, epoch = ++zoneEpoch;
        msg("§7Menyimpan zona §e" + name + " §7(" + (int) size + "x" + (int) size + " blok)...");
        if (zoneKey==null) try { zoneKey=ZoneMix.key(preferences,base,true); }
        catch (java.io.IOException e) { msg("Gagal menyimpan kunci host. Zona belum dibuat."); return; }
        var req = HttpRequest.newBuilder(URI.create(base + "/zones"))
            .header("X-OTW-Zone-Key",zoneKey)
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(body), StandardCharsets.UTF_8))
            .build();
        zoneHttp.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) ->
            Minecraft.getInstance().execute(() -> {
                if (version != request) return;
                if (err != null) { msg("§cGagal menyimpan zona ke backend."); return; }
                ZoneResponse zr = null;
                try { zr = gson.fromJson(res.body(), ZoneResponse.class); } catch (RuntimeException ignored) {}
                if (res.statusCode() != 200 || zr == null || !Boolean.TRUE.equals(zr.ok)) {
                    String errMsg = zr != null && zr.error != null ? zr.error : ("HTTP " + res.statusCode());
                    msg("§cGagal membuat zona: " + errMsg);
                    return;
                }
                if (zr.zones != null) { ++zoneRevision; zones = List.copyOf(zr.zones); }
                if (epoch == zoneEpoch && auto && !inPartyMode) {
                    ++search;
                    personal = false;
                    stop();
                }
                if (!auto) msg("Ketik /music zone join untuk mendengarkan.");
                Area created = zr.zone;
                if (created != null) {
                    msg("§aZona §e" + created.displayName() + " §aaktif! §7(" + created.sizeLabel() +
                        " @ " + Math.round(created.x) + ", " + Math.round(created.z) + ") → §f" + created.songSummary());
                    msg(created.mix==null ? "Server ini belum mendukung kontrol host." :
                        "Atur volume zona di Pengaturan. Pilihan lirik dibagikan saat mode Host aktif.");
                }
            }));
    }

    private void deleteZone(String name) {
        int version = request;
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8);
        var req = HttpRequest.newBuilder(URI.create(base + "/zones/" + encoded))
            .header("X-OTW-Zone-Key",zoneKey==null ? "" : zoneKey)
            .timeout(Duration.ofSeconds(10))
            .DELETE()
            .build();
        zoneHttp.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) ->
            Minecraft.getInstance().execute(() -> {
                if (version != request) return;
                if (err != null) { msg("§cGagal menghapus zona."); return; }
                ZoneResponse zr = null;
                try { zr = gson.fromJson(res.body(), ZoneResponse.class); } catch (RuntimeException ignored) {}
                if (res.statusCode() != 200 || zr == null || !Boolean.TRUE.equals(zr.ok)) {
                    String errMsg = zr != null && zr.error != null ? zr.error : ("HTTP " + res.statusCode());
                    msg("§c" + errMsg);
                    return;
                }
                if (zr.zones != null) { ++zoneRevision; zones = List.copyOf(zr.zones); }
                if (area != null && area.displayName().equalsIgnoreCase(name)) {
                    stop();
                }
                msg("§aZona §e" + name + " §adihapus.");
            }));
    }

    private static QueueItem fromVideo(Video v, boolean useLocal) {
        String title = v.title != null && !v.title.isBlank() ? v.title : nonNull(v.video);
        String artist = nonNull(v.artist);
        String dur = nonNull(v.duration);
        return new QueueItem(
            title,
            artist,
            useLocal ? v.id : null,
            useLocal ? null : v.video,
            dur,
            parseDurationSec(dur),
            false
        );
    }

    private static QueueItem fromLocal(Local t) {
        String baseName = t.name.contains("/") ? t.name.substring(t.name.lastIndexOf('/') + 1) : t.name;
        baseName = baseName.replaceAll("\\s*\\[[A-Za-z0-9_-]{11}\\]$", "").trim();
        String title = baseName;
        String artist = "";
        int sep = baseName.indexOf(" - ");
        if (sep > 0 && sep + 3 < baseName.length()) {
            artist = baseName.substring(0, sep).trim();
            title = baseName.substring(sep + 3).trim();
        }
        return new QueueItem(title, artist, t.id, null, "", 0, false);
    }

    private static int parseDurationSec(String dur) {
        if (dur == null || dur.isBlank()) return 0;
        String[] parts = dur.trim().split(":");
        try {
            if (parts.length == 2) return Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
            if (parts.length == 3) return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60 + Integer.parseInt(parts[2]);
        } catch (NumberFormatException ignored) {}
        return 0;
    }

    private String extractVideoId(String input) {
        String trimmed = input.trim();
        if (VIDEO_ID.matcher(trimmed).matches()) return trimmed;
        Matcher m = YT_URL.matcher(trimmed);
        return m.find() ? m.group(1) : null;
    }

    private static String formatVideoLabel(Video v) {
        String title = v.title != null ? v.title : v.video;
        String artist = v.artist != null ? v.artist : "";
        return artist.isBlank() ? title : title + " — " + artist;
    }

    private static String formatDuration(long sec) {
        long m = sec / 60;
        long s = sec % 60;
        return String.format(Locale.ROOT, "%d:%02d", m, s);
    }

    private static String nonNull(String s) { return s == null ? "" : s; }

    private void showNowPlaying() {
        if (queue.isEmpty() || (!audio.playing && !audio.buffering)) {
            msg("Tidak ada lagu yang diputar.");
            return;
        }
        QueueItem cur = queue.get(Math.floorMod(index, queue.size()));
        String state = audio.buffering ? "§eBuffering" : (audio.paused ? "§6Jeda" : "§aMemutar");
        String dur = cur.duration != null && !cur.duration.isBlank() ? " / " + cur.duration : "";
        String tag = inPartyMode
            ? " §d[Siaran Server" + (partyHost.isBlank() ? "" : ": " + partyHost) + "]"
            : (area != null ? " §d[Zona: " + area.displayName() + " " + Math.round(audio.spatialGain * 100f) + "%]" : "");
        msg(state + " §f" + cur.label() + " §7(" + formatDuration(audio.elapsedSeconds()) + dur + ")" + tag);
        int mcPct = Math.round(audio.clientVolume * 100f);
        if (cur.isStream()) {
            StringBuilder stats = new StringBuilder("§7BitChord: ");
            stats.append(audio.streamClient.isBlank() ? "resolving" : audio.streamClient);
            if (!audio.streamKbps.isBlank()) stats.append(" · ").append(audio.streamKbps).append(" kbps").append(audio.opus ? " Opus asli" : " → MP3");
            if (!audio.formatInfo.isBlank()) stats.append(" · ").append(audio.formatInfo);
            if (!audio.streamMime.isBlank()) stats.append(" · ").append(audio.streamMime);
            stats.append(" · vol=").append(audio.muted ? "MUTE" : audio.volume + "%").append(" (Audio MC ").append(mcPct).append("%)");
            msg(stats.toString());
        } else {
            msg("§7Sumber: MP3 lokal · vol=" + (audio.muted ? "MUTE" : audio.volume + "%") + " (Audio MC " + mcPct + "%)");
        }
    }

    private void showQueue() {
        if (queue.isEmpty()) { msg("Antrean kosong."); return; }
        List<QueueItem> order=playOrder();
        msg("§eAntrean "+(inZone()?"zona "+zoneName():mode())+" ("+order.size()+" lagu)");
        for (int i=0;i<Math.min(order.size(),inZone()?order.size():8);i++) {
            QueueItem item=order.get(i);
            msg((i==0?"§a▶ ":"§7"+i+". ")+"§f"+item.label()+" §7"+nonNull(item.duration));
        }
    }

    private void lyricsCommand(String rawArg) {
        String[] sub = rawArg.trim().toLowerCase(Locale.ROOT).split("\\s+");
        String first = sub.length > 0 ? sub[0] : "";
        switch (first) {
            case "" -> {
                lyricsHud.enabled = !lyricsHud.enabled;
                msg("Panel lirik: " + (lyricsHud.enabled ? "§aAKTIF" : "§cMATI"));
            }
            case "on" -> {
                lyricsHud.enabled = true;
                msg("Panel lirik: §aAKTIF");
            }
            case "off" -> {
                lyricsHud.enabled = false;
                msg("Panel lirik: §cMATI");
            }
            case "pos", "position" -> {
                String p = sub.length > 1 ? sub[1] : "";
                if (CORNERS.containsKey(p)) {
                    corner(p);
                    msg("Posisi panel lirik: §e" + p);
                } else {
                    msg("Posisi saat ini: §e" + (corner().isEmpty() ? "bebas" : corner()) + " §7(pilihan: tr | tl | br | bl | top, atau /music edit)");
                }
            }
            case "offset" -> {
                if (sub.length > 1 && sub[1].matches("[+-]?\\d{1,5}")) {
                    lyricsHud.offsetMs = Long.parseLong(sub[1]);
                    msg("Offset sinkron lirik: §e" + lyricsHud.offsetMs + " ms");
                } else {
                    msg("Offset lirik saat ini: §e" + lyricsHud.offsetMs + " ms §7(contoh: /music lyrics offset -500)");
                }
            }
            default -> msg("Pakai: /music lyrics [on|off|pos <tr|tl|br|bl|top>|offset <ms>]");
        }
    }

    int command(String input) {
        String[] parts = input.trim().split("\\s+", 2);
        String rawArg = parts.length > 1 ? parts[1].trim() : "";
        String arg = rawArg.toLowerCase(Locale.ROOT);
        String action = parts[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "all", "server", "party", "global" -> partyCommand(rawArg);
            case "zone", "area" -> zoneCommand(rawArg);
            case "panel", "ui" -> openPanel=true;
            case "edit" -> openEditor=true;
            case "postcard", "kartupos" -> Postcard.ask(this);
            case "3d" -> {
                Style style=lyricsHud.looks.style;
                style.world3d=!style.world3d;
                msg("Lirik 3D: " + (style.world3d ? "§aAKTIF" : "§cMATI"));
            }
            case "lyrics", "lirik" -> { lyricsCommand(rawArg); savePreferences(); }
            case "url" -> {
                if (rawArg.isBlank()) {
                    msg("URL backend aktif: §e" + (base != null ? base : DEFAULT_PUBLIC_URL));
                } else if (rawArg.startsWith("http://") || rawArg.startsWith("https://")) {
                    try {
                        Files.writeString(urlConfigFile(), rawArg.trim().replaceAll("/+$", ""));
                        savedAddress = null;
                        msg("§aURL backend disimpan: §e" + rawArg.trim() + " §7— memuat ulang...");
                        asked = true;
                        load();
                    } catch (Exception e) { msg("§cGagal menyimpan config/otwmusic-url.txt"); }
                } else {
                    msg("§cURL harus diawali http:// atau https://");
                }
            }
            case "mute" -> {
                audio.muted = true;
                msg("Audio musik kamu §cdibisukan §7(hanya di sisi kamu). Ketik /music unmute untuk nyalakan.");
            }
            case "unmute" -> {
                audio.muted = false;
                msg("Audio musik kamu §adinyalakan kembali §7(vol=" + audio.volume + "%).");
            }
            case "yt" -> youtube(rawArg, false);
            case "ytplay", "stream" -> {
                if (catalog == null) { msg("Katalog belum tersedia. /music reload"); return 0; }
                if (rawArg.isBlank()) { msg("Pakai: /music stream <judul | #1-8 | link YouTube>"); return 0; }
                String numStr = arg.startsWith("#") ? arg.substring(1) : arg;
                if (numStr.matches("[1-8]") && !lastSearch.isEmpty()) {
                    int pick = Integer.parseInt(numStr) - 1;
                    if (pick >= 0 && pick < lastSearch.size()) {
                        playVideo(lastSearch.get(pick));
                        return 1;
                    }
                }
                String vid = extractVideoId(rawArg);
                if (vid != null) streamById(vid);
                else youtube(rawArg, true);
            }
            case "radio" -> {
                if (arg.equals("on")) radio = true;
                else if (arg.equals("off")) radio = false;
                else radio = !radio;
                ++radioEpoch;
                if (personal && singleSelection && current()!=null && radio && upNext()==null && !current().live)
                    loadRadio(current().videoId,generation);
                if (!radio && personal && singleSelection && current()!=null) {
                    waitingNext=false;
                    loadingRadio=-1;
                    queue = new ArrayList<>(List.of(queue.get(index)));
                    index = 0;
                }
                savePreferences();
                msg("Radio Up Next: " + (radio ? "§aAKTIF" : "§cMATI"));
            }
            case "quality" -> {
                if (QUALITIES.contains(arg)) {
                    quality = arg;
                    savePreferences();
                    msg("Kualitas stream: §e" + quality + " §7(berlaku pada lagu berikutnya)");
                } else {
                    msg("Kualitas saat ini: §e" + quality + " §7(pilihan: auto | low | medium | high | lossless)");
                }
            }
            case "np", "info" -> showNowPlaying();
            case "queue", "q" -> showQueue();
            case "reload" -> { asked = true; load(); }
            case "update" -> updateCommand(arg);
            case "auto" -> listen(false, true);
            case "stop" -> {
                ++partyEpoch;
                ++zoneEpoch;
                ++search;
                personal = false;
                followParty = false;
                auto = false;
                savePreferences();
                inPartyMode = false;
                stop();
                msg("Musik berhenti untukmu. Aktifkan lagi dengan /music party join atau /music zone join.");
            }
            case "volume", "vol" -> {
                if (arg.matches("\\d{1,2}|100")) {
                    audio.volume = Integer.parseInt(arg);
                    if (audio.volume > 0) audio.muted = false;
                }
                int mcPct = Math.round(audio.clientVolume * 100f);
                msg("Volume kamu: §e" + audio.volume + "% §7(Audio MC Jukebox/Master: " + mcPct + "%)");
            }
            case "pause", "resume" -> {
                audio.setPaused(action.equals("pause"));
                msg(audio.paused ? "Musik dijeda." : "Musik dilanjutkan.");
            }
            case "next", "skip" -> {
                if (inPartyMode) partyCommand("next");
                else if (timedZone()) msg("Zona berganti lagu otomatis untuk semua pendengar.");
                else if (personal) advancePersonal(true);
                else play(index + 1);
            }
            case "prev" -> {
                if (inPartyMode) partyCommand("prev");
                else if (timedZone()) msg("Zona mengikuti jadwal bersama.");
                else play(index - 1);
            }
            case "search", "play", "shuffle" -> {
                if (catalog == null) { msg("Katalog belum tersedia. /music reload"); return 0; }
                if (action.equals("play") && !rawArg.isBlank()) {
                    String vid = extractVideoId(rawArg);
                    if (vid != null) { streamById(vid); return 1; }
                }
                var matches = new ArrayList<QueueItem>();
                for (int i = 0; i < catalog.tracks.size(); i++) {
                    Local t = catalog.tracks.get(i);
                    if (arg.equals("#" + (i + 1)) || t.name.toLowerCase(Locale.ROOT).contains(arg)) {
                        matches.add(fromLocal(t));
                        if (action.equals("search") && matches.size() <= 10) msg("#" + (i + 1) + " " + t.name);
                    }
                }
                if (matches.isEmpty()) {
                    if (action.equals("play") && canStream() && !rawArg.isBlank()) {
                        youtube(rawArg, true);
                    } else {
                        msg("Lagu lokal tidak ditemukan." + (canStream() ? " Coba /music yt <judul> untuk streaming." : ""));
                    }
                } else if (action.equals("search")) {
                    msg(matches.size() + " hasil lokal. Contoh: /music play #1");
                } else {
                    beginPersonal();
                    queue = matches;
                    if (action.equals("shuffle")) Collections.shuffle(queue);
                    play(0);
                }
            }
            default -> msg(
                "§ePerintah: §f/music panel | /music all <judul|stop> §7(1 server) | §f/music play <judul> | yt <judul> | " +
                "party <join/leave/radio on/off> | zone <join/leave/set/play/list/del/volume/lyrics/offset> | lyrics [pos/offset] | volume 0-100 | mute | np | update [on/off] | 3d | edit | postcard | url <alamat>"
            );
        }
        return 1;
    }
}

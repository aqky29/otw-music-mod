package otw.music;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;

final class PlaylistImport {
    record Source(boolean spotify, String id) {}
    record Song(String title, String artist, String video) {}
    record Batch(String name, List<Song> songs) {}
    private static final Pattern SPOTIFY = Pattern.compile("/(?:intl-[a-zA-Z-]+/)?(?:embed/)?playlist/([A-Za-z0-9]{22})/?");
    private static final Pattern NEXT = Pattern.compile("<script[^>]*id=\"__NEXT_DATA__\"[^>]*>");
    private static final Pattern INITIAL = Pattern.compile("var ytInitialData\\s*=\\s*");
    private static final int MAX_BYTES = 8_000_000;

    static Source parse(String text) {
        if (text.matches("spotify:playlist:[a-zA-Z0-9]{22}")) return new Source(true,text.substring(17));
        URI uri=URI.create(text);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null || uri.getPort()!=-1)
            throw new IllegalArgumentException();
        String host=uri.getHost().toLowerCase(Locale.ROOT);
        var path=SPOTIFY.matcher(uri.getPath());
        if (host.equals("open.spotify.com") && path.matches()) return new Source(true,path.group(1));
        if (Set.of("music.youtube.com","www.youtube.com","youtube.com","m.youtube.com","youtu.be").contains(host)
                && uri.getRawQuery()!=null) {
            for (String pair:uri.getRawQuery().split("&"))
                if (pair.matches("list=[A-Za-z0-9_-]{8,100}")) return new Source(false,pair.substring(5));
        }
        throw new IllegalArgumentException();
    }

    // Never request the supplied URL directly or send account cookies.
    static Batch fetch(Source source) throws Exception {
        String url=source.spotify ? "https://open.spotify.com/embed/playlist/"+source.id
                : "https://www.youtube.com/playlist?list="+source.id+"&hl=en";
        var req=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("User-Agent","Mozilla/5.0").build();
        try (var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()) {
            var res=client.send(req,HttpResponse.BodyHandlers.ofInputStream());
            try (var stream=res.body()) {
                if (res.statusCode()!=200) throw new java.io.IOException();
                byte[] bytes=stream.readNBytes(MAX_BYTES+1);
                if (bytes.length>MAX_BYTES) throw new java.io.IOException();
                return decode(new String(bytes,StandardCharsets.UTF_8),source.spotify);
            }
        }
    }

    static JsonElement at(JsonElement node,String... path) {
        for (String part:path) {
            if (node==null) break;
            if (node.isJsonObject()) node=node.getAsJsonObject().get(part);
            else if (node.isJsonArray() && part.equals("0") && node.getAsJsonArray().size()>0)
                node=node.getAsJsonArray().get(0);
            else return JsonNull.INSTANCE;
        }
        return node==null ? JsonNull.INSTANCE : node;
    }
    private static String str(JsonElement node,String... path) {
        var value=at(node,path);
        return value.isJsonPrimitive()?value.getAsString().replaceAll("[\\p{Cc}§]","").strip():"";
    }
    static Batch decode(String html,boolean spotify) {
        var marker=(spotify?NEXT:INITIAL).matcher(html);
        if (!marker.find()) throw new IllegalArgumentException();
        int end=html.indexOf("</script>",marker.end());
        String json=html.substring(marker.end(),end).strip();
        if (!spotify) json=json.substring(0,json.lastIndexOf('}')+1);
        var data=JsonParser.parseString(json);
        var songs=new ArrayList<Song>();
        String name;
        if (spotify) {
            var entity=at(data,"props","pageProps","state","data","entity");
            name=str(entity,"name");
            for (var item:at(entity,"trackList").getAsJsonArray()) {
                String title=str(item,"title"), artist=str(item,"subtitle").replace('\u00a0',' ');
                if (!title.isBlank() && !artist.isBlank() && str(item,"uri").startsWith("spotify:track:"))
                    songs.add(new Song(title,artist,null));
                if (songs.size()==100) break;
            }
        } else {
            name=str(data,"metadata","playlistMetadataRenderer","title");
            var sections=at(data,"contents","twoColumnBrowseResultsRenderer","tabs","0","tabRenderer","content","sectionListRenderer","contents");
            for (var section:sections.getAsJsonArray()) {
                var rows=at(section,"itemSectionRenderer","contents");
                if (rows.isJsonArray()) readVideos(rows.getAsJsonArray(),songs);
                if (!songs.isEmpty()) break;
            }
        }
        if (songs.isEmpty()) throw new IllegalArgumentException();
        return new Batch(name.isBlank()?(spotify?"Spotify":"YouTube Music"):name,songs);
    }
    private static void readVideos(JsonArray rows,List<Song> songs) {
        for (var row:rows) {
            if (songs.size()>=100) break;
            var nested=at(row,"playlistVideoListRenderer","contents");
            if (nested.isJsonArray()) { readVideos(nested.getAsJsonArray(),songs); continue; }
            var old=at(row,"playlistVideoRenderer");
            String id,title,artist;
            if (old.isJsonObject()) {
                if ("false".equals(str(old,"isPlayable"))) continue;
                id=str(old,"videoId");
                title=str(old,"title","runs","0","text");
                artist=str(old,"shortBylineText","runs","0","text");
            } else {
                var video=at(row,"lockupViewModel");
                id=str(video,"contentId");
                var meta=at(video,"metadata","lockupMetadataViewModel");
                title=str(meta,"title","content");
                artist=str(meta,"metadata","contentMetadataViewModel","metadataRows","0","metadataParts","0","text","content");
            }
            if (id.matches("[a-zA-Z0-9_-]{11}") && !title.isBlank() && !artist.isBlank())
                songs.add(new Song(title,artist,id));
        }
    }

    private static String normalized(String s) {
        return s==null?"":s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    static Music.QueueItem match(Song song,List<Music.QueueItem> results) {
        String title=normalized(song.title), artist=normalized(song.artist.split(",",2)[0]);
        if (results==null || title.isEmpty() || artist.isEmpty()) return null;
        for (var result:results) {
            String t=normalized(result.title()), a=normalized(result.artist());
            if (result.isStream() && !result.live() && t.contains(title) && (a.contains(artist)||t.contains(artist)))
                return result;
        }
        return null;
    }
}

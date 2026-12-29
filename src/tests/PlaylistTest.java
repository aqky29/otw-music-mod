package otw.music;

import java.util.List;
import static otw.music.PlaylistImport.*;

public class PlaylistTest {
    public static void main(String[] args) throws Exception {
        String id="0123456789012345678901";
        assert parse("spotify:playlist:"+id).id().equals(id);
        assert parse("https://open.spotify.com/intl-id/playlist/"+id+"?si=x").spotify();
        assert parse("https://music.youtube.com/watch?v=00000000000&list=PL12345678").id().equals("PL12345678");
        for (String bad:List.of("http://localhost/playlist/"+id,"https://open.spotify.com.evil.org/playlist/"+id,
                "https://open.spotify.com/track/"+id,"https://music.youtube.com/playlist?list=../test")) {
            try { parse(bad); throw new AssertionError(); } catch (IllegalArgumentException expected) {}
        }
        String sp="""
        <script id="__NEXT_DATA__">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"A","trackList":[
        {"uri":"spotify:track:1","title":"Example","subtitle":"Test Artist"},{"uri":"spotify:episode:2","title":"Ignore"}]}}}}}}</script>
        """;
        var batch=decode(sp,true);
        assert batch.songs().size()==1;
        var wrong=new Music.QueueItem("Example","Other",null,"12345678901","",0,false);
        var right=new Music.QueueItem("Example (Audio)","Test Artist",null,"12345678902","",0,false);
        assert match(batch.songs().getFirst(),List.of(wrong,right))==right;
        String yt="""
        <script>var ytInitialData = {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{
        "sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[
        {"playlistVideoRenderer":{"videoId":"12345678901","title":{"runs":[{"text":"One"}]},"shortBylineText":{"runs":[{"text":"Test"}]}}},
        {"playlistVideoRenderer":{"isPlayable":false}}]}}]}}]}}}}]}}};</script>
        """;
        assert decode(yt,false).songs().size()==1;
        System.out.println("Offline OK");
        for (String url:args) {
            var result=fetch(parse(url));
            System.out.println(result.name()+" "+result.songs().size());
        }
    }
}

package otw.music;

import java.util.*;
import otw.music.Music.QueueItem;

/** Snapshot only what the player reviewed. The playhead and location are sampled at confirmation. */
final class QuickZone {
    record Item(String video,String title,String artist,int seconds) {}
    final List<Item> tracks;
    final int skipped;
    final int generation;
    final Track song;
    final Map<String,Object> lyrics;
    final boolean pasted;
    int size=30, volume=80;
    boolean resume=true, queue, share;
    String error="";
    boolean sending;
    Music.Area confirmed;

    static boolean eligible(QueueItem item) {
        return item!=null && !item.live() && item.isStream() && item.videoId().matches("[A-Za-z0-9_-]{11}")
            && item.durationSec()>0 && item.durationSec()<=36000;
    }

    QuickZone(int generation,Track song,List<QueueItem> order,LyricSource selected,String text) {
        if (order.isEmpty() || !eligible(order.getFirst()) || !order.getFirst().videoId().equals(song.key))
            throw new IllegalArgumentException("Lagu tidak sesuai.");
        this.generation=generation;
        this.song=song;
        tracks=order.stream().filter(QuickZone::eligible).limit(200).map(item->
            new Item(item.videoId(),item.title()==null || item.title().isBlank()?item.videoId():item.title(),
                item.artist()==null?"":item.artist(),item.durationSec())).toList();
        skipped=order.size()-tracks.size();
        pasted=text!=null;
        if (pasted) lyrics=Map.of("source","paste","text",text,"offset",song.offsetMs);
        else if (song.alternative!=null && song.alternative>0)
            lyrics=Map.of("source","alternative","alternative",song.alternative,"offset",song.offsetMs);
        else {
            LyricSource provider=LyricSource.of(song.provider);
            if (provider==null) provider=selected;
            lyrics=Map.of("source",provider==null?"auto":provider.id,"offset",song.offsetMs);
        }
        // Pasted text and the rest of the private queue are always opt-in.
        share=!pasted && (song.offsetMs!=0 || !"auto".equals(lyrics.get("source")));
    }

    Map<String,Object> body(String name,String dimension,double x,double z,long position,long serverNow) {
        var body=new LinkedHashMap<String,Object>();
        body.put("name",name);
        body.put("dimension",dimension);
        body.put("x",x);
        body.put("z",z);
        body.put("size",size);
        body.put("volume",volume);
        body.put("tracks",queue?tracks:tracks.subList(0,1));
        body.put("positionMs",resume?Math.clamp(position,0L,tracks.getFirst().seconds*1000L-1):0L);
        body.put("sentAtMs",serverNow);
        if (share) body.put("lyrics",lyrics);
        if (confirmed!=null && confirmed.name().equalsIgnoreCase(name)) body.put("replace",confirmed.startedAtMs());
        return body;
    }
}

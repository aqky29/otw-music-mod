package otw.music;

import java.util.*;
import java.util.function.*;
import otw.music.Music.QueueItem;

/** All state changes run on the client thread. One additional slot is reserved for playback. */
final class SpotifyMatches {
    private static final int BACKGROUND=3;
    private final Set<QueueItem> pending=new LinkedHashSet<>(), active=new HashSet<>(), missed=new HashSet<>();
    private final BiConsumer<String,Consumer<List<QueueItem>>> lookup;
    private final BiConsumer<QueueItem,QueueItem> completed;
    private QueueItem priority;
    private int epoch;

    SpotifyMatches(BiConsumer<String,Consumer<List<QueueItem>>> lookup, BiConsumer<QueueItem,QueueItem> completed) {
        this.lookup=lookup;
        this.completed=completed;
    }

    void reset() {
        epoch++;
        pending.clear();
        active.clear();
        missed.clear();
        priority=null;
    }
    boolean busy() { return !active.isEmpty() || !pending.isEmpty(); }
    boolean failed(QueueItem song) { return missed.contains(song); }
    void enqueue(List<QueueItem> songs) {
        for (var song:songs)
            if (song.pending() && !active.contains(song)) {
                missed.remove(song);
                pending.add(song);
            }
        pump();
    }
    void prioritize(QueueItem song) {
        missed.remove(song);
        priority=song;
        if (!active.contains(song)) pending.add(song);
        pump();
    }
    private void pump() {
        while (!pending.isEmpty()) {
            boolean urgent=priority!=null && pending.contains(priority);
            if (active.size()>=BACKGROUND+(urgent?1:0)) return;
            var song=urgent?priority:pending.iterator().next();
            pending.remove(song);
            active.add(song);
            int session=epoch;
            // The catalog accepts at most 120 Unicode code points per search.
            String query=song.title()+" "+song.artist();
            if (query.codePointCount(0,query.length())>120) query=query.substring(0,query.offsetByCodePoints(0,120));
            lookup.accept(query,results->{
                if (epoch!=session) return;
                active.remove(song);
                if (song.equals(priority)) priority=null;
                var source=new PlaylistImport.Song(song.title(),song.artist(),null);
                var found=PlaylistImport.match(source,results);
                if (found==null) missed.add(song);
                completed.accept(song,found);
                pump();
            });
        }
    }
}

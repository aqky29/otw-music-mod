package otw.music;

import java.util.ArrayList;

/** All cues use the same timeline as Film. Beat timestamps use the output clock. */
final class CameraTiming {
    record Cue(long at,long open,boolean phrase) {
        boolean ready(long now,long heard,BeatDetector.Pulse beat) {
            if (now<open) return false;
            if (now>=at) return true;
            long age=heard-beat.ms();
            return beat.rhythmic(heard) && age<=90 && now-age>=open;
        }
    }

    static Cue next(Track song,long start,long heard,long length,boolean sync) {
        long target=start+length;
        if (!sync) return new Cue(target,target,false);
        var beat=song.clock.pulse();
        long earliest=Math.max(start+7200,target-2200);
        long chosen=-1,open=-1,cost=Long.MAX_VALUE;
        if (song.synced && !song.lines.isEmpty()) {
            long busyUntil=Long.MIN_VALUE;
            for (int i=0;i<song.lines.size();i++) {
                var line=song.lines.get(i);
                long time=line.timeMs();
                if (time>=earliest && time>=busyUntil) {
                    boolean change=i>0 && (song.chorus(i)!=song.chorus(i-1) ||
                            Track.rest(line)!=Track.rest(song.lines.get(i-1)));
                    boolean aligned=beat.rhythmic(heard) && beat.near(heard+time-start);
                    long penalty=Math.abs(time-target)-(change?1250:0)-(aligned?800:0);
                    if (penalty<cost) {
                        cost=penalty;
                        chosen=time;
                        open=Math.max(time-95,busyUntil);
                    }
                    if (time>target+2300) break;
                }
                if (!Track.rest(line)) {
                    long end=line.endMs();
                    if (line.segments()!=null) for (var word:line.segments()) end=Math.max(end,word.endMs());
                    busyUntil=Math.max(busyUntil,end>time ? end : song.until(i));
                }
            }
            if (chosen>=0 && chosen<=target+2300) return new Cue(chosen,open,true);
            // Do not cut through a line just because a timer expired.
            int index=song.index(target);
            if (index>=0 && !Track.rest(song.lines.get(index))) {
                var line=song.lines.get(index);
                long release=line.endMs()>line.timeMs() ? line.endMs() : song.until(index);
                if (line.segments()!=null) for (var word:line.segments()) release=Math.max(release,word.endMs());
                if (release>=target) return new Cue(release,release,true);
                earliest=Math.max(earliest,release);
            }
            if (index+1<song.lines.size()) target=Math.min(target,song.lines.get(index+1).timeMs()-600);
        }
        // Instrumental: accept a measured beat in a short window. Never wait indefinitely.
        long first=Math.max(earliest,target-350);
        return new Cue(Math.max(first,target+600),first,false);
    }

    /** Compress sustained syllables to a stationary interval without jumping on release. */
    record Hold(long from,long to) {}
    private final ArrayList<Hold> holds=new ArrayList<>();
    private final long start,span;
    CameraTiming(Track song,long start,long end,boolean sync) {
        this.start=start;
        long free=end-start;
        if (sync && song.synced) {
            long last=start;
            for (var line:song.lines) {
                if (line.timeMs()>=end) break;
                if (line.segments()==null) continue;
                for (var word:line.segments()) {
                    if (word.endMs()-word.timeMs()<1250) continue;
                    long a=Math.max(last,word.timeMs()+200), b=Math.min(end,word.endMs()-100);
                    if (b<=a) continue;
                    holds.add(new Hold(a,b));
                    free-=b-a;
                    last=b;
                }
            }
        }
        span=Math.max(free,(end-start)/2);
    }
    double progress(long now) {
        long moving=now-start;
        for (var hold:holds) {
            if (now<=hold.from) break;
            moving-=Math.min(now,hold.to)-hold.from;
        }
        return Math.clamp(moving/(double)Math.max(1,span),0,1);
    }
}

package otw.music;

import java.util.*;
import otw.music.Karaoke.Line;

/** The song the listener hears, as the screen and the world see it. Used on the render thread. */
final class Track {
    /** Where the time comes from: the player of this mod, another app on this computer, or a sample. */
    interface Clock {
        long ms();
        default boolean paused() { return false; }
        default boolean waiting() { return false; }
        default boolean on() { return true; }
        /** How strong the low notes are at the moment, or -1 when that is not known. */
        default float level() { return -1; }
        default BeatDetector.Pulse pulse() { return BeatDetector.NONE; }
    }
    static final String REST="♪";
    private static final long GAP=6000;

    final String key,title,artist,cover;
    final long durationMs;
    final boolean live;
    final Clock clock;
    boolean loading=true,synced;
    /** Who the lyrics came from. */
    String source="";
    String provider;
    Long alternative;
    /** Counts the questions for lyrics, so a late answer to an older one is not used. */
    int asked;
    /** Correction for this song only, on top of the one for all songs. */
    long offsetMs;
    List<Line> lines=List.of();
    private boolean[] chorus={};
    private float pace=Karaoke.PACE;

    Track(String key,String title,String artist,String cover,long durationMs,boolean live,Clock clock) {
        this.key=key;
        this.title=title==null?"":title;
        this.artist=artist==null?"":artist;
        this.cover=cover;
        this.durationMs=Math.max(0,durationMs);
        this.live=live;
        this.clock=clock;
    }

    void lyrics(LyricsHud.Payload payload) {
        loading=false;
        provider=payload==null ? null : payload.id();
        alternative=payload==null ? null : payload.alternative();
        synced=payload!=null && payload.synced();
        source=payload==null || payload.source()==null || payload.lines()==null || payload.lines().isEmpty() ? "" : payload.source();
        lines=payload==null || payload.lines()==null ? List.of() : withRests(payload.lines(),synced);
        chorus=chorus(lines);
        pace=Karaoke.pace(lines);
    }
    /** The words of a line with their times. */
    List<Karaoke.Part> parts(int line) { return Karaoke.timing(lines.get(line),until(line),pace); }

    /** A word seems late when it lights up just as it is sung, so lyrics run a little ahead of the sound. */
    static final float AHEAD=150;
    private static float ahead=AHEAD;
    /** Called every tick. A picture reaches the eye about two frames after it was begun, which is a lot in a slow game. */
    static void frames(int perSecond) {
        float goal=AHEAD+(perSecond<=0 ? 0 : Math.min(200,2000f/perSecond));
        ahead+=(goal-ahead)*.03f;
    }

    /** Adds a line for every long stretch without singing, so there is something to count down. */
    static List<Line> withRests(List<Line> given,boolean synced) {
        var list=new ArrayList<Line>();
        for (Line line:given) {
            if (line==null || line.text()==null) continue;
            if (synced) {
                Line last=list.isEmpty()?null:list.getLast();
                if (last==null && line.timeMs()>3000) list.add(rest(0));
                else if (last!=null && !rest(last) && last.endMs()>last.timeMs() && line.timeMs()-last.endMs()>GAP) list.add(rest(last.endMs()+400));
            }
            list.add(rest(line) ? rest(line.timeMs()) : line);
        }
        return List.copyOf(list);
    }
    private static Line rest(long at) { return new Line(at,0,REST,null); }
    static boolean rest(Line line) { return line.text().isBlank() || line.text().matches("[♪♫♩♬ ]+"); }

    /** Lines that come back together with a neighbour are the chorus. A single repeated word is not. */
    static boolean[] chorus(List<Line> lines) {
        var seen=new HashMap<String,Integer>();
        String[] plain=new String[lines.size()];
        for (int i=0;i<plain.length;i++) {
            plain[i]=lines.get(i).text().toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+"," ").strip();
            if (!plain[i].isEmpty()) seen.merge(plain[i],1,Integer::sum);
        }
        boolean[] out=new boolean[plain.length];
        for (int i=0;i+1<plain.length;i++) {
            if (plain[i].equals(plain[i+1]) || seen.getOrDefault(plain[i],0)<2 || seen.getOrDefault(plain[i+1],0)<2) continue;
            for (int j=i+2;j+1<plain.length;j++) if (plain[i].equals(plain[j]) && plain[i+1].equals(plain[j+1]))
                out[i]=out[i+1]=out[j]=out[j+1]=true;
        }
        int count=0;
        for (boolean one:out) if (one) count++;
        return count*10>out.length*7 ? new boolean[out.length] : out; // a song made of one verse has no highlight
    }
    boolean chorus(int index) { return index>=0 && index<chorus.length && chorus[index]; }

    long elapsed() { return clock.ms(); }
    /** The time to show lyrics for. */
    long now(long offset) { return clock.ms()+offset+offsetMs+(synced ? Math.round(ahead) : 0); }
    int index(long ms) {
        if (lines.isEmpty()) return -1;
        if (!synced) return durationMs<=0 ? 0 : (int)Math.clamp((long)(ms/(double)durationMs*lines.size()),0L,lines.size()-1L);
        int low=0, high=lines.size();
        while (low<high) {
            int mid=(low+high)/2;
            if (lines.get(mid).timeMs()<=ms) low=mid+1; else high=mid;
        }
        return low-1;
    }
    /** When the line after this one starts. */
    long until(int index) {
        if (index+1<lines.size()) return lines.get(index+1).timeMs();
        return Math.max(durationMs,lines.get(index).timeMs()+4000);
    }

    // Lyrics the listener pasted, and answers of LRCLIB -------------------------

    private static final java.util.regex.Pattern STAMP=java.util.regex.Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]");
    /** Reads LRC, or plain lines when there are no time stamps. Null when nothing usable is left. */
    static LyricsHud.Payload parse(String text,String source) {
        var timed=new ArrayList<Line>();
        var plain=new ArrayList<Line>();
        for (String raw:(text==null?"":text).split("\\R")) {
            String line=raw.strip();
            if (line.isEmpty() || line.length()>400 || line.matches("\\[[a-zA-Z#]+:.*]")) continue;
            var stamps=STAMP.matcher(line);
            var times=new ArrayList<Long>();
            int end=0;
            while (stamps.find() && line.substring(end,stamps.start()).isBlank()) {
                String part=stamps.group(3)==null?"":stamps.group(3);
                times.add(Long.parseLong(stamps.group(1))*60000+Long.parseLong(stamps.group(2))*1000+Long.parseLong((part+"000").substring(0,3)));
                end=stamps.end();
            }
            String words=line.substring(end).replaceAll("<\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?>","").strip();
            for (long time:times) timed.add(new Line(time,0,words.isEmpty()?REST:words,null));
            if (times.isEmpty()) plain.add(new Line(-1,0,words,null));
        }
        timed.sort(Comparator.comparingLong(Line::timeMs));
        if (timed.size()>1) return new LyricsHud.Payload(source,true,timed);
        return plain.isEmpty() ? null : new LyricsHud.Payload(source,false,plain);
    }

    // Sample -------------------------------------------------------------------

    /** Shown in the settings while nothing plays. */
    static Track sample() {
        String[] words={"Lampu kota mulai menyala","Langkah kita pelan saja","Biar malam ikut bernyanyi","Satu lagu lagi sebelum pagi",
            "Tahan sebentar rasa ini","Kita terang di tengah sepi"};
        long step=3200, start=System.nanoTime()/1000000;
        long total=step*words.length;
        var track=new Track("sample","Malam di Kota","Contoh lagu",null,total,false,()->(System.nanoTime()/1000000-start)%total);
        var lines=new ArrayList<Line>();
        for (int i=0;i<words.length;i++) lines.add(new Line(i*step,i*step+step-500,words[i],null));
        track.lyrics(new LyricsHud.Payload("",true,lines));
        return track;
    }
}

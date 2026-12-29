package otw.music;

import java.util.*;

/** Where lyrics can come from, in the order they are asked. SOURCES in bitchord_lyrics.py is the same list. */
enum LyricSource {
    LRCRED("lrc.red","Waktu tiap suku kata dari Apple Music"),
    BINI("BiniLyrics","Juga Apple Music, dengan pencarian sendiri"),
    BETTER("BetterLyrics","Waktu tiap kata untuk lagu yang sudah pernah dicari orang"),
    PORTATO("BetterLyrics Portato","Waktu karaoke dari QQ Music"),
    PLUS("LyricsPlus","Waktu tiap suku kata dari server komunitas"),
    UNISON("Unison","Lirik kiriman pendengar"),
    LRCLIB("LRCLIB","Waktu per baris, koleksinya paling lengkap"),
    YOUTUBE("YouTube Music","Waktu per baris, dari tab Lirik di video itu"),
    KUGOU("KuGou","Waktu per baris, kuat di lagu Asia"),
    GENIUS("Genius","Teks tanpa waktu, dipakai jika yang lain kosong");

    final String id=name().toLowerCase(Locale.ROOT), label, note;
    LyricSource(String label,String note) { this.label=label; this.note=note; }

    static LyricSource of(String id) {
        for (var source:values()) if (source.id.equals(id)) return source;
        return null;
    }

    /** Which sources the listener wants, most wanted first. */
    static final class Choice {
        private final List<LyricSource> order=new ArrayList<>(List.of(values()));
        private final Set<LyricSource> off=EnumSet.noneOf(LyricSource.class);
        boolean wordsFirst=true;

        List<LyricSource> order() { return List.copyOf(order); }
        boolean on(LyricSource source) { return !off.contains(source); }
        /** False when this is the last one, which stays on. */
        boolean toggle(LyricSource source) {
            if (off.remove(source)) return true;
            return off.size()<order.size()-1 && off.add(source);
        }
        /** Moves a source to this place in the list. False when it is there already. */
        boolean place(LyricSource source,int at) {
            at=Math.clamp(at,0,order.size()-1);
            if (order.indexOf(source)==at) return false;
            order.remove(source);
            order.add(at,source);
            return true;
        }
        boolean standard() { return wordsFirst && off.isEmpty() && order.equals(List.of(values())); }
        void reset() { load("",true); }

        /** Every source in its order, with a minus in front of those that are off. */
        String save() {
            var out=new StringJoiner(",");
            for (var source:order) out.add((on(source)?"":"-")+source.id);
            return out.toString();
        }
        void load(String text,boolean wordsFirst) {
            this.wordsFirst=wordsFirst;
            order.clear();
            off.clear();
            for (String part:text.split(",")) {
                var source=of(part.replaceFirst("^-",""));
                if (source==null || order.contains(source)) continue;
                order.add(source);
                if (part.startsWith("-")) off.add(source);
            }
            // A source this list does not know yet goes behind its neighbour, not to the end where it is never asked.
            for (var source:values()) if (!order.contains(source))
                order.add(source.ordinal()==0 ? 0 : order.indexOf(values()[source.ordinal()-1])+1,source);
            if (off.size()==order.size()) off.clear();
        }
        /** For the address of the music server. Empty when the server may decide. */
        String query() {
            if (standard()) return "";
            var wanted=new StringJoiner(",");
            for (var source:order) if (on(source)) wanted.add(source.id);
            return "&sources="+wanted+(wordsFirst?"":"&words=0");
        }
    }
}

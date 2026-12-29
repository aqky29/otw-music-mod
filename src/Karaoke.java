package otw.music;

import java.util.*;
import java.util.regex.*;

final class Karaoke {
    record Part(long timeMs, long endMs, String text) {}
    record Line(long timeMs, long endMs, String text, List<Part> segments) {}
    private static final Pattern WORD = Pattern.compile("[a-z]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern VOWEL = Pattern.compile("[aiueo]", Pattern.CASE_INSENSITIVE);

    // Approximate Indonesian syllables only inside a known timing interval.
    static List<String> split(String text) {
        List<String> result = new ArrayList<>();
        Matcher words = WORD.matcher(text);
        int from = 0;
        while (words.find()) {
            if (words.start() > from && !text.substring(from, words.start()).isBlank()) {
                result.add(text.substring(from, words.start()));
                from = words.start();
            }
            Matcher vowels = VOWEL.matcher(text).region(words.start(), words.end());
            int last = -1;
            while (vowels.find()) {
                int at = vowels.start();
                if (last >= 0) {
                    int cut = Math.max(last + 1, at - 1);
                    if (at - last >= 3 && Set.of("ng","ny","kh","sy").contains(
                            text.substring(at - 2, at).toLowerCase(Locale.ROOT))) cut--;
                    result.add(text.substring(from, cut));
                    from = cut;
                }
                last = at;
            }
        }
        if (from < text.length()) result.add(text.substring(from));
        return result;
    }

    /** Milliseconds for one unit of weight() in a song of middling speed. */
    static final float PACE = 230;
    private static final String SIGNS = "\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}";
    private static final Pattern PIECE = Pattern.compile("\\s*(?:[" + SIGNS + "]|[^\\s" + SIGNS + "]+)\\s*");
    private static final Pattern VOWELS = Pattern.compile("[aeiouy]+"), SILENT = Pattern.compile(".*(?:[^aeiouyl]e|[^aeiouytd]ed)");

    /** How long singing this word takes compared to others: its syllables, and a bit for every word. */
    private static float weight(String word) {
        String plain = java.text.Normalizer.normalize(word, java.text.Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        String latin = plain.replaceAll("[^a-z]", "");
        long letters = plain.codePoints().filter(Character::isLetter).count(), digits = plain.codePoints().filter(Character::isDigit).count();
        if (PIECE.matcher(word).matches() && letters == 1 && latin.isEmpty()) return 1;
        long syllables = VOWELS.matcher(latin).results().count();
        if (syllables > 1 && SILENT.matcher(latin).matches()) syllables--;
        return Math.max(1, syllables + digits + (letters - latin.length()) / 2.5f) + .5f;
    }
    /** The words of a line. Every sign counts as one in scripts without spaces. */
    private static List<String> pieces(String text) { return PIECE.matcher(text).results().map(MatchResult::group).toList(); }
    /** The last word of a line is nearly always held. */
    private static float[] weights(List<String> pieces) {
        float[] out = new float[pieces.size()];
        for (int i = 0; i < out.length; i++) out[i] = weight(pieces.get(i)) * (i == out.length - 1 ? 2 : 1);
        return out;
    }
    private static float sum(float[] all) { float sum = 0; for (float one : all) sum += one; return sum; }

    /**
     * How fast a song is sung, from the lines that follow each other without a pause. Many lines are over long before
     * the next one starts, and without this their words would crawl through the pause, far behind the singer.
     */
    static float pace(List<Line> lines) {
        var all = new ArrayList<Float>();
        for (int i = 0; i + 1 < lines.size(); i++) {
            Line line = lines.get(i);
            long gap = lines.get(i + 1).timeMs - line.timeMs;
            if (gap <= 0 || line.text == null || line.text.isBlank() || line.text.matches("[♪♫ ]+")) continue;
            all.add(gap / sum(weights(pieces(line.text))));
        }
        if (all.size() < 4) return PACE;
        Collections.sort(all);
        return Math.clamp(all.get(all.size() / 10), 60f, 600f);
    }

    static List<Part> timing(Line line, long next) { return timing(line, next, PACE); }
    static List<Part> timing(Line line, long next, float pace) {
        if (line.text == null || line.text.isBlank() || line.text.matches("[♪♫ ]+")) return List.of();
        long end = line.endMs > line.timeMs ? line.endMs : next;
        List<Part> raw = line.segments;
        if (raw == null || raw.isEmpty()) {
            var words = pieces(line.text);
            float[] weights = weights(words);
            float all = sum(weights), span = all * pace + 200, done = 0;
            if (next > line.timeMs) end = Math.min(end, next);
            // Lines with more room are sung a little slower.
            if (end > line.timeMs) span = Math.min(end - line.timeMs, span + .4f * Math.clamp(end - line.timeMs - span, 0f, 2000f));
            var guess = new ArrayList<Part>();
            for (int i = 0; i < weights.length; i++) {
                long from = line.timeMs + Math.round(span * done / all);
                done += weights[i];
                guess.add(new Part(from, line.timeMs + Math.round(span * done / all), words.get(i)));
            }
            return List.copyOf(guess);
        }
        List<Part> parts = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            Part p = raw.get(i);
            long stop = p.endMs > p.timeMs ? p.endMs :
                (i + 1 < raw.size() ? raw.get(i + 1).timeMs : end);
            List<String> pieces = split(p.text);
            if (stop <= p.timeMs || (line.endMs <= line.timeMs && p.endMs <= p.timeMs
                    && stop - p.timeMs > Math.max(4000, pieces.size() * 850L))) {
                stop = p.timeMs + Math.max(500, pieces.size() * 360L);
            }
            long span = stop - p.timeMs;
            for (int j = 0; j < pieces.size(); j++) {
                parts.add(new Part(p.timeMs + span * j / pieces.size(),
                        p.timeMs + span * (j + 1) / pieces.size(), pieces.get(j)));
            }
        }
        return List.copyOf(parts);
    }
}

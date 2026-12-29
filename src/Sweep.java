package otw.music;

import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import otw.music.Karaoke.Part;
import otw.music.Ui.Face;

/**
 * The line that is being sung, word by word. The words fill from left to right with a soft edge, rise a little
 * while they are sung, and a word that is held swells letter by letter and glows. Times are milliseconds from
 * the start of the line, lengths are parts of the font size.
 */
final class Sweep {
    /** Characters from..to. A held word is long enough to swell. */
    record Word(int from,int to,float start,float end,boolean held) {}

    private static final float EDGE=.88f, RISE=.1f, GLOW=.3f;
    private static final float SETTLE=700;

    final List<Word> words=new ArrayList<>();
    /** When every character starts and stops filling. */
    private final float[] begin,end;

    /** exact: the times come with the lyrics. Without them they are a guess, too rough to pick out held words. */
    Sweep(List<Part> parts,long lineStart,boolean exact) {
        int count=0;
        for (Part part:parts) count+=part.text().codePointCount(0,part.text().length());
        begin=new float[count];
        end=new float[count];
        int[] chars=new int[count];
        int at=0;
        float reached=0;
        for (Part part:parts) {
            int[] own=part.text().codePoints().toArray();
            float from=Math.max(reached,part.timeMs()-lineStart), to=Math.max(from,part.endMs()-lineStart);
            int ink=0, done=0;
            for (int c:own) if (!Character.isWhitespace(c)) ink++;
            for (int c:own) {
                chars[at]=c;
                begin[at]=from+(to-from)*done/Math.max(1,ink);
                if (!Character.isWhitespace(c)) done++;
                end[at]=from+(to-from)*done/Math.max(1,ink);
                at++;
            }
            if (ink>0) reached=to;
        }
        // A space fills while the singer moves on to the next word.
        for (int i=0;i<count;i++) if (Character.isWhitespace(chars[i])) {
            int next=i;
            while (next<count && Character.isWhitespace(chars[next])) next++;
            float from=i==0?0:end[i-1], to=next<count?Math.max(from,begin[next]):from;
            for (int j=i;j<next;j++) { begin[j]=from+(to-from)*(j-i)/(next-i); end[j]=from+(to-from)*(j-i+1)/(next-i); }
            i=next-1;
        }
        for (int i=0;i<count;) {
            if (Character.isWhitespace(chars[i])) { i++; continue; }
            int from=i++;
            // Scripts without spaces move letter by letter.
            if (!alone(chars[from])) while (i<count && !Character.isWhitespace(chars[i]) && !alone(chars[i])) i++;
            words.add(new Word(from,i,begin[from],end[i-1],exact && holds(Arrays.copyOfRange(chars,from,i),end[i-1]-begin[from])));
        }
    }
    private static boolean alone(int c) {
        return switch (Character.UnicodeScript.of(c)) { case HAN, HIRAGANA, KATAKANA, HANGUL -> true; default -> false; };
    }
    /** Long words are sung over many notes, so they need more time before one of them counts as held. */
    private static boolean holds(int[] word,float ms) {
        int letters=0;
        for (int c:word) {
            if (alone(c) || c=='-') return false;
            if (Character.isLetter(c)) letters++;
        }
        return letters>0 && letters<=8 && ms>=Math.max(1000,210*letters);
    }
    float end() { return end.length==0 ? 0 : end[end.length-1]; }

    /** How far the light has come in a row that starts with character first. x holds the places of its letters. */
    float reach(float[] x,int first,float t) {
        float at=0;
        for (int i=0;i+1<x.length;i++) {
            int c=first+i;
            if (t<begin[c]) return at;
            at=t>=end[c] ? x[i+1] : x[i]+(x[i+1]-x[i])*(t-begin[c])/(end[c]-begin[c]);
        }
        return x.length<2 || t>=end[first+x.length-2] ? Float.MAX_VALUE : at;
    }
    /** Up while the word is sung, down again after it. Short words hardly move. */
    static float lift(Word word,float t) {
        float length=word.end-word.start;
        float up=Fx.smooth((t-word.start)/Math.clamp(length,250,SETTLE)), down=1-Fx.smooth((t-word.end)/SETTLE);
        return up*down*(.4f+.6f*Fx.smooth((length-150)/750));
    }
    /** How much letter i of n has swollen, 0..1. One letter after the other, and all are back before the next line. */
    static float swell(Word word,int i,int n,float t) {
        float length=Math.min(3000,word.end-word.start), p=(t-word.start-.09f*length*i)/(1.5f*length);
        return p<=0 ? 0 : p<.25f ? Fx.smooth(p/.25f) : p<.3f ? 1 : 1-Fx.smooth((p-.3f)/.45f);
    }

    /**
     * Words on their way in or out. shown holds how far each word of the line is there, 0..1. A word that is not
     * quite there is blurred and stands rise times the font size lower.
     */
    record Entry(float[] shown,float rise) {}

    /**
     * Draws one row of the line.
     * @param x places of the letters, @param first the character the row starts with
     * @param lit strength of what has been sung, @param dim of the rest
     */
    void draw(GuiGraphicsExtractor g,String text,float[] x,int first,int left,int baseline,Face face,int rgb,float lit,float dim,float t,boolean shadow) {
        draw(g,text,x,first,left,baseline,face,rgb,rgb,lit,dim,t,shadow,null);
    }
    void draw(GuiGraphicsExtractor g,String text,float[] x,int first,int left,int baseline,Face face,int rgb,int light,float all,float rest,float t,boolean shadow,Entry entry) {
        int count=x.length-1;
        float em=face.px(), reach=reach(x,first,t);
        var pose=g.pose();
        for (int k=0;k<words.size();k++) {
            Word word=words.get(k);
            int from=Math.max(0,word.from-first), to=Math.min(count,word.to-first);
            if (from>=to) continue;
            float there=entry==null ? 1 : entry.shown[k], lit=all*there*there, dim=rest*there*there;
            if (there<=0) continue;
            if (there<1) {
                pose.pushMatrix();
                pose.translate(0,(1-there)*entry.rise*em);
                Ui.glow(g,cut(text,from,to),left+x[from],baseline,face,Fx.argb(rgb,1.5f*Math.max(rest,all*.5f*Math.min(1,Math.max(0,t-word.start)/200))*(1-there)*Math.min(1,there*3)));
            }
            float lift=lift(word,t)*(entry==null?RISE:RISE*.6f)*em, length=word.end-word.start, since=t-word.start;
            boolean busy=since>-200 && t<word.end+Math.max(SETTLE,1.6f*length);
            // Half a space on both sides belongs to the word, for letters that lean over.
            float lo=from==0 ? 0 : blank(text,from-1) ? (x[from-1]+x[from])/2 : x[from];
            float hi=to==count ? Float.MAX_VALUE : blank(text,to) ? (x[to]+x[to+1])/2 : x[to];
            if (word.held && busy) {
                float strength=Math.clamp((length-400)/2600,0f,1f);
                for (int i=from;i<to;i++) {
                    String letter=letter(text,i);
                    float swell=swell(word,i-from,to-from,t), size=1+swell*(.05f+.06f*strength), centre=(x[i]+x[i+1])/2;
                    float lean=((x[i]+x[i+1]-x[from]-x[to])/Math.max(1,x[to]-x[from]))*(size-1)*.7f*em;
                    float cx=left+centre;
                    pose.pushMatrix();
                    pose.translate(cx+lean,baseline-lift-swell*.05f*em);
                    pose.scale(size,size);
                    pose.translate(-cx,-baseline);
                    if (shadow) shade(g,letter,left+x[i],baseline,face,lit,0,Float.MAX_VALUE);
                    if (swell>.02f) Ui.glow(g,letter,left+x[i],baseline,face,Fx.argb(light,lit*swell*(.4f+.45f*strength)));
                    strip(g,letter,left+x[i],baseline,face,rgb,lit,dim,reach-x[i],Math.min(EDGE*em,reach),0,Float.MAX_VALUE,x[i+1]-x[i]);
                    pose.popMatrix();
                }
                if (there<1) pose.popMatrix();
                continue;
            }
            pose.pushMatrix();
            pose.translate(0,-lift);
            if (shadow) shade(g,text,left,baseline,face,lit,lo,hi);
            float fade=since<=0 ? 0 : Fx.smooth(since/160)*(1-Fx.smooth(since/Math.max(1200,1.2f*length)));
            if (fade>.02f) Ui.glow(g,cut(text,from,to),left+x[from],baseline,face,Fx.argb(light,lit*GLOW*fade*Math.clamp((reach-x[from])/(x[to]-x[from]),0f,1f)));
            strip(g,text,left,baseline,face,rgb,lit,dim,reach,Math.min(EDGE*em,reach),lo,hi,x[count]);
            pose.popMatrix();
            if (there<1) pose.popMatrix();
        }
    }
    private static boolean blank(String text,int i) { return Character.isWhitespace(text.codePointAt(text.offsetByCodePoints(0,i))); }
    private static String letter(String text,int i) { return Character.toString(text.codePointAt(text.offsetByCodePoints(0,i))); }
    private static String cut(String text,int from,int to) { return text.substring(text.offsetByCodePoints(0,from),text.offsetByCodePoints(0,to)); }
    private static void shade(GuiGraphicsExtractor g,String text,float x,int baseline,Face face,float a,float lo,float hi) {
        Ui.text(g,text,x+Ui.hair(face),baseline+Ui.hair(face),face,Ui.alpha(0xFF000000,a*.7f),lo,hi);
    }
    /** Fill an independently projected word in its own coordinates. */
    static void fillWord(GuiGraphicsExtractor g,String text,Face face,int rgb,float dim,float reach,float width) {
        if (reach<=0 || reach>=width || !Ui.divisible(text,face)) {
            Ui.text(g,text,0,0,face,Fx.argb(rgb,reach>0 ? 1 : dim));
            return;
        }
        strip(g,text,0,0,face,rgb,1,dim,reach,Math.min(EDGE*face.px(),reach),0,Float.MAX_VALUE,width);
    }
    /** Text between lo and hi: bright up to reach, then fading over edge to dim. */
    private static void strip(GuiGraphicsExtractor g,String text,float x,int baseline,Face face,int rgb,float lit,float dim,float reach,float edge,float lo,float hi,float wide) {
        if (reach>=Math.min(hi,wide)) { Ui.text(g,text,x,baseline,face,Fx.argb(rgb,lit),lo,hi); return; }
        if (reach>lo) Ui.text(g,text,x,baseline,face,Fx.argb(rgb,lit),lo,reach);
        float at=Math.max(lo,reach), stop=Math.min(Math.min(hi,wide),reach+edge), step=Math.max(1.5f,Math.min(4,edge/14)); // wider steps show in large letters
        while (at<stop) {
            float next=Math.min(stop,at+step);
            Ui.text(g,text,x,baseline,face,Fx.argb(rgb,dim+(lit-dim)*(1-Fx.smooth(((at+next)/2-reach)/edge))),at<=0?0:at,next);
            at=next;
        }
        Ui.text(g,text,x,baseline,face,Fx.argb(rgb,dim),at,hi);
    }
    /** Pictures take a frame to appear, so the letters and glows of the next line are made before it starts. One word each call. */
    boolean prepare(String text,int first,float[] x,Face face,int word) {
        if (word>=words.size()) return false;
        Word next=words.get(word);
        int from=Math.max(0,next.from-first), to=Math.min(x.length-1,next.to-first);
        if (from>=to) return true;
        if (next.held) for (int i=from;i<to;i++) { Ui.prepare(letter(text,i),face,x[i]); Ui.glow(null,letter(text,i),0,0,face,-1); }
        else Ui.glow(null,cut(text,from,to),0,0,face,-1);
        return true;
    }
}

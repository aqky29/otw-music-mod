package otw.music;

import java.util.Random;
import otw.music.Style.Effect;

/** Paints the letters of one line. The screen and the world share it, so an effect looks the same in both. */
final class Fx {
    private Fx() {}

    /** Positions are in font units from the start of the line, y grows downwards, z grows towards the reader. */
    interface Pen {
        void glyph(String text,float x,float y,float z,int argb);
        /** Letters from..to of a line, where x is the place of the first one. */
        default void part(Letters line,int from,int to,float x,float y,float z,int argb) { glyph(line.join(from,to),x,y,z,argb); }
        void spark(float x,float y,float z,float size,int argb);
    }
    /**
     * Letters with their places. x has one entry more than there are letters: the end of the last one.
     * first, left and total tell a word where it stands in its line, so colours run on from word to word.
     */
    record Letters(String all,String[] text,float[] x,int first,float left,float total) {
        int count() { return text.length; }
        float width() { return x[text.length]; }

        interface Measure { float width(String text); }
        static Letters of(String line,boolean separable,Measure measure) {
            String[] parts=!separable ? new String[]{line} : line.codePoints().mapToObj(Character::toString).toArray(String[]::new);
            float[] x=new float[parts.length+1];
            for (int i=0;i<parts.length;i++) x[i+1]=x[i]+measure.width(parts[i]);
            return new Letters(line,parts,x,0,0,x[parts.length]);
        }
        static Letters of(String line,boolean separable,Ui.Face face) {
            if (!separable) return of(line,false,text->Ui.width(text,face));
            float[] x=Ui.places(line,face);
            return new Letters(line,line.codePoints().mapToObj(Character::toString).toArray(String[]::new),x,0,0,x[x.length-1]);
        }
        /** Some of the letters, starting at zero again. */
        Letters part(int from,int to) {
            float[] places=new float[to-from+1];
            for (int i=from;i<=to;i++) places[i-from]=x[i]-x[from];
            return new Letters(join(from,to),java.util.Arrays.copyOfRange(text,from,to),places,first+from,left+x[from],total);
        }
        String join(int from,int to) { return String.join("",java.util.Arrays.asList(text).subList(from,to)); }
    }

    static boolean moves(Effect fx) {
        return switch (fx) { case NONE, OUTLINE, DEPTH, RETRO -> false; default -> true; };
    }

    /**
     * @param lit brightness of every letter, or null for a line that is fully lit
     * @param em size of the font in the units of the pen
     * @param power 0..1
     */
    static void draw(Effect fx,float power,int argb,Letters line,float[] lit,float em,double time,Pen pen,boolean shadow) {
        int n=line.count();
        if (n==0 || argb>>>24==0) return;
        int rgb=argb&0xFFFFFF;
        float alpha=(argb>>>24)/255f, back=-em*.012f;
        float edge=em*(.045f+.05f*power);
        switch (fx) {
            case NONE -> {
                if (shadow) copy(line,lit,pen,em*.05f,em*.06f,back,0x000000,alpha*.55f);
                copy(line,lit,pen,0,0,0,rgb,alpha);
            }
            case OUTLINE -> {
                // Dim letters would drown in the dark edge, so they keep more of their colour and less of the edge.
                float[] inside=lit;
                if (lit!=null) {
                    inside=lit.clone();
                    for (int i=0;i<n;i++) inside[i]=1-(1-lit[i])*.62f;
                }
                around(line,lit,pen,edge,back,0x08090B,alpha*.92f,8);
                copy(line,inside,pen,0,0,0,rgb,alpha);
            }
            case NEON -> {
                float hum=.88f+.12f*(float)Math.sin(time*7)*(float)Math.sin(time*2.3);
                around(line,lit,pen,em*(.11f+.13f*power),back*2,rgb,alpha*.13f*hum*(.5f+power),8);
                around(line,lit,pen,em*(.05f+.05f*power),back,rgb,alpha*.24f*hum*(.5f+power),8);
                copy(line,lit,pen,0,0,0,mix(rgb,0xFFFFFF,.45f+.35f*power),alpha);
            }
            case DEPTH -> {
                int layers=2+Math.round(power*4);
                for (int i=layers;i>0;i--)
                    copy(line,lit,pen,i*em*.035f,i*em*.035f,back*i,mix(rgb,0x000000,.45f+.35f*i/layers),alpha);
                copy(line,lit,pen,0,0,0,rgb,alpha);
            }
            case RETRO -> {
                float d=em*(.05f+.05f*power);
                copy(line,lit,pen,2*d,2*d,back*2,0x2B1B6B,alpha*.9f);
                copy(line,lit,pen,d,d,back,0xFF3D8B,alpha);
                copy(line,lit,pen,0,0,0,mix(rgb,0xFFE27A,.35f),alpha);
            }
            default -> letters(fx,power,rgb,alpha,line,lit,em,time,pen,back,edge,shadow);
        }
    }

    private static void letters(Effect fx,float power,int rgb,float alpha,Letters line,float[] lit,float em,double time,Pen pen,
                                float back,float edge,boolean shadow) {
        int n=line.count();
        long beat=(long)(time*9);
        if (fx==Effect.GOLD || fx==Effect.ICE || fx==Effect.CANDY || fx==Effect.RAINBOW)
            around(line,lit,pen,edge*.8f,back,fx==Effect.GOLD?0x3A2203:fx==Effect.ICE?0x0C2C4A:0x101114,alpha*.75f,fx==Effect.RAINBOW?4:8);
        else if (shadow && fx!=Effect.GHOST) copy(line,lit,pen,em*.05f,em*.06f,back,0x000000,alpha*.5f);
        float width=Math.max(1,line.total);
        for (int i=0;i<n;i++) {
            float x=line.x[i], a=alpha*(lit==null?1:lit[i]), at=(line.left+(x+line.x[i+1])/2)/width;
            int k=i+line.first;
            if (a<.02f || line.text[i].isBlank()) continue;
            String letter=line.text[i];
            switch (fx) {
                case GOLD -> {
                    // A shine crosses the line every three seconds.
                    float shine=Math.max(0,1-Math.abs(at*1.4f-(float)(time*.55%1.8))*4);
                    int base=mix(0xFFC23C,0xFFE59A,.5f+.5f*(float)Math.sin(k*1.7));
                    pen.glyph(letter,x,0,0,argb(mix(base,0xFFFFFF,shine*(.4f+.5f*power)),a));
                }
                case ICE -> {
                    float glint=Math.max(0,(float)Math.sin(time*2.2+k*2.4)-.75f)*4;
                    pen.glyph(letter,x,0,0,argb(mix(mix(0x6CCBFF,0xE2F7FF,at),0xFFFFFF,glint*power),a));
                }
                case FIRE -> {
                    float heat=.5f+.5f*(float)(Math.sin(time*9+k*1.9)*Math.sin(time*5.3+k*.7));
                    float rise=em*(.05f+.12f*power);
                    pen.glyph(letter,x+wobble(k,time*6)*em*.03f,-rise*(.6f+heat),back*2,argb(0xFF4A1C,a*.28f*(.5f+power)));
                    pen.glyph(letter,x+wobble(k+9,time*7)*em*.02f,-rise*.5f*(.6f+heat),back,argb(0xFF8A1F,a*.42f*(.5f+power)));
                    pen.glyph(letter,x,0,0,argb(mix(0xFF7A2A,0xFFE36B,heat),a));
                }
                case RAINBOW -> pen.glyph(letter,x,0,0,argb(mix(rgb,hue((float)(at*.8-time*.18)),.35f+.65f*power),a));
                case CANDY -> {
                    int[] mints={0xFF8FC7,0xFFF3F8,0x9BE8F0,0xFFE08A};
                    float step=(float)(k*.5+time*1.2);
                    int from=Math.floorMod((int)Math.floor(step),4);
                    pen.glyph(letter,x,0,0,argb(mix(rgb,mix(mints[from],mints[(from+1)%4],smooth(step-(float)Math.floor(step))),.4f+.6f*power),a));
                }
                case GLITCH -> {
                    Random jump=new Random(beat*31+k*7L);
                    Random tear=new Random(beat*17);
                    boolean torn=tear.nextInt(5)==0 && Math.abs(at-tear.nextFloat())<.22f;
                    float split=em*(.03f+.05f*power), dx=torn?(tear.nextFloat()-.5f)*em*.5f*power:0, dy=torn&&jump.nextInt(3)==0?em*.12f*power:0;
                    pen.glyph(letter,x+dx-split,dy,back,argb(0xFF2E63,a*.6f));
                    pen.glyph(letter,x+dx+split,dy,back,argb(0x21E6FF,a*.6f));
                    pen.glyph(letter,x+dx,dy,0,argb(rgb,a));
                }
                case GHOST -> {
                    float fade=.62f+.38f*(float)Math.sin(time*1.7+k*.45), drift=em*.08f*power;
                    float sway=(float)Math.sin(time*1.1+k*.3)*drift;
                    pen.glyph(letter,x+sway*2,-drift,back*2,argb(rgb,a*.16f));
                    pen.glyph(letter,x-sway*2,drift*.5f,back,argb(rgb,a*.16f));
                    pen.glyph(letter,x,sway,0,argb(mix(rgb,0xFFFFFF,.35f),a*(1-power*.55f*(1-fade))));
                }
                case SHAKE -> {
                    float reach=em*.07f*power;
                    pen.glyph(letter,x+wobble(k,time*13)*reach,wobble(k+40,time*13)*reach,0,argb(rgb,a));
                }
                case WAVE -> pen.glyph(letter,x,(float)Math.sin(time*4-k*.55)*em*.13f*power,0,argb(rgb,a));
                default -> pen.glyph(letter,x,0,0,argb(rgb,a));
            }
        }
        if (fx==Effect.SPARKLE || fx==Effect.ICE && power>.5f) {
            int stars=Math.min(9,2+Math.round(line.width()/em*(fx==Effect.ICE?.12f:.3f)*(.4f+power)));
            for (int s=0;s<stars;s++) {
                // Every star lives for its own second and then moves on.
                double life=time*.8+s*.37;
                Random spot=new Random((long)Math.floor(life)*131+s+line.first*17L);
                float part=(float)(life-Math.floor(life)), glow=(float)Math.sin(part*Math.PI);
                pen.spark(spot.nextFloat()*line.width(),-em*(.95f*spot.nextFloat()-.12f),-back,em*.24f*glow*(.5f+.5f*power),argb(0xFFFFFF,alpha*glow));
            }
        }
    }

    /** The whole line shifted. Letters of the same brightness go in one piece, so a layer stays cheap. */
    private static void copy(Letters line,float[] lit,Pen pen,float dx,float dy,float z,int rgb,float alpha) {
        int n=line.count();
        for (int from=0;from<n;) {
            int to=from+1;
            while (to<n && (lit==null || Math.abs(lit[to]-lit[from])<.01f)) to++;
            float a=alpha*(lit==null?1:lit[from]);
            if (a>=.02f) pen.part(line,from,to,line.x[from]+dx,dy,z,argb(rgb,a));
            from=to;
        }
    }
    private static void around(Letters line,float[] lit,Pen pen,float r,float z,int rgb,float alpha,int copies) {
        for (int i=0;i<copies;i++) {
            double angle=Math.PI*2*i/copies;
            copy(line,lit,pen,(float)Math.cos(angle)*r,(float)Math.sin(angle)*r,z,rgb,alpha);
        }
    }

    // Colours ------------------------------------------------------------------

    static int argb(int rgb,float alpha) { return Math.round(255*Math.clamp(alpha,0f,1f))<<24 | rgb&0xFFFFFF; }
    static int mix(int from,int to,float part) {
        float p=Math.clamp(part,0f,1f);
        int out=0;
        for (int shift=0;shift<=16;shift+=8) {
            int a=from>>shift&255, b=to>>shift&255;
            out|=Math.round(a+(b-a)*p)<<shift;
        }
        return out;
    }
    static int hue(float turn) { return java.awt.Color.HSBtoRGB(turn,.62f,1)&0xFFFFFF; }
    /** The curve of a CSS cubic-bezier(x1,y1,x2,y2). */
    static float bezier(float x1,float y1,float x2,float y2,float t) {
        if (t<=0 || t>=1) return t<=0 ? 0 : 1;
        float low=0, high=1, s=t;
        for (int i=0;i<18;i++) {
            float x=3*(1-s)*(1-s)*s*x1+3*(1-s)*s*s*x2+s*s*s;
            if (x<t) low=s; else high=s;
            s=(low+high)/2;
        }
        return 3*(1-s)*(1-s)*s*y1+3*(1-s)*s*s*y2+s*s*s;
    }
    /** Leaves slowly, arrives softly. For lines that change places. */
    static float ease(float t) { return bezier(.41f,0,.12f,.99f,t); }
    static float smooth(float t) { t=Math.clamp(t,0f,1f); return t*t*(3-2*t); }
    /** Smooth noise between -1 and 1. */
    static float wobble(int seed,double t) {
        long cell=(long)Math.floor(t);
        return dice(seed,cell)+(dice(seed,cell+1)-dice(seed,cell))*smooth((float)(t-cell));
    }
    private static float dice(int seed,long cell) {
        long h=(seed*0x9E3779B97F4A7C15L)^(cell*0xC2B2AE3D27D4EB4FL);
        h^=h>>>31; h*=0xD6E8FEB86659FD93L; h^=h>>>32;
        return (h&0xFFFF)/32767.5f-1;
    }
}

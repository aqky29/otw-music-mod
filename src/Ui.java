package otw.music;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import java.awt.*;
import java.awt.font.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.invoke.*;
import java.util.*;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.resources.Identifier;

/**
 * Drawing kit for the panel and the HUD. Everything is laid out in physical pixels and
 * rasterised at its final size, because the game does not smooth scaled textures.
 */
final class Ui {
    private Ui() {}

    static final int BG=0xFF121316, RAISED=0xFF1B1D21, HOVER=0xFF24262B, LINE=0xFF25272C,
        TEXT=0xFFF4F5F7, SUB=0xFFB1B6BF, FAINT=0xFF868C97, ACCENT=0xFF7BE3C4, INK=0xFF101114;

    /** Physical screen size, Minecraft's GUI scale, and pixels per layout unit. */
    static int width=1280, height=800, gui=1;
    static float scale=1;
    /** Multiplies the opacity of text, shapes and icons while the HUD fades. */
    static float fade=1;

    static int dp(float units) { return Math.round(units*scale); }

    static void measure(int guiWidth, int guiHeight) {
        var window=Minecraft.getInstance().getWindow();
        gui=window==null ? 1 : Math.max(1,window.getGuiScale());
        width=guiWidth*gui;
        height=guiHeight*gui;
        // 1280x800 is the reference. Small windows keep readable text and lose margins instead.
        float fit=Math.min(width/1280f,height/800f);
        float next=Math.max(fit,Math.min(.88f,Math.min(width/740f,height/470f)));
        next=Math.clamp(next,.6f,4f);
        if (next!=scale) {
            scale=next;
            shapes.values().forEach(Picture::drop);
            shapes.clear();
        }
    }
    static void begin(GuiGraphicsExtractor g) {
        measure(g.guiWidth(),g.guiHeight());
        g.pose().pushMatrix();
        g.pose().scale(1f/gui,1f/gui);
    }
    static void end(GuiGraphicsExtractor g) { g.pose().popMatrix(); }

    // Text ------------------------------------------------------------------

    /** family: r and b are the interface font, mc is the font of the game, the others are lyric fonts. */
    record Face(String family, float units) {
        Face(boolean bold, float units) { this(bold?"b":"r",units); }
        int px() {
            int want=dp(units);
            return family.equals("mc") ? Math.max(1,Math.round(want/9.5f))*10 : Math.max(8,want); // the game's font only fits whole multiples
        }
        boolean plain() { return family.length()==1 || family.equals("air"); }
        boolean heavy() { return !family.equals("r") && !family.equals("air"); }
        String key() { return family+px(); }
        /** For characters the lyric font does not have. */
        Face spare() { return new Face(true,units); }
    }
    static final Face TITLE=new Face(true,26), HEADING=new Face(true,16), STRONG=new Face(true,14.5f),
        BODY=new Face(false,14), SMALL=new Face(false,13), TINY=new Face(true,12);

    private static final Map<String,Font> files=new HashMap<>(), sized=new HashMap<>();
    /** The file of a font, at a size of one. */
    static Font lyricFont(String family) {
        return files.computeIfAbsent(family,name->{
            String file=switch (name) { case "r" -> "otw-sans-regular"; case "b", "mc" -> "otw-sans-bold"; default -> name; };
            try (var in=Ui.class.getResourceAsStream("/assets/otwmusic/font/"+file+".ttf")) {
                return Font.createFont(Font.TRUETYPE_FONT,in);
            } catch (IOException | FontFormatException e) { throw new IllegalStateException("OTW Music font "+name,e); }
        });
    }
    private static Font sized(Face face) {
        return sized.computeIfAbsent(face.key(),key->{
            float larger=switch (face.family) { case "hand" -> 1.2f; case "italic" -> 1.16f; default -> 1; }; // to look as big as the others
            Font font=lyricFont(face.family).deriveFont(face.px()*larger);
            if (face.family.equals("air")) return font.deriveFont(Map.of(TextAttribute.TRACKING,.095f,TextAttribute.KERNING,TextAttribute.KERNING_ON));
            return font.deriveFont(Map.of(TextAttribute.KERNING,TextAttribute.KERNING_ON));
        });
    }
    /** The bundled font has Latin, Greek and Cyrillic. Other scripts use a font of the system. */
    private static boolean bundled(int c) {
        return c<0x514 || c>=0x1E00 && c<0x1F00 || c>=0x2010 && c<0x2045 || c>=0x20A0 && c<0x20BB || c==0x2122 || c>=0x2190 && c<0x2194;
    }
    private static final FontRenderContext METRICS=new FontRenderContext(null,true,true);

    /**
     * Text in one font. It is drawn here and not by the game, whose text shader throws away every pixel
     * below a tenth of full strength. Those are the pixels that make the edge of a small letter smooth.
     */
    private static final class Run {
        final String text;
        /** Null for the font of the game, drawn zoom times as large. */
        final Font font;
        final int zoom;
        final float width;
        private final boolean snap;
        /** White letters, by quarter of a pixel to the right, first for light and then for dark ink. */
        private final Ink[] inks=new Ink[8];

        Run(String text, Font font, int zoom, boolean snap) {
            this.text=text; this.font=font; this.zoom=zoom; this.snap=snap;
            width=font==null ? Minecraft.getInstance().font.getSplitter().stringWidth(text)*zoom : new TextLayout(text,font,METRICS).getAdvance();
        }
        /** Lower case letters that end between two pixels look blurred, so small text is stretched to the next whole one. */
        private static float tall(Font font) {
            double x=-font.createGlyphVector(METRICS,"x").getOutline().getBounds2D().getY(), stretch=Math.round(x)/x;
            return x<20 && Math.abs(stretch-1)<.1 ? (float)stretch : 1;
        }
        void draw(GuiGraphicsExtractor g, float x, int baseline, int color, float from, float to) {
            int left=(int)Math.floor(x), slot=prepare((int)((x-left)*4),color);
            Ink ink=inks[slot];
            // A new picture is there one frame later. Until then, take one that is off by less than a pixel.
            for (int i=0;i<8 && ink.picture!=null && !ink.picture.ready;i++) if (inks[i]!=null) ink=inks[i];
            if (ink.picture==null) return;
            int start=left+ink.x, end=start+ink.w;
            int lo=from<=0 ? start : Math.max(start,Math.round(x+from)), hi=to>=width ? end : Math.min(end,Math.round(x+to));
            if (hi>lo) ink.picture.tint(g,lo,baseline+ink.y,hi-lo,ink.h,lo-start,ink.w,color);
        }
        void prepare(int color) { if (font!=null) prepare(0,color); }
        private int prepare(int quarter, int color) {
            boolean dark=(color>>16&255)*3+(color>>8&255)*6+(color&255)<900;
            int slot=quarter+(dark?4:0);
            if (inks[slot]==null) inks[slot]=ink(quarter/4f,dark);
            return slot;
        }
        private Ink ink(float shift, boolean dark) {
            Shape shape=new TextLayout(text,font,METRICS).getOutline(new AffineTransform(1,0,0,snap?tall(font):1,shift,0));
            Rectangle box=shape.getBounds();
            if (box.isEmpty()) return new Ink(null,0,0,0,0);
            var image=new BufferedImage(box.width,box.height,BufferedImage.TYPE_INT_ARGB);
            Graphics2D p=image.createGraphics();
            p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            p.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,RenderingHints.VALUE_STROKE_PURE);
            p.translate(-box.x,-box.y);
            p.setColor(Color.WHITE);
            p.fill(shape);
            p.dispose();
            // Light letters on a dark ground come out thinner than they are.
            if (!dark) for (int j=0;j<box.height;j++) for (int i=0;i<box.width;i++)
                image.setRGB(i,j,(int)Math.round(255*Math.pow((image.getRGB(i,j)>>>24)/255.,.78))<<24 | 0xFFFFFF);
            return new Ink(new Picture("text/"+serial++).fill(image,true),box.x,box.y,box.width,box.height);
        }
        private Ink glow;
        /** The light around the letters. Made on the first call, also when there is nothing to draw on yet. */
        void glow(GuiGraphicsExtractor g, float x, int baseline, int color) {
            if (glow==null) {
                Shape shape=new TextLayout(text,font,METRICS).getOutline(null);
                Rectangle box=shape.getBounds();
                int soft=Math.max(1,Math.round(font.getSize2D()*.09f)), pad=3*soft+1;
                if (box.isEmpty()) glow=new Ink(null,0,0,0,0);
                else {
                    int w=box.width+2*pad, h=box.height+2*pad;
                    var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
                    Graphics2D p=image.createGraphics();
                    p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                    p.translate(pad-box.x,pad-box.y);
                    p.setColor(Color.WHITE);
                    p.fill(shape);
                    p.dispose();
                    glow=new Ink(new Picture("text/"+serial++).fill(blurred(image,soft),true),box.x-pad,box.y-pad,w,h);
                }
            }
            if (g==null || glow.picture==null) return;
            int left=Math.round(x);
            glow.picture.tint(g,left+glow.x,baseline+glow.y,glow.w,glow.h,0,glow.w,color);
        }
        boolean shown() {
            for (Ink ink:inks) if (ink!=null && (ink.picture==null || ink.picture.ready)) return true;
            return false;
        }
        void drop() {
            for (Ink ink:inks) if (ink!=null && ink.picture!=null) ink.picture.drop();
            if (glow!=null && glow.picture!=null) glow.picture.drop();
        }
    }
    private record Ink(Picture picture, int x, int y, int w, int h) {}
    /** Three passes of a moving average come close to a Gaussian. The result is a bit stronger, to be seen around thin letters. */
    static BufferedImage blurred(BufferedImage image, int r) {
        int w=image.getWidth(), h=image.getHeight();
        float[] a=new float[w*h];
        for (int i=0;i<a.length;i++) a[i]=image.getRGB(i%w,i/w)>>>24;
        a=average(a,w,h,r);
        for (int i=0;i<a.length;i++) image.setRGB(i%w,i/w,Math.clamp(Math.round(a[i]*1.5f),0,255)<<24 | 0xFFFFFF);
        return image;
    }
    static float[] average(float[] a, int w, int h, int r) {
        float[] b=new float[w*h];
        for (int pass=0;pass<6;pass++) {
            boolean across=pass%2==0;
            int lines=across?h:w, size=across?w:h, step=across?1:w, skip=across?w:1;
            for (int line=0;line<lines;line++) {
                float sum=0;
                int base=line*skip;
                for (int i=-r;i<size;i++) {
                    if (i+r<size) sum+=a[base+(i+r)*step];
                    if (i-r-1>=0) sum-=a[base+(i-r-1)*step];
                    if (i>=0) b[base+i*step]=sum/(2*r+1);
                }
            }
            float[] swap=a; a=b; b=swap;
        }
        return a;
    }
    private static int serial;

    private record Key(String text, String face) {}
    private static final Map<Key,java.util.List<Run>> runs=new LinkedHashMap<>(64,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Key,java.util.List<Run>> e) {
            if (size()<=700) return false;
            e.getValue().forEach(Run::drop);
            return true;
        }
    };
    /** Apart from runs, because measuring asks for many texts that are never drawn. */
    private static final Map<Key,Float> widths=lru(3000);
    private static final Map<String,String> fitted=lru(500);
    private static <K,V> Map<K,V> lru(int limit) {
        return new LinkedHashMap<>(64,.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K,V> e) { return size()>limit; }
        };
    }
    /** 0: the font of the face, 1: the interface font, 2: a font of the system. */
    private static int owner(int c, Face face) {
        if (face.family.equals("mc")) return c<0x250 || bundled(c) ? 0 : 2;
        if (!face.plain() && c!=' ' && (lyricFont(face.family).canDisplay(c))) return 0;
        return !bundled(c) ? 2 : face.plain() || c==' ' ? 0 : 1;
    }
    private static java.util.List<Run> split(String text, Face face) {
        var list=new ArrayList<Run>();
        for (int i=0;i<text.length();) {
            int own=owner(text.codePointAt(i),face), from=i;
            while (i<text.length() && owner(text.codePointAt(i),face)==own) i+=Character.charCount(text.codePointAt(i));
            String part=text.substring(from,i);
            if (own==0 && face.family.equals("mc")) list.add(new Run(part,null,face.px()/10,false));
            else if (own<2) list.add(new Run(part,sized(own==0?face:face.spare()),1,true));
            else list.add(new Run(part,system(part,face),Math.max(2,Math.round(face.px()/9f)),false));
        }
        return list;
    }
    private static java.util.List<Run> runs(String text, Face face) { return runs.computeIfAbsent(new Key(text,face.key()),key->split(text,face)); }

    private static final String[] FAMILIES={"Yu Gothic UI","Malgun Gothic","Microsoft YaHei UI","Microsoft JhengHei UI",
        "Segoe UI","Segoe UI Symbol","Leelawadee UI","Nirmala UI","Hiragino Sans","Apple SD Gothic Neo","PingFang SC",
        "Noto Sans CJK JP","Noto Sans CJK KR","Noto Sans CJK SC","Noto Sans",Font.SANS_SERIF};
    /** First installed family with every character, or null. */
    private static Font system(String text, Face face) {
        for (String family:FAMILIES) {
            Font font=new Font(family,face.heavy()?Font.BOLD:Font.PLAIN,face.px());
            if (font.getFamily(Locale.ROOT).equalsIgnoreCase(family) && font.canDisplayUpTo(text)<0) return font;
        }
        return null;
    }
    /** Scripts whose letters join or stack must be drawn as whole lines. */
    static boolean separable(String text) {
        return text.codePoints().allMatch(c->bundled(c) || switch (Character.UnicodeScript.of(c)) {
            case HAN, HIRAGANA, KATAKANA, HANGUL, COMMON -> true;
            default -> false;
        });
    }
    static float width(String text, Face face) {
        return widths.computeIfAbsent(new Key(text,face.key()),key->{
            float sum=0;
            for (Run run:split(text,face)) sum+=run.width;
            return sum;
        });
    }
    /** Where every character starts, and the end of the last one. */
    static float[] places(String text, Face face) {
        int count=text.codePointCount(0,text.length()), at=0;
        float[] x=new float[count+1];
        for (Run run:split(text,face)) {
            int size=run.text.codePointCount(0,run.text.length());
            float start=x[at];
            var letters=run.font==null ? null : run.font.layoutGlyphVector(METRICS,run.text.toCharArray(),0,run.text.length(),Font.LAYOUT_LEFT_TO_RIGHT);
            boolean single=letters!=null && letters.getNumGlyphs()==size;
            for (int i=1;i<size;i++) x[at+i]=start+(single ? (float)letters.getGlyphPosition(i).getX()
                : new Run(run.text.substring(0,run.text.offsetByCodePoints(0,i)),run.font,run.zoom,false).width);
            at+=size;
            x[at]=start+run.width;
        }
        return x;
    }
    static void text(GuiGraphicsExtractor g, String text, float x, int baseline, Face face, int color) {
        text(g,text,x,baseline,face,color,0,Float.MAX_VALUE);
    }
    /** Only what lies between two places, measured from the start of the text. */
    static void text(GuiGraphicsExtractor g, String text, float x, int baseline, Face face, int color, float from, float to) {
        if (fade<1) color=alpha(color,fade);
        if (text.isEmpty() || (color>>>24)<4) return;
        for (Run run:runs(text,face)) {
            if (run.font!=null) run.draw(g,x,baseline,color,from,to);
            else if (to>0 && from<run.width) {
                // The game always places the baseline seven units below the given y.
                g.pose().pushMatrix();
                g.pose().translate(Math.round(x),baseline);
                g.pose().scale(run.zoom,run.zoom);
                g.text(Minecraft.getInstance().font,run.text,0,-7,color,false);
                g.pose().popMatrix();
            }
            x+=run.width; from-=run.width; to-=run.width;
        }
    }
    private static final Map<Key,float[]> spots=lru(300);
    /**
     * Text that keeps changing, such as a time or what is being typed. Drawn letter by letter: the picture
     * of a whole new text is one frame late, so the text would blink with every change.
     */
    static void live(GuiGraphicsExtractor g, String text, float x, int baseline, Face face, int color) {
        if (!separable(text)) { text(g,text,x,baseline,face,color); return; }
        float[] at=spots.computeIfAbsent(new Key(text,face.key()),key->places(text,face));
        for (int i=0,n=0;i<text.length();n++) {
            int c=text.codePointAt(i);
            String letter=Character.toString(c);
            i+=Character.charCount(c);
            if (c==' ') continue;
            text(g,letter,x+at[n],baseline,face,color);
            // The other digits are next.
            if (c>='0' && c<='9' && !runs(letter,face).getFirst().shown())
                for (char d='0';d<='9';d++) runs(String.valueOf(d),face).getFirst().prepare(color);
        }
    }
    /** Light behind the letters, under the text itself. Without g it is only made ready. */
    static void glow(GuiGraphicsExtractor g, String text, float x, int baseline, Face face, int color) {
        if (fade<1) color=alpha(color,fade);
        for (Run run:runs(text,face)) {
            if (run.font!=null) run.glow(g,x,baseline,color);
            x+=run.width;
        }
    }
    /** Makes the picture for text that will be drawn in light ink at x. */
    static void prepare(String text, Face face, float x) {
        for (Run run:runs(text,face)) {
            if (run.font!=null) run.prepare((int)((x-(float)Math.floor(x))*4),-1);
            x+=run.width;
        }
    }
    private static final Map<Integer,Picture> discs=new HashMap<>();
    /** A round dot of any size between pixels, for things that move. */
    static void disc(GuiGraphicsExtractor g, float cx, float cy, float across, int color) {
        if (fade<1) color=alpha(color,fade);
        if (across<=0 || color>>>24==0) return;
        int size=Math.max(4,Integer.highestOneBit(Math.max(1,Math.round(across)))*2);
        var picture=discs.computeIfAbsent(size,s->{
            var image=new BufferedImage(s+2,s+2,BufferedImage.TYPE_INT_ARGB);
            Graphics2D p=image.createGraphics();
            p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            p.setColor(Color.WHITE);
            p.fill(new Ellipse2D.Float(1,1,s,s));
            p.dispose();
            for (int j=0;j<s+2;j++) for (int i=0;i<s+2;i++) image.setRGB(i,j,image.getRGB(i,j)|0xFFFFFF);
            return new Picture("ui/disc"+s).fill(image,true);
        });
        g.pose().pushMatrix();
        g.pose().translate(cx,cy);
        g.pose().scale(across/size,across/size);
        g.pose().translate(-size/2f-1,-size/2f-1);
        picture.tint(g,0,0,size+2,size+2,0,size+2,color);
        g.pose().popMatrix();
    }
    /** A whole picture around a point, at any size and angle. */
    static void sprite(GuiGraphicsExtractor g, Picture picture, int size, float cx, float cy, float w, float h, float angle, int color) {
        if (fade<1) color=alpha(color,fade);
        if (color>>>24==0 || w<=0 || h<=0) return;
        g.pose().pushMatrix();
        g.pose().translate(cx,cy);
        if (angle!=0) g.pose().rotate(angle);
        g.pose().scale(w/size,h/size);
        g.pose().translate(-size/2f,-size/2f);
        picture.tint(g,0,0,size,size,0,size,color);
        g.pose().popMatrix();
    }
    static final int SPOT=64;
    private static Picture spot;
    /** White, strongest in the middle and gone at the edge. */
    static Picture spot() {
        if (spot==null) {
            var image=new BufferedImage(SPOT,SPOT,BufferedImage.TYPE_INT_ARGB);
            for (int y=0;y<SPOT;y++) for (int x=0;x<SPOT;x++) {
                double r=Math.min(1,Math.hypot(x-(SPOT-1)/2.,y-(SPOT-1)/2.)/(SPOT/2.-1));
                image.setRGB(x,y,(int)Math.round(255*Math.exp(-4.2*r*r)*(1-r*r)*(1-r*r))<<24 | 0xFFFFFF);
            }
            spot=new Picture("ui/spot").fill(image,true);
        }
        return spot;
    }
    /** A soft spot of light, or of shade. */
    static void light(GuiGraphicsExtractor g, float cx, float cy, float w, float h, int color) { sprite(g,spot(),SPOT,cx,cy,w,h,0,color); }
    /** Whether text() can draw a part of this text. The game draws its own font as a whole. */
    static boolean divisible(String text, Face face) { return runs(text,face).stream().allMatch(run->run.font!=null); }
    /** Reuse the same antialiased glyphs on a world plane, including system-font fallback runs. */
    static void skyWord(PoseStack pose,SubmitNodeCollector out,String text,Face face,float reach,float opacity,int rgb) {
        float x=0;
        for (Run run:runs(text,face)) {
            if (run.font==null) {
                pose.pushPose();
                try {
                    pose.translate(x,0,0);
                    pose.scale(run.zoom,run.zoom,1);
                    out.submitText(pose,0,-7,net.minecraft.network.chat.Component.literal(run.text).getVisualOrderText(),
                            true,net.minecraft.client.gui.Font.DisplayMode.NORMAL,15728880,
                            Fx.argb(rgb,reach>x ? opacity : opacity*.7f),0,0);
                } finally { pose.popPose(); }
                x+=run.width;
                continue;
            }
            run.prepare(-1);
            run.glow(null,0,0,-1);
            Ink ink=run.inks[0], shade=run.glow;
            if (ink.picture!=null && ink.picture.ready()) {
                if (shade.picture!=null && shade.picture.ready()) {
                    Halo.soft(pose,out,shade.picture.id(),x+shade.x+shade.w*.5f,shade.y+shade.h*.5f+face.px()*.035f,
                        -1,shade.w,shade.h,Fx.argb(0x0D1935,.83f*opacity));
                }
                Halo.letters(pose,out,ink.picture.id(),x+ink.x,ink.y,ink.w,ink.h,reach,face.px()*.5f,rgb,opacity);
            }
            x+=run.width;
        }
    }
    /** A thin offset for shadows and heavy text. */
    static int hair(Face face) { return Math.max(1,Math.round(face.px()*.05f)); }
    static int middle(int centre, Face face) { return centre+Math.round(face.px()*.36f); }

    static String fit(String text, Face face, int max) {
        if (text==null) return "";
        return fitted.computeIfAbsent(face.key()+"|"+max+"|"+text,key->{
            if (width(text,face)<=max) return text;
            int lo=0, hi=text.codePointCount(0,text.length());
            while (lo<hi) {
                int mid=(lo+hi+1)/2;
                if (width(text.substring(0,text.offsetByCodePoints(0,mid)).stripTrailing()+"…",face)<=max) lo=mid;
                else hi=mid-1;
            }
            return text.substring(0,text.offsetByCodePoints(0,lo)).stripTrailing()+"…";
        });
    }
    /** One line, vertically centred and shortened to fit. */
    static void label(GuiGraphicsExtractor g, String text, int x, int centre, int max, Face face, int color) {
        text(g,fit(text,face,max),x,middle(centre,face),face,color);
    }
    static void centred(GuiGraphicsExtractor g, String text, int x, int centre, int w, Face face, int color) {
        String shown=fit(text,face,w);
        text(g,shown,x+Math.round((w-width(shown,face))/2),middle(centre,face),face,color);
    }

    static int alpha(int color, float a) {
        return Math.round((color>>>24)*Math.clamp(a,0f,1f))<<24 | color&0xFFFFFF;
    }

    // Shapes ----------------------------------------------------------------

    /**
     * A texture made at runtime. It appears one frame late on purpose: the Vulkan backend does not
     * align uploads, so one made between glyph uploads ends up with shifted colour channels.
     */
    static final class Picture {
        private final Identifier id;
        private boolean ready, dropped;
        Picture(String path) { id=Identifier.fromNamespaceAndPath("otwmusic",path); }
        Identifier id() { return id; }
        boolean ready() { return ready; }

        Picture fill(BufferedImage image) { return fill(image,false); }
        /** Any thread. Scheduled tasks run before the next frame is drawn. smooth: may be moved and scaled between pixels. */
        Picture fill(BufferedImage image, boolean smooth) {
            Minecraft.getInstance().schedule(()->{
                if (dropped) return;
                upload(id,image,smooth);
                ready=true;
            });
            return this;
        }
        boolean draw(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, float u0, float u1, float v0, float v1) {
            if (ready) g.blit(id,x0,y0,x1,y1,u0,u1,v0,v1);
            return ready;
        }
        /** Part of the width, times a colour. all is the width of the whole picture. */
        void tint(GuiGraphicsExtractor g, int x, int y, int w, int h, int skip, int all, int color) {
            if (!ready) return;
            try { Tinted.BLIT.invokeExact(g,id,x,y,(float)skip,0f,w,h,w,h,all,h,color); }
            catch (Throwable e) { throw new IllegalStateException("OTW Music text",e); }
        }
        void drop() {
            dropped=true;
            if (ready) Minecraft.getInstance().getTextureManager().release(id);
        }
    }
    /** The tinted blit is the same on both game versions, except for the type of its first argument. */
    private static final class Tinted {
        static final MethodHandle BLIT=find();
        private static MethodHandle find() { try {
            for (var blit:GuiGraphicsExtractor.class.getMethods()) {
                var types=blit.getParameterTypes();
                if (!blit.getName().equals("blit") || types.length!=13 || types[1]!=Identifier.class) continue;
                boolean newer=types[0].getSimpleName().equals("GuiPipeline");
                var holder=newer ? types[0] : Class.forName("net.minecraft.client.renderer.RenderPipelines");
                var pipeline=holder.getField(newer?"TEXTURED":"GUI_TEXTURED").get(null);
                return MethodHandles.insertArguments(MethodHandles.publicLookup().unreflect(blit),1,pipeline);
            }
            throw new NoSuchMethodException("blit");
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("OTW Music text",e); } }
    }
    private static final Map<String,Picture> shapes=new LinkedHashMap<>(64,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Picture> e) {
            if (size()<=600) return false; // cover colours and fades keep adding new ones
            e.getValue().drop();
            return true;
        }
    };

    private static Picture shape(String key, int w, int h, java.util.function.Consumer<Graphics2D> painter) {
        return shapes.computeIfAbsent(key,k->{
            var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
            Graphics2D g=image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,RenderingHints.VALUE_STROKE_PURE);
            painter.accept(g);
            g.dispose();
            return new Picture("ui/"+k).fill(image);
        });
    }

    static void rect(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
        if (fade<1) color=steps(alpha(color,fade));
        if (w<=0 || h<=0 || color>>>24==0) return;
        r=Math.min(r,Math.min(w,h)/2);
        if (r<2) { g.fill(x,y,x+w,y+h,color); return; }
        int d=2*r, ink=color;
        Picture disc=shape("disc_"+r+"_"+Integer.toHexString(color),d,d,p->{
            p.setColor(new Color(ink,true));
            p.fill(new Ellipse2D.Float(0,0,d,d));
        });
        for (int i=0;i<2;i++) for (int j=0;j<2;j++) {
            int px=i==0?x:x+w-r, py=j==0?y:y+h-r;
            disc.draw(g,px,py,px+r,py+r,i*.5f,i*.5f+.5f,j*.5f,j*.5f+.5f);
        }
        if (w>d) {
            g.fill(x+r,y,x+w-r,y+r,color);
            g.fill(x+r,y+h-r,x+w-r,y+h,color);
        }
        if (h>d) g.fill(x,y+r,x+w,y+h-r,color);
    }

    /** Fewer opacities, because every one needs its own corner texture. */
    private static int steps(int color) { return Math.round((color>>>24)/16f)*16>255 ? color|0xFF000000 : Math.round((color>>>24)/16f)*16<<24 | color&0xFFFFFF; }

    /** Outline of a rounded rectangle. */
    static void frame(GuiGraphicsExtractor g, int x, int y, int w, int h, int radius, int thick, int color) {
        if (fade<1) color=steps(alpha(color,fade));
        int r=Math.min(radius,Math.min(w,h)/2), d=2*r, ink=color;
        if (color>>>24==0 || w<=2*thick || h<=2*thick) return;
        if (r>1) {
            Picture ring=shape("ring_"+r+"_"+thick+"_"+Integer.toHexString(color),d,d,p->{
                p.setColor(new Color(ink,true));
                var area=new Area(new Ellipse2D.Float(0,0,d,d));
                area.subtract(new Area(new Ellipse2D.Float(thick,thick,d-2*thick,d-2*thick)));
                p.fill(area);
            });
            for (int i=0;i<2;i++) for (int j=0;j<2;j++) {
                int px=i==0?x:x+w-r, py=j==0?y:y+h-r;
                ring.draw(g,px,py,px+r,py+r,i*.5f,i*.5f+.5f,j*.5f,j*.5f+.5f);
            }
        }
        g.fill(x+r,y,x+w-r,y+thick,color);
        g.fill(x+r,y+h-thick,x+w-r,y+h,color);
        g.fill(x,y+r,x+thick,y+h-r,color);
        g.fill(x+w-thick,y+r,x+w,y+h-r,color);
    }

    static void icon(GuiGraphicsExtractor g, String name, int cx, int cy, float units, int tint) {
        int color=fade<1 ? steps(alpha(tint,fade)) : tint;
        if (color>>>24==0) return;
        int px=Math.max(8,dp(units));
        Picture icon=shape("icon_"+name+"_"+px+"_"+Integer.toHexString(color),px,px,p->{
            p.setColor(new Color(color,true));
            p.scale(px/24.,px/24.);
            // Thin strokes disappear at small sizes.
            p.setStroke(new BasicStroke(Math.max(1.7f,1.35f*24/px),BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            glyph(p,name);
        });
        int x=cx-px/2, y=cy-px/2;
        icon.draw(g,x,y,x+px,y+px,0,1,0,1);
    }

    private static void line(Graphics2D g, double... points) {
        var path=new Path2D.Double();
        path.moveTo(points[0],points[1]);
        for (int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
        g.draw(path);
    }
    private static void ring(Graphics2D g, double x, double y, double r) { g.draw(new Ellipse2D.Double(x-r,y-r,2*r,2*r)); }
    private static void solid(Graphics2D g, double... points) {
        var path=new Path2D.Double();
        path.moveTo(points[0],points[1]);
        for (int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
        path.closePath();
        g.fill(path);
        g.draw(path);
    }
    private static void glyph(Graphics2D g, String name) {
        switch (name) {
            case "home" -> { line(g,3.5,11.5,12,4,20.5,11.5); line(g,5.8,9.8,5.8,20,18.2,20,18.2,9.8); }
            case "search" -> { ring(g,10.8,10.8,6.3); line(g,15.5,15.5,20.3,20.3); }
            case "library" -> { line(g,5,4.5,5,19.5); line(g,10,4.5,10,19.5); line(g,14.6,5,19.4,19.2); }
            case "lyrics" -> {
                g.draw(new RoundRectangle2D.Double(9,3,6,11.5,6,6));
                g.draw(new Arc2D.Double(5.5,5,13,13,180,180,Arc2D.OPEN));
                line(g,12,18,12,21);
            }
            case "settings" -> {
                line(g,4,7.5,7,7.5); ring(g,9.7,7.5,2.6); line(g,12.4,7.5,20,7.5);
                line(g,4,16.5,11.6,16.5); ring(g,14.3,16.5,2.6); line(g,17,16.5,20,16.5);
            }
            case "queue" -> { line(g,4,6.5,20,6.5); line(g,4,12,20,12); line(g,4,17.5,13,17.5); }
            case "play" -> solid(g,8,5.5,18.2,12,8,18.5);
            case "pause" -> { g.fill(new RoundRectangle2D.Double(6.2,5,4,14,2.4,2.4)); g.fill(new RoundRectangle2D.Double(13.8,5,4,14,2.4,2.4)); }
            case "next" -> { solid(g,6,6.5,15,12,6,17.5); line(g,18.4,6,18.4,18); }
            case "prev" -> { solid(g,18,6.5,9,12,18,17.5); line(g,5.6,6,5.6,18); }
            case "stop" -> g.fill(new RoundRectangle2D.Double(6.5,6.5,11,11,3,3));
            case "volume", "mute" -> {
                solid(g,4,9.8,7.2,9.8,11.2,6.2,11.2,17.8,7.2,14.2,4,14.2);
                if (name.equals("mute")) { line(g,15.5,9.5,20.5,14.5); line(g,20.5,9.5,15.5,14.5); }
                else {
                    g.draw(new Arc2D.Double(9.5,8,8,8,-50,100,Arc2D.OPEN));
                    g.draw(new Arc2D.Double(6.4,4.4,15.2,15.2,-50,100,Arc2D.OPEN));
                }
            }
            case "heart" -> {
                var p=new Path2D.Double();
                p.moveTo(12,20);
                p.curveTo(7,16,3.5,13,3.5,9.2); p.curveTo(3.5,6.5,5.6,4.8,7.8,4.8); p.curveTo(9.6,4.8,11.2,5.8,12,7.4);
                p.curveTo(12.8,5.8,14.4,4.8,16.2,4.8); p.curveTo(18.4,4.8,20.5,6.5,20.5,9.2); p.curveTo(20.5,13,17,16,12,20);
                g.draw(p);
            }
            case "pin" -> {
                var p=new Path2D.Double();
                p.moveTo(12,21);
                p.curveTo(8,17,5.2,13.4,5.2,9.9); p.curveTo(5.2,6,8.2,3.2,12,3.2);
                p.curveTo(15.8,3.2,18.8,6,18.8,9.9); p.curveTo(18.8,13.4,16,17,12,21);
                g.draw(p); ring(g,12,10,2.4);
            }
            case "shuffle" -> {
                var p=new Path2D.Double();
                p.moveTo(3.5,7); p.lineTo(6.5,7); p.curveTo(11.5,7,12,17,17,17); p.lineTo(20,17);
                p.moveTo(3.5,17); p.lineTo(6.5,17); p.curveTo(8.6,17,10,15.4,10.9,13.7);
                p.moveTo(12.6,10.3); p.curveTo(13.6,8.6,14.9,7,17,7); p.lineTo(20,7);
                g.draw(p);
                line(g,17.8,4.5,20.4,7,17.8,9.5); line(g,17.8,14.5,20.4,17,17.8,19.5);
            }
            case "clock" -> { ring(g,12,12,8.3); line(g,12,7.4,12,12,15.2,14); }
            case "note" -> { line(g,9,17.5,9,5.8,18.5,4,18.5,15.7); ring(g,6.5,17.5,2.5); ring(g,16,15.7,2.5); }
            case "update" -> { line(g,12,4,12,14.5); line(g,7.3,10.2,12,14.8,16.7,10.2); line(g,5,19.7,19,19.7); }
            case "plus" -> { line(g,12,5.5,12,18.5); line(g,5.5,12,18.5,12); }
            case "minus" -> line(g,5.5,12,18.5,12);
            case "grip" -> { line(g,5,9,19,9); line(g,5,15,19,15); }
            case "check" -> line(g,5,12.6,9.8,17.3,19,7.3);
            case "close" -> { line(g,6.5,6.5,17.5,17.5); line(g,17.5,6.5,6.5,17.5); }
            case "down" -> line(g,6.5,9.5,12,15,17.5,9.5);
            case "look" -> {
                line(g,4,20,15,9); line(g,17,7,18.6,5.4);
                line(g,9,4,9,7.6); line(g,7.2,5.8,10.8,5.8); line(g,18.5,12.5,18.5,16.1); line(g,16.7,14.3,20.3,14.3);
            }
            case "chart" -> { line(g,5,19.5,5,12); line(g,12,19.5,12,5); line(g,19,19.5,19,9); }
            default -> throw new IllegalArgumentException(name);
        }
    }

    /** 26.3 registers a DynamicTexture. 26.4 replaced it with texture providers. */
    private static NativeImage pixels(BufferedImage image) {
        int w=image.getWidth(), h=image.getHeight();
        NativeImage pixels=new NativeImage(w,h,false);
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) pixels.setPixel(x,y,image.getRGB(x,y));
        return pixels;
    }
    /** For 26.4 and later. It needs classes that do not exist before, so only upload() may touch it, and only there. */
    private static final class Drawn extends net.minecraft.client.renderer.texture.TextureProvider2d {
        private final BufferedImage image;
        private final boolean smooth;
        private Drawn(BufferedImage image, boolean smooth) { this.image=image; this.smooth=smooth; }
        static void register(Identifier id, BufferedImage image, boolean smooth) {
            Minecraft.getInstance().getTextureManager().registerProvider(id,new Drawn(image,smooth));
        }
        @Override public net.minecraft.client.renderer.texture.TextureContents prepareState(net.minecraft.server.packs.resources.ResourceManager files, Identifier id) {
            return new net.minecraft.client.renderer.texture.TextureContents(pixels(image),
                new net.minecraft.client.resources.metadata.texture.TextureMetadataSection(smooth,true,net.minecraft.client.renderer.texture.MipmapStrategy.AUTO,0));
        }
    }
    private static void upload(Identifier id, BufferedImage image, boolean smooth) {
        String pkg="net.minecraft.client.renderer.texture.";
        var manager=Minecraft.getInstance().getTextureManager();
        try {
            Class<?> dynamic;
            try { dynamic=Class.forName(pkg+"DynamicTexture"); }
            catch (ClassNotFoundException newer) { Drawn.register(id,image,smooth); return; }
            var texture=dynamic.getConstructor(Supplier.class,NativeImage.class).newInstance((Supplier<String>)id::toString,pixels(image));
            if (smooth) {
                var sampler=dynamic.getSuperclass().getDeclaredField("sampler");
                sampler.setAccessible(true);
                sampler.set(texture,com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.LINEAR));
            }
            manager.getClass().getMethod("register",Identifier.class,Class.forName(pkg+"AbstractTexture")).invoke(manager,id,texture);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("OTW Music texture",e); }
    }
}

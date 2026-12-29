package otw.music;

import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Album covers, resampled to the exact size they are drawn at. Used on the render thread. */
final class Covers {
    private Covers() {}
    private static final int LIMIT=72;

    private static final Map<String,Ui.Picture> covers=new LinkedHashMap<>(64,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Ui.Picture> e) {
            if (size()<=LIMIT) return false;
            e.getValue().drop();
            return true;
        }
    };
    private static final Map<String,CompletableFuture<BufferedImage>> sources=new LinkedHashMap<>(32,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,CompletableFuture<BufferedImage>> e) { return size()>32; }
    };
    private static int serial;

    /** Pictures of songs from other apps, which come with the song instead of from YouTube. */
    private static final Map<String,BufferedImage> given=new LinkedHashMap<>(8,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,BufferedImage> e) { return size()>8; }
    };
    static void give(String key, BufferedImage image) { given.put(key,image); }
    static volatile String addonBase;
    private static boolean addon(String key) {
        return key.startsWith("mz_") && key.matches("mz_[a-f0-9]{32}_[A-Za-z0-9_-]{1,100}");
    }
    private static boolean known(String key) {
        return key!=null && (given.containsKey(key) || (addonBase!=null && addon(key)) || key.matches("[A-Za-z0-9_-]{11}"));
    }

    static void draw(GuiGraphicsExtractor g, String video, int x, int y, int size, int radius) {
        if (Ui.fade<.5f) return; // pictures cannot be faded on both game versions
        if (known(video)) {
            var cover=covers.computeIfAbsent(video+"@"+size+"r"+radius,key->load(video,size,image->render(image,size,radius)));
            if (cover.draw(g,x,y,x+size,y+size,0,1,0,1)) return;
        }
        Ui.rect(g,x,y,size,size,radius,Ui.HOVER);
        Ui.icon(g,"note",x+size/2,y+size/2,Math.min(40,size*.42f/Ui.scale),Ui.FAINT);
    }

    /** A cover that may be moved, scaled and faded, or null when there is none. */
    static Ui.Picture picture(String video, int size, int radius) {
        return !known(video) ? null : covers.computeIfAbsent(video+"@"+size+"s"+radius,key->load(video,size,image->render(image,size,radius),true));
    }
    static final int SOFT=128;
    /** Only the colours of a cover, for behind the lyrics. With round the edges are clear. Without a cover the colour is all there is. */
    static Ui.Picture soft(String video, int rgb, boolean round) {
        if (known(video)) return covers.computeIfAbsent(video+"@soft"+round,key->load(video,64,image->soften(render(image,64,0),round),true));
        return covers.computeIfAbsent("soft"+Integer.toHexString(rgb)+round,key->{
            var image=new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=image.createGraphics();
            g.setPaint(new GradientPaint(0,0,new Color(Fx.mix(rgb,0x101830,.72f)),64,64,new Color(Fx.mix(rgb,0x06070A,.86f))));
            g.fillRect(0,0,64,64);
            g.setColor(new Color(Fx.mix(rgb,0x101830,.35f)));
            g.fillOval(6,26,26,26);
            g.setColor(new Color(Fx.mix(rgb,0x2A1040,.5f)));
            g.fillOval(38,6,20,20);
            g.dispose();
            return new Ui.Picture("cover/"+serial++).fill(soften(image,round),true);
        });
    }
    /** Blurred, livelier and never so bright that white letters get lost on it. */
    static BufferedImage soften(BufferedImage image, boolean round) {
        int n=SOFT, from=image.getWidth();
        float[][] parts=new float[3][n*n];
        for (int i=0;i<n*n;i++) {
            int c=image.getRGB(i%n*from/n,i/n*from/n), r=c>>16&255, g=c>>8&255, b=c&255;
            float grey=r*.3f+g*.59f+b*.11f, strong=1.45f, down=Math.min(1,150/Math.max(1,grey));
            parts[0][i]=(grey+(r-grey)*strong)*down; parts[1][i]=(grey+(g-grey)*strong)*down; parts[2][i]=(grey+(b-grey)*strong)*down;
        }
        // The edge of a moving average is darker, because nothing lies outside. The same blur of plain white tells by how much.
        float[] all=new float[n*n];
        Arrays.fill(all,1);
        all=Ui.average(all,n,n,9);
        for (int k=0;k<3;k++) parts[k]=Ui.average(parts[k],n,n,9);
        var out=new BufferedImage(n,n,BufferedImage.TYPE_INT_ARGB);
        for (int i=0;i<n*n;i++) {
            double x=(i%n-(n-1)/2.)/(n/2.), y=(i/n-(n-1)/2.)/(n/2.);
            int rgb=0, a=round ? Math.round(255*Fx.smooth((float)(1-Math.hypot(x,y))*1.25f)) : 255;
            for (int k=0;k<3;k++) rgb=rgb<<8 | Math.clamp(Math.round(parts[k][i]/all[i]),0,255);
            out.setRGB(i%n,i/n,a<<24 | rgb);
        }
        return out;
    }

    private static CompletableFuture<BufferedImage> source(String key, boolean large) {
        BufferedImage own=given.get(key);
        if (own!=null) return CompletableFuture.completedFuture(own);
        return sources.computeIfAbsent(key+(large && !addon(key)),k->CompletableFuture.supplyAsync(()->thumbnail(key,large)));
    }
    private static Ui.Picture load(String video, int size, java.util.function.UnaryOperator<BufferedImage> painter) { return load(video,size,painter,false); }
    private static Ui.Picture load(String video, int size, java.util.function.UnaryOperator<BufferedImage> painter, boolean smooth) {
        var cover=new Ui.Picture("cover/"+serial++);
        source(video,size>180).thenApplyAsync(image->image==null?null:painter.apply(image))
            .thenAccept(image->{ if (image!=null) cover.fill(image,smooth); });
        return cover;
    }
    /** For the postcard. Any thread may wait for it. */
    static CompletableFuture<BufferedImage> image(String key, int size, int radius) {
        return !known(key) ? CompletableFuture.completedFuture(null) : source(key,true).thenApplyAsync(image->image==null?null:render(image,size,radius));
    }

    // Record -----------------------------------------------------------------

    private static final int FRAMES=60;
    private static final Ui.Picture[] record=new Ui.Picture[FRAMES];
    private static String recordKey="";
    private static int lastFrame;

    /** A turning record with the cover on its label. The turns are painted ahead, because the game does not smooth rotated pictures. */
    static void record(GuiGraphicsExtractor g, String video, int x, int y, int size, double turn) {
        if (Ui.fade<.5f) return;
        String key=(known(video)?video:"")+"@"+size;
        if (!key.equals(recordKey)) {
            for (int i=0;i<FRAMES;i++) if (record[i]!=null) { record[i].drop(); record[i]=null; }
            recordKey=key;
        }
        int frame=Math.floorMod((int)Math.floor(turn*FRAMES),FRAMES);
        if (record[frame]==null) {
            double angle=Math.PI*2*frame/FRAMES;
            if (known(video)) record[frame]=load(video,size,image->disc(render(image,Math.round(size*.46f),size),size,angle));
            else record[frame]=new Ui.Picture("cover/"+serial++).fill(disc(null,size,angle));
        }
        if (record[frame].draw(g,x,y,x+size,y+size,0,1,0,1)) lastFrame=frame;
        else if (record[lastFrame]!=null) record[lastFrame].draw(g,x,y,x+size,y+size,0,1,0,1);
    }
    private static BufferedImage disc(BufferedImage label, int size, double angle) {
        var out=new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,RenderingHints.VALUE_STROKE_PURE);
        double c=size/2.;
        g.setColor(new Color(0x0C0D0F));
        g.fill(new java.awt.geom.Ellipse2D.Double(.5,.5,size-1,size-1));
        g.setStroke(new BasicStroke(Math.max(.6f,size/110f)));
        for (double r=.62;r<.96;r+=.085) {
            g.setColor(new Color(255,255,255,r%.17<.085?26:14));
            g.draw(new java.awt.geom.Ellipse2D.Double(c-c*r,c-c*r,2*c*r,2*c*r));
        }
        // Light falls from one side and does not turn with the record.
        g.setColor(new Color(255,255,255,20));
        for (int side:new int[]{0,180}) g.fill(new java.awt.geom.Arc2D.Double(1,1,size-2,size-2,28+side,34,java.awt.geom.Arc2D.PIE));
        double r=size*.23;
        if (label!=null) {
            var spin=java.awt.geom.AffineTransform.getRotateInstance(angle,c,c);
            spin.translate(c-label.getWidth()/2.,c-label.getHeight()/2.);
            g.drawImage(label,spin,null);
        } else {
            g.setColor(new Color(0x2D3036));
            g.fill(new java.awt.geom.Ellipse2D.Double(c-r,c-r,2*r,2*r));
            g.setColor(new Color(0x868C97));
            g.fill(new java.awt.geom.Ellipse2D.Double(c-r*.1+Math.cos(angle)*r*.6,c-r*.1+Math.sin(angle)*r*.6,r*.2,r*.2));
        }
        g.setColor(new Color(0x0C0D0F));
        g.fill(new java.awt.geom.Ellipse2D.Double(c-size*.025,c-size*.025,size*.05,size*.05));
        g.dispose();
        return out;
    }

    // Colour -----------------------------------------------------------------

    private static final Map<String,CompletableFuture<Integer>> accents=new LinkedHashMap<>(16,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,CompletableFuture<Integer>> e) { return size()>64; }
    };
    /** The liveliest colour of a cover, bright enough for a dark background. White until it is known. */
    static int accent(String key) {
        if (!known(key)) return 0xF4F5F7;
        Integer rgb=accents.computeIfAbsent(key,k->source(key,false).thenApplyAsync(image->image==null?0xF4F5F7:lively(image))).getNow(null);
        return rgb==null ? 0xF4F5F7 : rgb;
    }
    static int lively(BufferedImage image) {
        float[] weight=new float[24], sat=new float[24], hsb=new float[3];
        double[] sin=new double[24], cos=new double[24];
        int w=image.getWidth(), h=image.getHeight(), side=Math.min(h,w*9/16), step=Math.max(1,side/64);
        float total=0;
        for (int y=(h-side)/2;y<(h+side)/2;y+=step) for (int x=(w-side)/2;x<(w+side)/2;x+=step) {
            int c=image.getRGB(x,y);
            Color.RGBtoHSB(c>>16&255,c>>8&255,c&255,hsb);
            float worth=hsb[1]*hsb[1]*hsb[2];
            int slot=Math.min(23,(int)(hsb[0]*24));
            weight[slot]+=worth; sat[slot]+=worth*hsb[1];
            sin[slot]+=worth*Math.sin(hsb[0]*Math.PI*2); cos[slot]+=worth*Math.cos(hsb[0]*Math.PI*2);
            total++;
        }
        int best=0;
        for (int i=1;i<24;i++) if (weight[i]>weight[best]) best=i;
        if (weight[best]<total*.012f) return 0xF4F5F7; // a grey cover has no colour to take
        float hue=(float)(Math.atan2(sin[best],cos[best])/(Math.PI*2));
        return Color.HSBtoRGB(hue<0?hue+1:hue,Math.clamp(sat[best]/weight[best],.3f,.62f),1)&0xFFFFFF;
    }

    /** Halving first averages every source pixel, which a single large reduction would skip. */
    static BufferedImage render(BufferedImage source, int size, int radius) {
        // hqdefault pads a 16:9 picture to 4:3, so the usable square is limited by the width too.
        // Covers from other apps are already square.
        boolean square=Math.abs(source.getWidth()-source.getHeight())<=source.getHeight()/20;
        int side=square ? Math.min(source.getWidth(),source.getHeight()) : Math.min(source.getHeight(),source.getWidth()*9/16);
        BufferedImage image=resample(source.getSubimage((source.getWidth()-side)/2,(source.getHeight()-side)/2,side,side),side);
        while (image.getWidth()>=size*2) image=resample(image,image.getWidth()/2);
        image=resample(image,size);
        var out=new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.fill(new RoundRectangle2D.Float(0,0,size,size,radius*2,radius*2));
        g.setComposite(AlphaComposite.SrcIn);
        g.drawImage(image,0,0,null);
        g.dispose();
        return out;
    }
    private static BufferedImage resample(BufferedImage source, int size) {
        var out=new BufferedImage(size,size,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,size*2==source.getWidth()
            ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(source,0,0,size,size,null);
        g.dispose();
        return out;
    }

    private static BufferedImage thumbnail(String video, boolean large) {
        boolean muzo=addon(video);
        for (String variant:muzo ? new String[]{""} : large ? new String[]{"maxresdefault","hqdefault","mqdefault"} : new String[]{"mqdefault"}) {
            try {
                var conn=(HttpURLConnection)URI.create(muzo ? addonBase+"/addon/art/"+video : "https://i.ytimg.com/vi/"+video+"/"+variant+".jpg").toURL().openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(4000);
                try (var in=conn.getInputStream()) {
                    BufferedImage image=ImageIO.read(new ByteArrayInputStream(in.readNBytes(3000000)));
                    if (image!=null) return image;
                } finally { conn.disconnect(); }
            } catch (IOException ignored) {}
        }
        return null;
    }
}

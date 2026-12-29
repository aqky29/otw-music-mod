package otw.music;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/** A picture of the view with the song and the line that is being sung. */
final class Postcard {
    private Postcard() {}
    private static final int WIDTH=1600, HEIGHT=900;
    private static Track song;
    private static String line;
    private static int waited;
    private static boolean hidden;

    static void ask(Music music) {
        if (music.lyricsHud.posing) return;
        song=music.lyricsHud.playing();
        if (song==null) { music.msg("Putar lagu dulu untuk membuat kartu pos."); return; }
        int at=song.synced ? song.index(song.now(music.lyricsHud.offsetMs)) : -1;
        while (at>0 && Track.rest(song.lines.get(at))) at--;
        line=at<0 || Track.rest(song.lines.get(at)) ? "" : song.lines.get(at).text();
        waited=0;
        music.lyricsHud.posed=0;
        music.lyricsHud.posing=true;
        music.lyricsHud.release();
        var hud=Minecraft.getInstance().gui.hud;
        hidden=!hud.isHidden();
        if (hidden) hud.toggle();
    }
    /** The picture is taken once a frame without the HUD is on the screen. */
    static void tick(Music music,Minecraft mc) {
        LyricsHud hud=music.lyricsHud;
        if (!hud.posing || hud.posed<2 && ++waited<40) return;
        Style style=hud.style();
        Track taken=song;
        String words=line;
        int accent=hud.overlay.accent(style.lyricsColor==Style.Accent.WHITE?Style.Accent.ALBUM:style.lyricsColor,taken);
        try {
            if (mc.level!=null) Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(),view->{
                BufferedImage picture=copy(view);
                view.close();
                Covers.image(taken.cover,210,22).thenApplyAsync(cover->save(compose(picture,cover,taken.title,taken.artist,words,style,accent),
                    mc.gameDirectory.toPath().resolve("screenshots"))).whenComplete((file,error)->mc.execute(()->{
                        if (error!=null) { music.msg("Kartu pos gagal disimpan."); return; }
                        music.msgComponent(Component.literal("Kartu pos disimpan. ").append(Component.literal("[Buka]")
                            .withStyle(s->s.withColor(0x7BE3C4).withClickEvent(new ClickEvent.OpenFile(file)))));
                    }));
            });
        } finally {
            hud.posing=false;
            if (hidden && mc.gui.hud.isHidden()) mc.gui.hud.toggle();
        }
    }
    private static BufferedImage copy(NativeImage view) {
        var image=new BufferedImage(view.getWidth(),view.getHeight(),BufferedImage.TYPE_INT_RGB);
        image.setRGB(0,0,view.getWidth(),view.getHeight(),view.getPixels(),0,view.getWidth());
        return image;
    }

    static BufferedImage compose(BufferedImage view,BufferedImage cover,String title,String artist,String words,Style style,int accent) {
        var out=new BufferedImage(WIDTH,HEIGHT,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        double fill=Math.max(WIDTH/(double)view.getWidth(),HEIGHT/(double)view.getHeight());
        int w=(int)Math.ceil(view.getWidth()*fill), h=(int)Math.ceil(view.getHeight()*fill);
        g.drawImage(view,(WIDTH-w)/2,(HEIGHT-h)/2,w,h,null);
        g.setPaint(new GradientPaint(0,HEIGHT*.38f,new Color(0,0,0,0),0,HEIGHT,new Color(0,0,0,215)));
        g.fillRect(0,0,WIDTH,HEIGHT);

        int pad=72, size=150, foot=HEIGHT-pad, left=pad;
        if (cover!=null) { g.drawImage(cover,left,foot-size,size,size,null); left+=size+32; }
        g.setColor(new Color(0xF4F5F7));
        draw(g,title,left,foot-size/2-6,WIDTH-pad-left,font("b",40,title));
        g.setColor(new Color(0xC3C7CE));
        draw(g,artist,left,foot-size/2+42,WIDTH-pad-left,font("b",28,artist));
        g.setColor(new Color(accent));
        g.fill(new RoundRectangle2D.Float(pad,foot-size-46,96,6,6,6));

        String text=style.uppercase ? words.toUpperCase(java.util.Locale.ROOT) : words;
        if (!text.isBlank()) {
            Font font=font(style.lyricsFont.family,76,text);
            var rows=wrap(g,text,font,WIDTH-2*pad);
            if (rows.size()>3) rows=wrap(g,text,font=font.deriveFont(54f),WIDTH-2*pad);
            int step=Math.round(font.getSize2D()*1.22f), y=foot-size-88-(rows.size()-1)*step;
            g.setFont(font);
            for (String row:rows) {
                g.setColor(new Color(0,0,0,120));
                g.drawString(row,pad+3,y+3);
                g.setColor(new Color(0xF4F5F7));
                g.drawString(row,pad,y);
                y+=step;
            }
        }
        g.dispose();
        return out;
    }
    private static Font font(String family,float size,String text) {
        Font font=Ui.lyricFont(family).deriveFont(size);
        return font.canDisplayUpTo(text)<0 ? font : new Font(Font.SANS_SERIF,Font.BOLD,Math.round(size)); // draws other scripts too
    }
    private static void draw(Graphics2D g,String text,int x,int y,int max,Font font) {
        String shown=text;
        while (shown.length()>1 && font.getStringBounds(shown,g.getFontRenderContext()).getWidth()>max)
            shown=shown.substring(0,shown.length()-2).stripTrailing()+"…";
        g.setFont(font);
        g.drawString(shown,x,y);
    }
    private static java.util.List<String> wrap(Graphics2D g,String text,Font font,int max) {
        var rows=new ArrayList<String>();
        String row="";
        for (String word:text.split(" ")) {
            String longer=row.isEmpty() ? word : row+" "+word;
            if (!row.isEmpty() && font.getStringBounds(longer,g.getFontRenderContext()).getWidth()>max) { rows.add(row); row=word; }
            else row=longer;
        }
        rows.add(row);
        return rows;
    }
    private static Path save(BufferedImage image,Path folder) {
        try {
            Files.createDirectories(folder);
            Path file=folder.resolve("otwmusic-"+LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss"))+".png");
            javax.imageio.ImageIO.write(image,"png",file.toFile());
            return file.toAbsolutePath();
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }
}

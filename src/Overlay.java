package otw.music;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import otw.music.Style.*;
import otw.music.Ui.Face;
import static otw.music.Ui.*;

/** Everything the mod draws over the game: song card, lyrics, song notice, small numbers and the music video. */
final class Overlay {
    static final String CARD="Kartu lagu", LYRICS="Lirik", TOAST="Pemberitahuan lagu", INFO="Info";
    record Box(int x,int y,int w,int h) {
        boolean contains(double a,double b) { return a>=x && a<x+w && b>=y && b<y+h; }
    }
    /** Where each part was drawn, for the editor. */
    final Map<String,Box> boxes=new LinkedHashMap<>();
    private final LyricsHud hud;
    private final LyricsView box=new LyricsView();
    final Film stage;
    private float shown=1,video;
    private long lastFrame,hurtUntil,toastFrom;
    private String toasted="";

    Overlay(LyricsHud hud) { this.hud=hud; stage=new Film(hud); }

    static int margin() { return dp(12); }
    static int place(float part,int size,int all) { return margin()+Math.round(part*Math.max(0,all-2*margin()-size)); }
    /** The part of the free space for a corner position. The reverse of place. */
    static float part(int at,int size,int all) {
        int free=all-2*margin()-size;
        return free<=0 ? 0 : Math.clamp((at-margin())/(float)free,0f,1f);
    }
    int accent(Accent accent,Track track) { return accent==Accent.ALBUM ? Covers.accent(track==null?null:track.cover) : accent.rgb; }

    void render(GuiGraphicsExtractor g) {
        Minecraft mc=Minecraft.getInstance();
        if (mc==null || mc.player==null) return;
        var screen=mc.gui.screen();
        if (mc.level==null || screen instanceof MusicPanel || screen instanceof HudEditor || hud.posing) return;
        long now=System.nanoTime();
        float dt=Math.min(.1f,(now-lastFrame)/1e9f);
        lastFrame=now;
        Style style=hud.style();
        Track track=hud.playing();
        if (mc.player.hurtTime>0) hurtUntil=now+1_000_000_000L;
        boolean hidden=style.hideInMenus && screen!=null || style.hideWhenPaused && track!=null && track.clock.paused();
        float want=hidden ? 0 : style.fadeOnDamage && now<hurtUntil ? .12f : 1;
        shown+=Math.clamp(want-shown,-dt*7,dt*4);
        boolean film=hud.filming() && screen==null && mc.player.hurtTime==0 && hud.screenTrack()!=null;
        video=film ? Math.min(1,video+dt*.9f) : Math.max(0,video-dt*6);
        hud.stage(film && style.cinematicHideHud && video>.2f);
        begin(g);
        try {
            if (video>0 && hud.screenTrack()!=null) { stage.draw(g,hud.screenTrack(),style,video,film,dt); if (video>.98f || hud.director.panorama()!=null) return; }
            fade=Math.min(shown,1-video);
            if (fade<.03f) return;
            draw(g,track,style,false);
        } finally {
            fade=1;
            end(g);
        }
    }

    /** @param editing shows every enabled part, playing or not */
    void draw(GuiGraphicsExtractor g,Track track,Style style,boolean editing) {
        boxes.clear();
        if (hud.enabled && track!=null) {
            Box card=null;
            if (style.showCard) boxes.put(CARD,card=card(g,track,style));
            boolean flat=style.showLyrics && !(style.world3d && style.worldHideFlat);
            if (flat && (!track.lines.isEmpty() || editing)) lyrics(g,track,style,card);
        }
        if (style.infoFps || style.infoPing || style.infoClock) info(g,style);
        if (style.showToast) toast(g,track,style,editing);
    }

    // Card -------------------------------------------------------------------

    private float unit=1;
    private int d(float units) { return Math.round(units*Ui.scale*unit); }
    private Face face(boolean bold,float units) { return new Face(bold,units*unit); }
    private static boolean carries(Style style) {
        return style.lyricsPlacement==Placement.BELOW_CARD && style.showLyrics && !(style.world3d && style.worldHideFlat)
            && (style.cardStyle==Card.CARD || style.cardStyle==Card.GLASS);
    }

    private Box card(GuiGraphicsExtractor g,Track track,Style style) {
        unit=style.cardScale/100f;
        float wide=style.cardWidth/100f;
        boolean cover=style.showCover;
        int w, h;
        switch (style.cardStyle) {
            case MINIMAL -> { w=d(280*wide); h=d(style.showProgress?46:36); }
            case COMPACT -> { w=d(330*wide); h=d(34); }
            case VINYL -> { w=d(300*wide); h=d(82); }
            case POSTER -> { w=d(188*wide); h=w+d(style.showProgress?70:58); }
            default -> { w=d(300*wide); h=d(66); }
        }
        w=Math.min(w,Ui.width-2*margin());
        int inside=h, extra=carries(style) && !track.lines.isEmpty() ? lyricHeight(style)-d(2) : 0;
        h+=extra;
        int x=place(style.cardX,w,Ui.width), y=place(style.cardY,h,Ui.height);
        int color=accent(style.accent,track);
        panel(g,x,y,w,h,style,color);
        int pad=d(12);
        switch (style.cardStyle) {
            case MINIMAL -> { texts(g,track,style,x,y,w,d(18),true); if (style.showProgress) bar(g,track,style,x,y+h-d(6),w,color); }
            case COMPACT -> compact(g,track,style,x,y,w,h,color);
            case VINYL -> {
                int disc=h-d(16);
                double turn=track.clock.paused() ? 0 : track.elapsed()/3600.;
                Covers.record(g,cover?track.cover:null,x+d(8),y+d(8),disc,turn);
                int left=x+d(8)+disc+d(12), room=x+w-d(16)-left;
                texts(g,track,style,left,y+d(style.showProgress?14:21),room,d(18),false);
                if (style.showProgress) bar(g,track,style,left,y+h-d(18),room,color);
            }
            case POSTER -> {
                if (cover) Covers.draw(g,track.cover,x,y,w,d(14));
                else { rect(g,x,y,w,w,d(14),HOVER); icon(g,"note",x+w/2,y+w/2,40*unit,FAINT); }
                texts(g,track,style,x+pad,y+w+d(style.showProgress?10:12),w-2*pad,d(18),false);
                if (style.showProgress) bar(g,track,style,x+pad,y+h-d(12),w-2*pad,color);
            }
            default -> {
                int size=d(42), left=x+pad;
                if (cover) { Covers.draw(g,track.cover,left,y+pad,size,d(7)); left+=size+d(11); }
                texts(g,track,style,left,y+pad+(style.showProgress?0:d(4)),x+w-pad-left,d(17),false);
                if (style.showProgress) bar(g,track,style,left,y+pad+size-d(3),x+w-pad-left,color);
            }
        }
        if (extra>0) words(g,track,style,x+pad,y+inside-d(2),w-2*pad,extra-d(4),style.cardStyle==Card.GLASS || style.cardOpacity<60,Align.LEFT);
        return new Box(x,y,w,h);
    }
    private void panel(GuiGraphicsExtractor g,int x,int y,int w,int h,Style style,int color) {
        float solid=style.cardOpacity/100f;
        int r=style.cardStyle==Card.COMPACT ? h/2 : d(14), line=Math.max(1,dp(1.2f));
        switch (style.cardStyle) {
            case MINIMAL -> { return; }
            case GLASS -> {
                rect(g,x,y,w,h,r,Fx.argb(0x1A1C22,solid*.68f));
                if (!style.cardBorder) frame(g,x,y,w,h,r,line,Fx.argb(0xFFFFFF,.16f));
            }
            default -> rect(g,x,y,w,h,r,Fx.argb(0x121316,solid));
        }
        if (style.cardBorder) frame(g,x,y,w,h,r,Math.max(1,dp(1.5f)),0xFF000000|color);
    }
    private String time(Track track,Style style) {
        if (!style.showTimes || track.clock.waiting()) return "";
        if (track.live) return "LIVE";
        long done=track.elapsed();
        if (track.durationMs<=0) return LyricsHud.formatTime(done/1000);
        return style.timeRemaining ? "-"+LyricsHud.formatTime((track.durationMs-done+999)/1000)
            : LyricsHud.formatTime(done/1000)+" / "+LyricsHud.formatTime(track.durationMs/1000);
    }
    private String second(Track track,Style style) {
        String text=track.clock.paused() ? "Dijeda" : track.clock.waiting() ? "Menghubungkan…" : track.artist;
        String where=style.showSource ? hud.source(track) : "";
        return where.isEmpty() ? text : text.isBlank() ? where : text+" · "+where;
    }
    /** Title and artist. bare text gets a shadow, because the game shows through behind it. */
    private void texts(GuiGraphicsExtractor g,Track track,Style style,int x,int y,int w,int step,boolean bare) {
        Face big=face(true,14), small=face(false,12);
        int first=y+step/2, second=first+step, bars=style.showEqualizer ? d(22) : 0;
        String time=time(track,style);
        int clock=time.isEmpty() ? 0 : Math.round(Ui.width(time,small))+d(8);
        write(g,track.title,x,first,w-bars,big,TEXT,bare);
        boolean thin=bare || style.cardStyle==Card.GLASS || style.cardOpacity<60; // the game shines through
        write(g,second(track,style),x,second,w-clock,small,thin?0xFFE3E5EA:SUB,bare);
        if (clock>0) {
            int at=x+w-clock+d(8), line=middle(second,small);
            if (bare) Ui.live(g,time,at+hair(small),line+hair(small),small,0xB0000000);
            Ui.live(g,time,at,line,small,thin?0xFFE3E5EA:FAINT);
        }
        if (bars>0) equalizer(g,track,x+w-d(14),first,d(12),accent(style.accent,track));
    }
    private static void write(GuiGraphicsExtractor g,String text,int x,int mid,int max,Face face,int color,boolean bare) {
        String shown=fit(text,face,max);
        if (bare) text(g,shown,x+hair(face),middle(mid,face)+hair(face),face,0xB0000000);
        text(g,shown,x,middle(mid,face),face,color);
    }
    private void compact(GuiGraphicsExtractor g,Track track,Style style,int x,int y,int w,int h,int color) {
        int left=x+d(14), right=x+w-d(14), mid=y+h/2;
        if (style.showCover) { Covers.draw(g,track.cover,x+d(5),y+d(5),h-d(10),(h-d(10))/2); left=x+h+d(4); }
        String time=time(track,style);
        Face big=face(true,13), small=face(false,12);
        if (!time.isEmpty()) {
            int tw=Math.round(Ui.width(time,small));
            Ui.live(g,time,right-tw,middle(mid,small),small,FAINT);
            right-=tw+d(10);
        }
        if (style.showEqualizer) { equalizer(g,track,right-d(14),mid,d(11),color); right-=d(22); }
        String title=fit(track.title,big,(right-left)*2/3);
        text(g,title,left,middle(mid,big),big,TEXT);
        int next=left+Math.round(Ui.width(title,big))+d(8);
        if (right-next>d(24)) label(g,second(track,style),next,mid,right-next,small,SUB);
        if (style.showProgress && (track.durationMs>0 || track.live)) {
            int from=x+h/2, room=w-h, thick=Math.max(2,d(2));
            g.fill(from,y+h-thick,from+Math.round(room*done(track)),y+h,alpha(0xFF000000|color,fade));
        }
    }
    private void equalizer(GuiGraphicsExtractor g,Track track,int x,int mid,int tall,int color) {
        int bar=Math.max(2,d(2.5f)), gap=Math.max(1,d(1.6f));
        double t=System.nanoTime()/1e9%10000;
        boolean still=track.clock.paused() || track.clock.waiting();
        for (int i=0;i<4;i++) {
            double level=still ? .15 : .28+.72*Math.abs(Math.sin(t*(3.1+i*.83)+i*1.9)*Math.cos(t*(1.7-i*.21)+i));
            int h=Math.max(bar,(int)Math.round(tall*level));
            g.fill(x+i*(bar+gap),mid+tall/2-h,x+i*(bar+gap)+bar,mid+tall/2,alpha(0xFF000000|color,fade));
        }
    }
    static float done(Track track) {
        return track.live ? 1 : track.durationMs<=0 ? 0 : Math.clamp(track.elapsed()/(float)track.durationMs,0f,1f);
    }
    /** Progress, with its lower edge near y. */
    private void bar(GuiGraphicsExtractor g,Track track,Style style,int x,int y,int w,int color) {
        float done=done(track);
        int ink=0xFF000000|color, rest=style.cardStyle==Card.MINIMAL ? 0x66000000 : 0x38FFFFFF;
        switch (style.progressStyle) {
            case THICK -> {
                int h=Math.max(4,d(5)), top=y-d(2), knob=h+d(4), filled=Math.round(w*done);
                rect(g,x,top,w,h,h/2,rest);
                if (filled>=h) rect(g,x,top,filled,h,h/2,ink);
                rect(g,Math.clamp(x+filled-knob/2,x,x+w-knob),top+h/2-knob/2,knob,knob,knob/2,TEXT);
            }
            case SEGMENTS -> {
                int count=Math.max(8,w/Math.max(1,d(10))), h=Math.max(3,d(4)), gap=Math.max(1,d(2));
                for (int i=0;i<count;i++) {
                    int from=x+w*i/count, to=x+w*(i+1)/count-gap;
                    g.fill(from,y-d(1),to,y-d(1)+h,alpha(i<done*count?ink:rest,fade));
                }
            }
            default -> {
                int h=Math.max(2,d(3)), filled=Math.round(w*done);
                rect(g,x,y,w,h,h/2,rest);
                if (filled>=h) rect(g,x,y,filled,h,h/2,ink);
            }
        }
    }

    // Lyrics -----------------------------------------------------------------

    private static Face lyricFace(Style style) { return new Face(style.lyricsFont.family,15*style.lyricsScale/100f); }
    private static int lyricHeight(Style style) {
        int step=LyricsView.rowHeight(lyricFace(style));
        return Math.round(step*((style.showPreviousLine?1.42f:0)+1+1.42f*style.contextLines)+dp(12));
    }
    private LyricsView.Paint paint(Style style,Track track,Align align,boolean bare) {
        return new LyricsView.Paint(lyricFace(style),accent(style.lyricsColor,track),style.lyricsFx,style.lyricsFxStrength/100f,align,
            style.lyricsAnim,style.smoothScroll,style.uppercase,style.boldActive,style.karaoke,style.showPreviousLine,style.lineProgress,
            style.instrumentalCountdown,bare,false,.03f);
    }
    private void words(GuiGraphicsExtractor g,Track track,Style style,int x,int y,int w,int h,boolean bare,Align automatic) {
        Align align=style.lyricsAlign==Align.AUTO ? automatic : style.lyricsAlign;
        box.draw(g,track,track.now(hud.offsetMs),x,y,w,h,paint(style,track,align,bare));
    }
    private void lyrics(GuiGraphicsExtractor g,Track track,Style style,Box card) {
        boolean attached=style.lyricsPlacement==Placement.BELOW_CARD;
        if (attached && card!=null && carries(style) && !track.lines.isEmpty()) return; // already on the card
        int h=lyricHeight(style), pad=dp(12), x, y, w;
        Align automatic;
        if (attached && card!=null) {
            w=Math.max(card.w,dp(260));
            automatic=style.cardX<.33f ? Align.LEFT : style.cardX>.66f ? Align.RIGHT : Align.CENTER;
            x=Math.clamp(automatic==Align.RIGHT ? card.x+card.w-w : automatic==Align.CENTER ? card.x+(card.w-w)/2 : card.x,0,Math.max(0,Ui.width-w));
            y=card.y+card.h+dp(8);
            if (y+h>Ui.height-margin()) y=card.y-h-dp(8);
        } else {
            w=Math.min(Ui.width-2*margin(),dp(Math.min(760,Math.max(320,430*style.lyricsScale/100f))));
            float px=style.lyricsPlacement==Placement.CUSTOM ? style.lyricsX : .5f;
            automatic=px<.33f ? Align.LEFT : px>.66f ? Align.RIGHT : Align.CENTER;
            x=place(px,w,Ui.width);
            y=switch (style.lyricsPlacement) {
                case CENTER -> (Ui.height-h)/2;
                case ABOVE_HOTBAR -> Ui.height-h-54*gui-dp(6);
                case CUSTOM -> place(style.lyricsY,h,Ui.height);
                default -> place(0,h,Ui.height);
            };
        }
        if (style.lyricsBackground) rect(g,x,y,w,h,dp(14),Fx.argb(0x121316,style.lyricsBgOpacity/100f));
        boolean bare=!style.lyricsBackground || style.lyricsBgOpacity<75;
        if (track.lines.isEmpty()) label(g,"Lirik muncul di sini",x+pad,y+h/2,w-2*pad,lyricFace(style),alpha(TEXT,.6f));
        else words(g,track,style,x+pad,y+dp(6),w-2*pad,h-dp(10),bare,automatic);
        boxes.put(LYRICS,new Box(x,y,w,h));
    }

    // Song notice ------------------------------------------------------------

    void announce(Track track) {
        if (track==null || track.key.equals(toasted)) return;
        toasted=track.key;
        toastFrom=System.nanoTime();
    }
    private void toast(GuiGraphicsExtractor g,Track track,Style style,boolean editing) {
        float age=(System.nanoTime()-toastFrom)/1e9f, left=style.toastSeconds-age;
        if (!editing && (track==null || toastFrom==0 || left<=0)) return;
        float in=editing ? 1 : Fx.smooth(Math.min(1,Math.min(age/.35f,left/.35f)));
        unit=1;
        String title=track==null?"Judul lagu":track.title, artist=track==null?"Artis":track.artist;
        int cover=d(36), pad=d(9), w=pad*2+cover+d(11)+Math.round(Math.max(d(96),Math.min(d(230),Math.max(Ui.width(title,STRONG),Ui.width(artist,SMALL)))))+d(6);
        int h=cover+2*pad, x=place(style.toastX,w,Ui.width), rest=place(style.toastY,h,Ui.height);
        int y=rest+Math.round((1-in)*(style.toastY<.5f?-1:1)*(h+margin()));
        rect(g,x,y,w,h,d(13),0xF0121316);
        Covers.draw(g,track==null?null:track.cover,x+pad,y+pad,cover,d(7));
        int tx=x+pad+cover+d(11), room=x+w-pad-tx;
        label(g,title,tx,y+h/2-d(9),room,STRONG,TEXT);
        label(g,artist,tx,y+h/2+d(9),room,SMALL,SUB);
        boxes.put(TOAST,new Box(x,rest,w,h));
    }

    // Numbers ----------------------------------------------------------------

    private void info(GuiGraphicsExtractor g,Style style) {
        Minecraft mc=Minecraft.getInstance();
        var rows=new ArrayList<Map.Entry<String,Integer>>();
        if (style.infoFps) {
            int fps=mc.getFps();
            rows.add(Map.entry(fps+" FPS",fps>=55?0xFF8FE3A8:fps>=30?0xFFFFD479:0xFFFF8A80));
        }
        if (style.infoPing) {
            int ping=-1;
            if (mc.getConnection()!=null && mc.player!=null) {
                var entry=mc.getConnection().getPlayerInfo(mc.player.getUUID());
                if (entry!=null) ping=entry.getLatency();
            }
            rows.add(Map.entry(ping<0?"- ms":ping+" ms",ping<0?SUB:ping<100?0xFF8FE3A8:ping<220?0xFFFFD479:0xFFFF8A80));
        }
        if (style.infoClock) rows.add(Map.entry(java.time.LocalTime.now().format(
            java.time.format.DateTimeFormatter.ofPattern(style.clock24?"HH:mm":"h:mm a",Locale.ENGLISH)),TEXT));
        int row=dp(24), gap=dp(5), w=0;
        for (var entry:rows) w=Math.max(w,Math.round(Ui.width(entry.getKey(),SMALL))+dp(20));
        int h=rows.size()*(row+gap)-gap, x=place(style.infoX,w,Ui.width), y=place(style.infoY,h,Ui.height);
        for (int i=0;i<rows.size();i++) {
            int own=Math.round(Ui.width(rows.get(i).getKey(),SMALL))+dp(20), left=style.infoX>.5f?x+w-own:x, top=y+i*(row+gap);
            rect(g,left,top,own,row,row/2,0xB0121316);
            Ui.live(g,rows.get(i).getKey(),left+dp(10),middle(top+row/2,SMALL),SMALL,rows.get(i).getValue());
        }
        boxes.put(INFO,new Box(x,y,w,h));
    }
}

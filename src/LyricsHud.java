package otw.music;

import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import otw.music.Karaoke.Line;

/** What is shown of the song that plays: on the screen, in the world and on the lyrics page. Render thread only. */
final class LyricsHud {
    record Payload(String source, boolean synced, List<Line> lines, String id, Long alternative) {
        Payload(String source,boolean synced,List<Line> lines) { this(source,synced,lines,null,null); }
    }

    final Style.Store looks;
    final Overlay overlay=new Overlay(this);
    final WorldLyrics world=new WorldLyrics(this);
    final LyricsView page=new LyricsView();
    boolean enabled=true;
    /** For all songs. A song can have a correction of its own on top. */
    long offsetMs;
    /** Set while a postcard is taken, which should show the game only. */
    boolean posing;
    /** Frames drawn since then. */
    int posed;
    Function<Track,String> origin=track->"";
    /** Songs of other apps. The player of this mod goes first. */
    Supplier<Track> media=()->null;
    private Track track;

    LyricsHud(Path config) { looks=new Style.Store(config); }

    void play(Track next) { track=next; }
    boolean internal(Track candidate) { return candidate!=null && candidate==track; }
    void clear() { track=null; }
    /** The song that is heard right now, or null. */
    Track playing() {
        if (heard(track)) return track;
        Track other=media.get();
        return heard(other) ? other : null;
    }
    private static boolean heard(Track track) { return track!=null && track.clock.on() && !track.title.isBlank(); }
    String source(Track track) { return origin.apply(track); }

    // The look of this song ----------------------------------------------------

    private Style styled;
    private String styledFor="";
    private long styledAt;
    Style style() {
        Style base=looks.style;
        Track song=base.lookPerSong ? playing() : null;
        if (song==null) return base;
        long now=System.nanoTime();
        if (styled==null || !song.key.equals(styledFor) || now-styledAt>1_000_000_000L) {
            styled=Style.Look.of(song.key).on(base);
            styledFor=song.key;
            styledAt=now;
        }
        return styled;
    }

    // Standing still -----------------------------------------------------------

    private double lastX,lastY,lastZ;
    private float lastYaw,lastPitch;
    private long still=System.nanoTime();
    private boolean filming;
    final Cinematic director=new Cinematic();
    private Track preview;
    private long previewUntil;
    private Object lastPlayer, perspective, lastVehicle;
    Track screenTrack() { return preview!=null ? preview : playing(); }

    void preview(Minecraft mc) {
        if (mc.player==null) return;
        rememberPosition(mc);
        lastPlayer=mc.player;
        perspective=mc.options.getCameraType();
        var current=playing();
        preview=current!=null && current.synced && !current.clock.paused() ? current : Track.sample();
        previewUntil=System.nanoTime()+30_000_000_000L;
    }

    private void rememberPosition(Minecraft mc) {
        var p=mc.player;
        lastVehicle=p.getVehicle();
        lastX=p.getX(); lastY=p.getY(); lastZ=p.getZ();
        lastYaw=p.getYRot(); lastPitch=p.getXRot();
    }

    // Seats can be vehicles. Compare with the idle anchor so slow travel also resets the timer.
    static boolean activeMotion(Object previous,Object vehicle,double dx,double dy,double dz,float yaw,float pitch) {
        return previous!=vehicle || Math.abs(dx)+Math.abs(dy)+Math.abs(dz)>.001 || yaw!=0 || pitch!=0;
    }

    void tick(Minecraft mc) {
        var player=mc.player;
        boolean changed=lastPlayer!=player || perspective!=mc.options.getCameraType();
        boolean moved=player!=null && activeMotion(lastVehicle,player.getVehicle(),
                player.getX()-lastX,player.getY()-lastY,player.getZ()-lastZ,
                player.getYRot()-lastYaw,player.getXRot()-lastPitch);
        lastPlayer=player;
        perspective=mc.options.getCameraType();
        if (player!=null && (changed || moved)) rememberPosition(mc);
        var playing=playing();
        overlay.announce(playing);
        boolean safe=!changed && !moved && !posing && Cinematic.eligible(mc);
        if (!safe || preview!=null && (System.nanoTime()>=previewUntil ||
                !"sample".equals(preview.key) && preview!=playing)) {
            still=System.nanoTime();
            preview=null;
        }
        var live=screenTrack();
        Style style=looks.style;
        filming=safe && (preview!=null || style.afkVideo && idle(style.afkSeconds))
            && live!=null && !live.clock.paused() && !live.clock.waiting();
        if (filming) director.tick(mc,live,style,offsetMs);
        else { director.stop(); staged=false; release(); }
        // The game slows down to 30 and later 10 pictures a second while nobody touches it.
        if (filming) mc.getFramerateLimitTracker().onInputReceived();
        world.tick(mc);
        looks.poll(false);
    }
    boolean idle(int seconds) { return System.nanoTime()-still>seconds*1_000_000_000L; }
    boolean filming() { return filming; }

    /** While the lyrics fill the screen, the game leaves out the hand, the crosshair and the hotbar. */
    boolean staged;
    private boolean borrowed;
    /**
     * Called while the HUD of a frame is collected. The hand is drawn after that, and the game and shader mods
     * ask then whether the HUD is hidden. So it counts as hidden from here until the next frame begins.
     */
    void stage(boolean on) {
        staged=on;
        if (!on) return;
        Minecraft mc=Minecraft.getInstance();
        mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden=true;
        if (!mc.gui.hud.isHidden()) { mc.gui.hud.toggle(); borrowed=true; }
    }
    void release() {
        if (!borrowed) return;
        borrowed=false;
        var game=Minecraft.getInstance().gui.hud;
        if (game.isHidden()) game.toggle();
    }

    // Drawing ------------------------------------------------------------------

    void render(GuiGraphicsExtractor g) { overlay.render(g); }

    /** Filled part of the current track, for the player bar. */
    void progress(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        Ui.rect(g,x,y,w,h,h/2,0xFF33363D);
        Track song=playing();
        if (song==null || song.durationMs<=0 && !song.live) return;
        int done=song.live ? w : (int)Math.clamp(w*song.elapsed()/song.durationMs,0L,(long)w);
        if (done>=h) Ui.rect(g,x,y,done,h,h/2,Ui.TEXT);
    }

    static String formatTime(long sec) {
        long s=Math.max(0,sec);
        return String.format(Locale.ROOT,"%d:%02d",s/60,s%60);
    }
}

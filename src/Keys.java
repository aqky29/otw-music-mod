package otw.music;

import java.util.*;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.mojang.blaze3d.platform.InputConstants.*;

/** Key shortcuts. The game lists them in its own controls screen. */
final class Keys {
    enum Action {
        HUD(KEY_UP), PANEL(KEY_DOWN), PREVIOUS(KEY_LEFT), NEXT(KEY_RIGHT), PAUSE(KEY_BACKSLASH), EARLIER(KEY_LBRACKET), LATER(KEY_RBRACKET),
        POSTCARD(KEY_F6), WORLD(-1), EDITOR(-1);
        final int key;
        Action(int key) { this.key=key; }
        String id() { return "key.otwmusic."+name().toLowerCase(Locale.ROOT); }
    }
    private final Music music;
    final Map<Action,KeyMapping> mappings=new EnumMap<>(Action.class);
    Keys(Music music) { this.music=music; }

    static Identifier category() { return Identifier.fromNamespaceAndPath("otwmusic","main"); }
    /** The loader decides how the game gets to know them. */
    Collection<KeyMapping> create(KeyMapping.Category category) {
        for (Action action:Action.values())
            mappings.put(action,action.key<0 ? new KeyMapping(action.id(),UNKNOWN.getValue(),category) : new KeyMapping(action.id(),action.key,category));
        return mappings.values();
    }

    void tick(Minecraft mc) {
        for (var entry:mappings.entrySet()) {
            KeyMapping key=entry.getValue();
            int presses=0;
            while (key.consumeClick()) presses++;
            // LyricsPlus listens to the same keys, so only a key the player chose works while it is installed.
            if (presses==0 || mc.player==null || music.rival && key.isDefault()) continue;
            run(entry.getKey(),mc);
        }
    }
    private void run(Action action,Minecraft mc) {
        LyricsHud hud=music.lyricsHud;
        Track song=hud.playing();
        boolean own=song==null || song!=music.media.track();
        switch (action) {
            case HUD -> { hud.enabled=!hud.enabled; music.savePreferences(); show(mc,hud.enabled?"Kartu lagu dan lirik ditampilkan":"Kartu lagu dan lirik disembunyikan"); }
            case PANEL -> music.command("panel");
            case EDITOR -> music.command("edit");
            case POSTCARD -> Postcard.ask(music);
            case WORLD -> {
                Style style=hud.looks.style;
                style.world3d=!style.world3d;
                show(mc,style.world3d?"Lirik 3D aktif":"Lirik 3D mati");
            }
            case EARLIER, LATER -> {
                hud.offsetMs=Math.clamp(hud.offsetMs+(action==Action.EARLIER?-100:100),-99999L,99999L);
                music.savePreferences();
                show(mc,"Waktu lirik "+(hud.offsetMs>0?"+":"")+hud.offsetMs+" ms");
            }
            case PAUSE -> {
                if (!own) music.media.send("toggle");
                else if (song==null) show(mc,"Tidak ada lagu yang diputar");
                else { music.audio.setPaused(!music.audio.paused); show(mc,music.audio.paused?"Musik dijeda":"Musik dilanjutkan"); }
            }
            case NEXT, PREVIOUS -> {
                boolean next=action==Action.NEXT;
                if (!own) music.media.send(next?"next":"prev");
                else if (song==null) show(mc,"Tidak ada lagu yang diputar");
                // One key press must not change the song for everybody.
                else if (music.global()) show(mc,"Lagu party diganti lewat panel atau /music all "+(next?"next":"prev"));
                else if (music.inZone()) show(mc,"Lagu zona mengikuti jadwal bersama");
                else music.command(next?"next":"prev");
            }
        }
    }
    private static void show(Minecraft mc,String text) { mc.player.sendOverlayMessage(Component.literal(text)); }
}

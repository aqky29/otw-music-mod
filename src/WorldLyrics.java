package otw.music;

import com.mojang.blaze3d.vertex.PoseStack;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Map.Entry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font.DisplayMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.FontDescription.Resource;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext.Block;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult.Type;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.LoggerFactory;
import otw.music.Fx.Letters;
import otw.music.Fx.Pen;
import otw.music.Halo.Text;
import otw.music.Halo.Words;
import otw.music.Karaoke.Part;
import otw.music.Ui.Picture;

final class WorldLyrics {
    private static final float EM = 10.0F;
    private static final float BASELINE = 3.4F;
    private static final int FULL_BRIGHT = 15728880;
    private static final int TRAIL = 8;
    private static final int SPECKS = 22;
    private final LyricsHud hud;
    private final List<WorldLyrics.Shown> shown = new ArrayList<>();
    private final List<WorldLyrics.Debris> debris = new ArrayList<>();
    private final Random random = new Random();
    private Track track;
    private Track trial;
    private int index = -2;
    private long lastFrame;
    private long trialUntil;
    private Level level;
    private boolean broken;
    private WorldLyrics.Shown panoramaLine;
    private WorldLyrics.Shown upcoming;
    private Panorama.Flight panoramaFlight;
    private Panorama.Placement placement;
    private boolean panoramaDrawn;
    private static final Map<String, FontDescription> FONTS = new HashMap<>();
    private static final Map<String, FormattedCharSequence> SEQUENCES = new LinkedHashMap<String, FormattedCharSequence>(64, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Entry<String, FormattedCharSequence> var1) {
            return this.size() > 1500;
        }
    };

    WorldLyrics(LyricsHud var1) {
        this.hud = var1;
    }

    void clear() {
        this.resetPanorama();
        this.shown.clear();
        this.debris.clear();
        this.index = -2;
        this.track = null;
    }

    void trial() {
        this.clear();
        this.trial = Track.sample();
        this.trialUntil = System.nanoTime() + 16000000000L;
    }

    private static float noise(long var0) {
        long var2 = var0 * -7046029254386353131L + 7146057691288625177L;
        var2 = (var2 ^ var2 >>> 30) * -4658895280553007687L;
        var2 = (var2 ^ var2 >>> 27) * -7723592293110705685L;
        return (float)((var2 ^ var2 >>> 31) >>> 40) / 1.6777216E7F;
    }

    private boolean trying() {
        return this.trialUntil != 0L && System.nanoTime() < this.trialUntil;
    }

    void render(CameraRenderState var1, PoseStack var2, SubmitNodeCollector var3) {
        this.panoramaDrawn = false;
        if (!this.broken) {
            try {
                this.frame(var1, var2, var3);
            } catch (LinkageError | RuntimeException var5) {
                this.broken = true;
                LoggerFactory.getLogger("OTW Music").error("Lirik 3D dimatikan sampai game dibuka ulang", var5);
            }
        }
    }

    private void frame(CameraRenderState var1, PoseStack var2, SubmitNodeCollector var3) {
        Minecraft var4 = Minecraft.getInstance();
        LocalPlayer var5 = var4.player;
        long var6 = System.nanoTime();
        float var8 = Math.min(0.1F, (float)(var6 - this.lastFrame) / 1.0E9F);
        this.lastFrame = var6;
        boolean var9 = this.trying();
        if (!var9 && this.trialUntil != 0L) {
            this.trialUntil = 0L;
            this.clear();
        }

        if (this.hud.posing) {
            this.hud.posed++;
        } else {
            Style var10 = this.hud.style();
            if (var4.level != this.level) {
                this.clear();
                this.level = var4.level;
            }

            Panorama view = this.hud.director.panorama();
            if (view != null && this.hud.filming() && var5 != null && var4.level != null && var1.pos != null) {
                if (this.track != null || !this.shown.isEmpty() || !this.debris.isEmpty()) {
                    this.clear();
                }

                this.drawPanorama(view, var10, var1, var2, var3, var6);
                return;
            }

            this.resetPanorama();
            if (var5 != null
                && var4.level != null
                && var1.pos != null
                && (this.hud.enabled || var9)
                && (var10.world3d || var9)
                && !var4.gui.hud.isHidden()
                && !this.hud.filming()) {
                Track var11 = var9 ? this.trial : this.hud.playing();
                if (var11 != this.track) {
                    this.leaveAll(var6);
                    this.track = var11;
                    this.index = -2;
                }

                if (this.track != null && !this.track.clock.waiting()) {
                    this.follow(var10, var5, var6);
                }

                this.advance(var1, var5, var8, var6);

                for (WorldLyrics.Shown var13 : this.shown) {
                    this.draw(var13, var1, var2, var3, var6, var8);
                }

                for (WorldLyrics.Debris var15 : this.debris) {
                    this.draw(var15, var1, var2, var3, var6);
                }
            } else if (!this.shown.isEmpty() || !this.debris.isEmpty()) {
                this.clear();
            }
        }
    }

    private void resetPanorama() {
        releaseType(this.panoramaLine);
        releaseType(this.upcoming);
        this.panoramaLine = null;
        this.upcoming = null;
        this.panoramaFlight = null;
        this.placement = null;
        this.panoramaDrawn = false;
    }

    boolean panoramaDrawn() {
        return this.panoramaDrawn && this.hud.director.panorama() != null;
    }

    private static void releaseType(WorldLyrics.Shown line) {
        if (line != null && line.type != null) {
            line.type.drop();
        }
    }

    private WorldLyrics.Shown prepareLine(Track song, int line, Style style) {
        WorldLyrics.Shown words = new WorldLyrics.Shown();
        words.track = song;
        words.index = line;
        words.fixed = true;
        words.panorama = true;
        words.style = new Style();
        words.style.worldShape = Style.Shape.GIANT;
        words.style.solid3d = true;
        words.style.solidDepth = 2;
        words.style.worldFont = style.worldFont;
        words.style.karaoke = style.karaoke;
        words.style.worldLight = style.worldLight;
        words.style.worldAnimate = false;
        String text = song.lines.get(line).text();
        this.layout(words, style.uppercase ? text.toUpperCase(Locale.ROOT) : text, Style.Shape.GIANT, line);
        words.type = PanoramaType.prepare(words.words.stream().map(word -> word.letters).toList(), style.worldFont);
        return words;
    }

    private void drawPanorama(Panorama view, Style style, CameraRenderState camera, PoseStack pose, SubmitNodeCollector out, long now) {
        Track song = this.hud.screenTrack();
        if (song != null && song.synced) {
            long time = song.now(this.hud.offsetMs);
            int line = song.index(time);
            if (this.panoramaLine != null && this.panoramaLine.track != song) {
                this.resetPanorama();
            }

            if (line >= 0 && !Track.rest(song.lines.get(line)) && (this.panoramaLine == null || this.panoramaLine.index != line)) {
                releaseType(this.panoramaLine);
                if (this.upcoming != null && this.upcoming.track == song && this.upcoming.index == line) {
                    this.panoramaLine = this.upcoming;
                    this.upcoming = null;
                } else {
                    this.panoramaLine = this.prepareLine(song, line, style);
                }

                this.panoramaLine.born = now;
                int accent = this.hud.overlay.accent(style.worldColor, song);
                this.panoramaLine.rgb = style.worldColor == Style.Accent.ALBUM && accent == 16053751 ? 16765847 : accent;
                this.placement = null;
            }

            int next = line + 1;
            if (next < song.lines.size()
                && !Track.rest(song.lines.get(next))
                && (this.upcoming == null || this.upcoming.track != song || this.upcoming.index != next)) {
                releaseType(this.upcoming);
                this.upcoming = this.prepareLine(song, next, style);
            }

            if (line >= 0 && !Track.rest(song.lines.get(line))) {
                WorldLyrics.Shown words = this.panoramaLine;
                if (!words.words.isEmpty()) {
                    if (this.panoramaFlight != view.flight()
                        || this.placement == null
                        || this.placement.close()
                        || !this.placement.visible(Minecraft.getInstance(), camera.pos)) {
                        boolean stayClose = this.placement != null && this.placement.close() && this.panoramaFlight == view.flight();
                        this.panoramaFlight = view.flight();
                        this.placement = view.place(Minecraft.getInstance(), camera, halfWidth(words), words.height, stayClose);
                        if (this.placement == null) {
                            return;
                        }
                    }

                    Vec3 center = this.placement.center();
                    words.x = center.x;
                    words.y = center.y;
                    words.z = center.z;
                    words.scale = this.placement.scale();
                    words.yaw = this.placement.yaw();
                    words.pitch = this.placement.pitch();
                    words.style.worldOpacity = Math.round(100.0F * Film.opacity(song, line, time));
                    this.draw(words, camera, pose, out, now, 0.0F);
                    this.panoramaDrawn = true;
                }
            }
        }
    }

    private void leaveAll(long var1) {
        for (WorldLyrics.Shown var4 : this.shown) {
            if (var4.gone == 0L) {
                var4.gone = var1;
            }
        }
    }

    private void follow(Style var1, LocalPlayer var2, long var3) {
        long var5 = this.track.now(this.hud.offsetMs);
        int var7 = this.track.synced ? this.front(var5) : -1;
        if (var7 != this.index) {
            boolean var8 = this.index == -2;
            this.index = var7;
            String var9 = var7 < 0 ? "" : this.track.lines.get(var7).text();
            boolean var10 = var7 < 0 || Track.rest(this.track.lines.get(var7));
            boolean var11 = var10 && var1.worldTitle && var8 && this.track.elapsed() < 20000L && !this.trying() && this.sings(var7 + 1) - var5 > 2500L;
            if (!var10 || var11 || !this.shown.stream().anyMatch(var0 -> var0.title && var0.gone == 0L)) {
                ArrayList var12 = new ArrayList();

                for (WorldLyrics.Shown var14 : this.shown) {
                    if (var14.gone == 0L && !var14.stays) {
                        if (var1.worldTrail && !var14.title) {
                            var14.stays = true;
                        } else if (var1.worldCrumble && !var14.title) {
                            this.crumble(var14, var3);
                            var12.add(var14);
                        } else {
                            var14.gone = var3;
                        }
                    }
                }

                this.shown.removeAll(var12);
                long var17 = this.shown.stream().filter(var0 -> var0.stays && var0.gone == 0L).count();

                for (WorldLyrics.Shown var16 : this.shown) {
                    if (var16.stays && var16.gone == 0L && var17-- > (var1.worldTrail ? 8 : 0)) {
                        var16.gone = var3;
                    }
                }

                if (!var10 || var11) {
                    this.shown.add(this.create(var1, var2, var11 ? null : var9, var7, var3));
                }
            }
        }
    }

    private long sings(int var1) {
        return this.track.synced && var1 < this.track.lines.size() ? this.track.lines.get(var1).timeMs() : 4611686018427387903L;
    }

    private int front(long var1) {
        int var3 = this.track.index(var1);
        int var4 = var3 + 1;
        if (var4 >= this.track.lines.size()) {
            return var3;
        } else {
            long var5 = this.track.lines.get(var4).timeMs();
            if (var3 >= 0 && var1 >= var5 - 420L) {
                float var7 = -1.0F;

                for (WorldLyrics.Shown var9 : this.shown) {
                    if (var9.index == var3 && !var9.title) {
                        var7 = var9.ends;
                    }
                }

                long var10 = this.track.lines.get(var3).timeMs() + (var7 < 0.0F ? 0L : (long)var7);
                return var1 >= var5 - Math.clamp(var5 - var10, 140, 420) ? var4 : var3;
            } else {
                return var3;
            }
        }
    }

    private static Component styled(String var0, Style.Lettering var1) {
        MutableComponent var2 = Component.literal(var0);
        if (var1 == Style.Lettering.DEFAULT) {
            return var2;
        } else {
            String var3 = "world_" + (var1 == Style.Lettering.SMOOTH ? "smooth" : var1.family);
            return var2.withStyle(
                var1x -> var1x.withFont(FONTS.computeIfAbsent(var3, var0xx -> new Resource(Identifier.fromNamespaceAndPath("otwmusic", var0xx))))
            );
        }
    }

    private static float width(String var0, Style.Lettering var1) {
        return Minecraft.getInstance().font.getSplitter().stringWidth(styled(var0, var1));
    }

    private static Letters letters(String var0, Style.Lettering var1) {
        return Letters.of(var0, Ui.separable(var0), var1xx -> width(var1xx, var1));
    }

    private WorldLyrics.Shown create(Style var1, LocalPlayer var2, String var3, int var4, long var5) {
        WorldLyrics.Shown var7 = new WorldLyrics.Shown();
        var7.style = var1;
        var7.track = this.track;
        var7.index = var4;
        var7.born = var5;
        var7.title = var3 == null;
        var7.chorus = var1.chorusMoments && this.track.chorus(var4);
        int var8 = this.hud.overlay.accent(var1.worldColor, this.track);
        var7.rgb = var8;
        Style.Shape var9 = var7.title ? Style.Shape.NORMAL : var1.worldShape;
        if (var7.title) {
            this.title(var7);
        } else {
            if (var1.uppercase) {
                var3 = var3.toUpperCase(Locale.ROOT);
            }

            this.layout(var7, var3, var9, var4);
            float var10 = (float)(this.track.until(var4) - this.track.lines.get(var4).timeMs()) / 1000.0F;
            var7.beat = Math.min(0.05F, var10 * 0.4F / Math.max(1, var7.words.size()));
            var7.typing = Math.min(0.045F, var10 * 0.45F / Math.max(1, var3.length()));
            boolean var11 = var9 == Style.Shape.NORMAL || var9 == Style.Shape.SPIN || var9 == Style.Shape.SHOOT;
            if (var1.worldNextLine && var11 && var4 + 1 < this.track.lines.size() && !Track.rest(this.track.lines.get(var4 + 1))) {
                String var12 = this.track.lines.get(var4 + 1).text();
                var7.next = letters(var1.uppercase ? var12.toUpperCase(Locale.ROOT) : var12, var1.worldFont);
            }
        }

        if (var1.worldLight && var9 != Style.Shape.RAIN) {
            ArrayList var13 = new ArrayList();

            for (WorldLyrics.Word var15 : var7.words) {
                var13.add(new Text(var15.letters.join(0, var15.letters.count()), var15.letters.width()));
            }

            var7.glow = Halo.words(var13, var1.worldFont, 3.4F);
            if (!var7.title && var9 != Style.Shape.RING) {
                specks(var7);
            }
        }

        this.place(var7, var2, var9);
        return var7;
    }

    private static void specks(WorldLyrics.Shown var0) {
        if (!var0.words.isEmpty()) {
            var0.specks = new float[88];

            for (int var1 = 0; var1 < 22; var1++) {
                long var2 = var0.index * 1000L + var1;
                WorldLyrics.Word var4 = var0.words.get((int)(noise(var2 * 3L) * var0.words.size()));
                int var5 = (int)(noise(var2 * 3L + 1L) * var4.letters.count());
                float var6 = (var4.letters.x()[var5] + var4.letters.x()[var5 + 1] - var4.letters.width()) / 2.0F;
                var0.specks[var1 * 4] = var4.x + var6 * var4.size;
                var0.specks[var1 * 4 + 1] = var4.y;
                var0.specks[var1 * 4 + 2] = var4.from == null ? -1.0F : var4.from[var5];
                var0.specks[var1 * 4 + 3] = noise(var2 * 3L + 2L);
            }
        }
    }

    private void title(WorldLyrics.Shown var1) {
        Style.Lettering var2 = var1.style.worldFont;
        ArrayList var3 = new ArrayList();
        String var4 = Ui.separable(this.track.title) && this.track.title.length() > 34 ? this.track.title.substring(0, 33).strip() + "…" : this.track.title;
        Letters var5 = letters(var4, var2);
        var1.cover = var1.style.worldLight ? Covers.picture(this.track.cover, 192, 14) : null;
        float var6 = var1.cover == null ? 0.0F : 16.0F;
        var3.add(new WorldLyrics.Word(var5, null, null, 0.0F, var6 - 5.0F, 0.0F, 0.0F, 1.25F, 0));
        if (!this.track.artist.isBlank()) {
            var3.add(new WorldLyrics.Word(letters(this.track.artist, var2), null, null, 0.0F, var6 + 8.0F, 0.0F, 0.0F, 0.62F, 1));
        }

        var1.words = var3;
        var1.height = 26.0F + 2.0F * var6;
    }

    private void layout(WorldLyrics.Shown var1, String var2, Style.Shape var3, int var4) {
        Style var5 = var1.style;
        Style.Lettering var6 = var5.worldFont;
        Letters var7 = letters(var2, var6);
        int var8 = var7.count();
        float[] var9 = null;
        float[] var10 = null;
        if (var5.karaoke && var1.track.synced && var8 > 1) {
            List<Part> var11 = var1.track.parts(var4);
            int var12 = 0;

            for (Part var14 : var11) {
                var12 += var14.text().codePointCount(0, var14.text().length());
            }

            if (!var11.isEmpty() && var12 <= var8) {
                var9 = new float[var8];
                var10 = new float[var8];
                int var39 = 0;

                for (Part var15 : var11) {
                    int var16 = var15.text().codePointCount(0, var15.text().length());
                    float var17 = (float)(var15.endMs() - var15.timeMs()) / (var16 + 1);

                    for (int var18 = 0; var18 < var16; var39++) {
                        var9[var39] = (float)(var15.timeMs() - var1.track.lines.get(var4).timeMs()) + var18 * var17;
                        var10[var39] = Math.max(1.0F, var17);
                        var18++;
                    }
                }

                while (var39 < var8) {
                    var9[var39] = var9[Math.max(0, var39 - 1)];
                    var10[var39] = 1.0F;
                    var39++;
                }

                var1.ends = var9[var8 - 1] + var10[var8 - 1];
            }
        }

        Style.Layout var37 = var3 == Style.Shape.NORMAL ? var5.worldLayout : Style.Layout.LINES;
        boolean var38 = var8 > 1
            && (var37 == Style.Layout.ARC || var3 == Style.Shape.RING || var5.worldEnter == Style.Enter.GATHER && var5.worldAnimate || var5.worldDodge);
        ArrayList<int[]> var40 = new ArrayList<>();
        int var42 = 0;

        while (var42 < var8) {
            while (var42 < var8 && var7.text()[var42].isBlank()) {
                var42++;
            }

            int var44 = var42;

            while (var42 < var8 && !var7.text()[var42].isBlank()) {
                var42++;
            }

            if (var44 < var42) {
                var40.add(new int[]{var44, var42});
            }
        }

        float var43 = Math.max(2.0F, width(" ", var6));
        float var45 = var3 == Style.Shape.GIANT
            ? 80.0F
            : (var3 != Style.Shape.RING && var3 != Style.Shape.LAND ? (var37 == Style.Layout.ARC ? 170.0F : 132.0F) : 1000000.0F);
        ArrayList<List<int[]>> var46 = new ArrayList<>();
        float var47 = 0.0F;

        for (int[] var19 : var40) {
            float var20 = var7.x()[var19[1]] - var7.x()[var19[0]];
            boolean var21 = var37 == Style.Layout.STACK && !var46.isEmpty() && (var19[1] - var19[0] > 3 || var46.getLast().size() > 1);
            if (var46.isEmpty() || var21 || var37 != Style.Layout.STACK && var47 + var43 + var20 > var45 && var47 > 0.0F) {
                var46.add(new ArrayList<>());
                var47 = 0.0F;
            }

            var46.getLast().add(var19);
            var47 += (var47 > 0.0F ? var43 : 0.0F) + var20;
        }

        if (var1.panorama && var46.size() == 2) {
            float best = Float.MAX_VALUE;
            int split = var46.getFirst().size();

            for (int i = 1; i < var40.size(); i++) {
                float left = var7.x()[((int[])var40.get(i - 1))[1]] - var7.x()[((int[])var40.getFirst())[0]];
                float right = var7.x()[((int[])var40.getLast())[1]] - var7.x()[((int[])var40.get(i))[0]];
                if (Math.abs(left - right) < best) {
                    split = i;
                    best = Math.abs(left - right);
                }
            }

            var46.set(0, var40.subList(0, split));
            var46.set(1, var40.subList(split, var40.size()));
        }

        ArrayList<WorldLyrics.Word> var49 = new ArrayList<>();
        float var50 = 0.0F;
        ArrayList var52 = new ArrayList();

        for (int var53 = 0; var53 < var46.size(); var53++) {
            List<int[]> var22 = var46.get(var53);
            float var23 = var7.x()[((int[])var22.getLast())[1]] - var7.x()[((int[])var22.getFirst())[0]];
            float var24 = 1.0F;
            if (var37 == Style.Layout.STACK) {
                var24 = Math.clamp(78.0F / Math.max(1.0F, var23), 0.75F, 2.3F);
            }

            float var25 = (var1.panorama ? 11.5F : 12.799999F) * var24;
            float var26 = -var23 * var24 / 2.0F;
            float var27 = var7.x()[((int[])var22.getFirst())[0]];
            var52.add(var25);
            var50 += var25 / 2.0F;
            float var28 = Math.max(70.0F, var23 * 0.95F);

            for (int[] var30 : var22) {
                float var31 = var26 + ((var7.x()[var30[0]] + var7.x()[var30[1]]) / 2.0F - var27) * var24;
                int var32 = var49.size();
                if (var38) {
                    for (int var62 = var30[0]; var62 < var30[1]; var62++) {
                        float var34 = var26 + ((var7.x()[var62] + var7.x()[var62 + 1]) / 2.0F - var27) * var24;
                        float var63 = 0.0F;
                        float var36 = 0.0F;
                        if (var37 == Style.Layout.ARC) {
                            var63 = var34 / var28;
                            var36 = var28 * (1.0F - (float)Math.cos(var63));
                            var34 = var28 * (float)Math.sin(var63);
                        }

                        var49.add(word(var7, var62, var62 + 1, var9, var10, var34, var50 + var36, 0.0F, var63, var24, var62));
                    }
                } else if (var37 == Style.Layout.WORDS) {
                    long var33 = (var4 * 131L + var32) * 8L + var1.track.key.hashCode();
                    float var35 = 0.86F + noise(var33) * 0.55F;
                    var49.add(
                        word(
                            var7,
                            var30[0],
                            var30[1],
                            var9,
                            var10,
                            var31 * 1.32F,
                            var50 * 1.45F + (noise(var33 + 1L) - 0.5F) * 9.0F,
                            (noise(var33 + 2L) - 0.5F) * 26.0F,
                            (noise(var33 + 3L) - 0.5F) * 0.2F,
                            var35,
                            var32
                        )
                    );
                } else if (var37 == Style.Layout.DEPTH) {
                    float[] var61 = new float[]{0.0F, -16.0F, 7.0F, -26.0F};
                    var49.add(word(var7, var30[0], var30[1], var9, var10, var31 * 1.14F, var50, var61[var32 % 4], 0.0F, var24, var32));
                } else {
                    var49.add(word(var7, var30[0], var30[1], var9, var10, var31, var50, 0.0F, 0.0F, var24, var32));
                }
            }

            var50 += var25 / 2.0F;
        }

        if (var3 == Style.Shape.RAIN && !var49.isEmpty()) {
            ArrayList var55 = new ArrayList();

            for (int var57 = 0; var57 < 26; var57++) {
                WorldLyrics.Word var59 = var49.get(var57 % var49.size());
                var55.add(new WorldLyrics.Word(var59.letters, null, null, 0.0F, 0.0F, 0.0F, 0.0F, 0.8F + var57 % 5 * 0.12F, var57));
            }

            var1.words = var55;
            var1.height = var50;
        } else {
            float var54 = var50 * (var37 == Style.Layout.WORDS ? 1.45F : 1.0F) / 2.0F;
            ArrayList var56 = new ArrayList();

            for (WorldLyrics.Word var60 : var49) {
                var56.add(new WorldLyrics.Word(var60.letters, var60.from, var60.span, var60.x, var60.y - var54, var60.z, var60.turn, var60.size, var60.order));
            }

            var1.words = var56;
            var1.height = var54 * 2.0F;
        }
    }

    private static WorldLyrics.Word word(
        Letters var0, int var1, int var2, float[] var3, float[] var4, float var5, float var6, float var7, float var8, float var9, int var10
    ) {
        return new WorldLyrics.Word(
            var0.part(var1, var2),
            var3 == null ? null : Arrays.copyOfRange(var3, var1, var2),
            var4 == null ? null : Arrays.copyOfRange(var4, var1, var2),
            var5,
            var6,
            var7,
            var8,
            var9,
            var10
        );
    }

    private static float halfWidth(WorldLyrics.Shown var0) {
        float var1 = 10.0F;

        for (WorldLyrics.Word var3 : var0.words) {
            var1 = Math.max(var1, Math.abs(var3.x) + var3.letters.width() * var3.size / 2.0F);
        }

        return var1;
    }

    private static Vec3 direction(float var0, float var1) {
        double var2 = Math.toRadians(var0);
        double var4 = Math.toRadians(var1);
        double var6 = Math.cos(var4);
        return new Vec3(-Math.sin(var2) * var6, -Math.sin(var4), Math.cos(var2) * var6);
    }

    private void place(WorldLyrics.Shown var1, LocalPlayer var2, Style.Shape var3) {
        Style var4 = var1.style;
        Vec3 var5 = var2.getEyePosition();
        float var6 = var2.getYRot();
        float var7 = Math.clamp(var2.getXRot(), -35.0F, 18.0F);
        float var8 = var4.worldDistance;
        double var9 = 0.0;
        if (var4.worldElytra) {
            Entity var11 = (Entity)(var2.getVehicle() == null ? var2 : var2.getVehicle());
            Vec3 var12 = var11.getDeltaMovement();
            var9 = var12.length() * 20.0;
            if (var9 > 7.0) {
                var8 += (float)Math.min(var9 * 0.95, 48.0);
                if (var2.isFallFlying()) {
                    var6 = (float)Math.toDegrees(Math.atan2(-var12.x, var12.z));
                }
            }
        }

        float var26 = (var1.chorus ? 1.24F : 1.0F) * var4.worldScale / 100.0F;
        float var27 = var3 == Style.Shape.GIANT ? 0.045F : 0.0082F;
        float var13 = halfWidth(var1);
        if (var3 != Style.Shape.RING && var3 != Style.Shape.RAIN) {
            var26 = Math.min(
                var26,
                Math.min(
                    (var3 == Style.Shape.GIANT ? 0.8F : 0.62F) / (var27 * var13),
                    (var3 == Style.Shape.GIANT ? 0.42F : 0.36F) / (var27 * Math.max(1.0F, var1.height / 2.0F))
                )
            );
        }

        var1.wide = (float)Math.toDegrees(Math.atan(var27 * var26 * var13));
        var1.tall = (float)Math.toDegrees(Math.atan(var27 * var26 * var1.height / 2.0F));
        if (var4.worldPlacement == Style.Spot.SCATTER && !var1.title && (var3 == Style.Shape.NORMAL || var3 == Style.Shape.SPIN || var3 == Style.Shape.SHOOT)) {
            float var14 = var6;
            float var15 = var7;
            float var16 = -1.0F;
            float var17 = var9 > 7.0 ? 0.4F : 1.0F;

            for (int var18 = 0; var18 < 24 && var16 < 1.0F; var18++) {
                long var19 = (var1.index * 31L + var18) * 8L + this.track.key.hashCode();
                float var21 = Math.max(3.0F, Math.min(24.0F, 40.0F - var1.wide));
                float var22 = Math.max(2.0F, 26.0F - var1.tall);
                float var23 = ((var1.index + var18) % 2 == 0 ? 1 : -1) * (0.3F + 0.7F * noise(var19)) * var21 * var17;
                float var24 = (noise(var19 + 1L) * (var22 + 5.0F) - 5.0F) * var17;
                if (var18 > 5) {
                    var23 *= 1.0F + (var18 - 5) * 0.14F;
                    var24 *= 1.0F + (var18 - 5) * 0.08F;
                }

                float var25 = this.clear(var1, var5, var6 + var23, var7 - var24);
                if (var25 > var16) {
                    var16 = var25;
                    var14 = var6 + var23;
                    var15 = var7 - var24;
                }
            }

            var6 = var14;
            var7 = Math.clamp(var15, -48.0F, 16.0F);
            var8 *= 0.88F + noise(var1.index * 8L + 5L + this.track.key.hashCode()) * 0.24F;
        }

        if (var3 == Style.Shape.GIANT) {
            var8 = Math.max(16.0F, var8 * 1.7F);
            var7 = 0.0F;
        } else if (var3 == Style.Shape.LAND) {
            var8 = Math.min(var8, 9.0F);
            var7 = 0.0F;
        }

        if (var4.worldAvoidBlocks && var3 != Style.Shape.GIANT && var3 != Style.Shape.RAIN && var3 != Style.Shape.RING) {
            float var28 = 0.0F;
            float var30 = var7;

            for (byte var31 = 0; var31 <= 30 && var28 < Math.min(var8, 6.0F); var31 = (byte)(var31 + 6)) {
                float var32 = this.open(var2, var5, var6, var7 - var31, var8, var27 * var26 * var13, var27 * var26 * var1.height / 2.0F);
                if (var32 > var28 + 0.5F) {
                    var28 = var32;
                    var30 = var7 - var31;
                }
            }

            var7 = var30;
            var8 = Math.max(2.6F, var28);
        }

        Vec3 var29 = direction(var6, var7);
        var1.scale = var27 * var8 * var26;
        var1.x = var5.x + var29.x * var8;
        var1.y = var5.y + var29.y * var8;
        var1.z = var5.z + var29.z * var8;
        var1.yaw = var6;
        var1.pitch = var7;
        var1.fixed = var4.solid3d || var3 != Style.Shape.NORMAL;
        switch (var3) {
            case GIANT:
                var1.y = this.ground(var1.x, var5.y + 4.0, var1.z, 24, var5.y - 1.6) + var1.height / 2.0F * var1.scale;
                var1.pitch = 0.0F;
                break;
            case LAND:
                var1.y = this.ground(var1.x, var5.y + 1.0, var1.z, 12, var5.y - 1.6);
                var1.pitch = 0.0F;
                break;
            case RING:
                var1.x = var5.x;
                var1.y = var5.y + 0.35;
                var1.z = var5.z;
                var1.scale = 0.036F * var26;
                var1.pitch = 0.0F;
                break;
            case RAIN:
                var1.x = var5.x;
                var1.y = var5.y;
                var1.z = var5.z;
                var1.scale = 0.03F * var26;
                break;
            case SPIN:
            case SHOOT:
                var1.pitch = Math.clamp(var7, -12.0F, 12.0F);
        }
    }

    private float clear(WorldLyrics.Shown var1, Vec3 var2, float var3, float var4) {
        float var5 = 9.0F;

        for (WorldLyrics.Shown var7 : this.shown) {
            if (var7 != var1 && var7.wide != 0.0F) {
                double var8 = var7.x - var2.x;
                double var10 = var7.y - var2.y;
                double var12 = var7.z - var2.z;
                float var14 = Math.abs(Mth.wrapDegrees((float)Math.toDegrees(Math.atan2(-var8, var12)) - var3));
                float var15 = Math.abs((float)(-Math.toDegrees(Math.atan2(var10, Math.hypot(var8, var12)))) - var4);
                var5 = Math.min(var5, Math.max(var14 / (var7.wide + var1.wide + 1.0F), var15 / (var7.tall + var1.tall + 1.0F)));
            }
        }

        return var5;
    }

    private float open(LocalPlayer var1, Vec3 var2, float var3, float var4, float var5, float var6, float var7) {
        Vec3 var8 = direction(var3, var4);
        Vec3 var9 = direction(var3 + 90.0F, 0.0F);
        float var10 = var5;

        for (int var11 = 0; var11 < 5; var11++) {
            double var12 = var11 == 1 ? -var6 : (var11 == 2 ? var6 : 0.0);
            double var14 = var11 == 3 ? -var7 : (var11 == 4 ? var7 : 0.0);
            Vec3 var16 = new Vec3(var8.x + var9.x * var12, var8.y + var14, var8.z + var9.z * var12);
            Vec3 var17 = var2.add(var16.scale(var5 + 0.6));
            BlockHitResult var18 = var1.level().clip(new ClipContext(var2, var17, Block.COLLIDER, Fluid.NONE, var1));
            if (var18.getType() != Type.MISS) {
                var10 = Math.min(var10, (float)(var18.getLocation().distanceTo(var2) / var16.length()) - 0.6F);
            }
        }

        return var10;
    }

    private boolean solid(double var1, double var3, double var5) {
        BlockPos var7 = BlockPos.containing(var1, var3, var5);
        return this.level != null && !this.level.getBlockState(var7).getCollisionShape(this.level, var7).isEmpty();
    }

    private double ground(double var1, double var3, double var5, int var7, double var8) {
        for (int var10 = 0; var10 <= var7; var10++) {
            if (this.solid(var1, var3 - var10, var5) && !this.solid(var1, var3 - var10 + 1.0, var5)) {
                return Math.floor(var3 - var10) + 1.0;
            }
        }

        return var8;
    }

    private void crumble(WorldLyrics.Shown var1, long var2) {
        Matrix4f var4 = new Matrix4f().rotate(facing(var1, null)).scale(var1.scale, -var1.scale, var1.scale);

        for (WorldLyrics.Word var6 : var1.words) {
            float var7 = -var6.letters.width() / 2.0F;

            for (int var8 = 0; var8 < var6.letters.count() && this.debris.size() < 260; var8++) {
                if (!var6.letters.text()[var8].isBlank()) {
                    Vector3f var9 = var4.transformPosition(
                        new Vector3f(var6.x + (var7 + (var6.letters.x()[var8] + var6.letters.x()[var8 + 1]) / 2.0F) * var6.size, var6.y, var6.z)
                    );
                    WorldLyrics.Debris var10 = new WorldLyrics.Debris();
                    var10.letter = var6.letters.part(var8, var8 + 1);
                    var10.style = var1.style;
                    var10.x = var1.x + var9.x;
                    var10.y = var1.y + var9.y;
                    var10.z = var1.z + var9.z;
                    var10.vx = (this.random.nextFloat() - 0.5) * 1.6;
                    var10.vy = this.random.nextFloat() * 2.2;
                    var10.vz = (this.random.nextFloat() - 0.5) * 1.6;
                    var10.yaw = var1.yaw + (this.random.nextFloat() - 0.5F) * 24.0F;
                    var10.spin = (this.random.nextFloat() - 0.5F) * 5.0F;
                    var10.scale = var1.scale * var6.size;
                    var10.rgb = var1.rgb;
                    var10.born = var2;
                    var10.ground = this.ground(var10.x, var10.y, var10.z, 40, var10.y - 40.0);
                    this.debris.add(var10);
                }
            }
        }
    }

    private void advance(CameraRenderState var1, LocalPlayer var2, float var3, long var4) {
        this.shown
            .removeIf(
                var4xx -> {
                    double var5 = var4xx.x - var1.pos.x;
                    double var7x = var4xx.y - var1.pos.y;
                    double var9 = var4xx.z - var1.pos.z;
                    if (var5 * var5 + var7x * var7x + var9 * var9 > 19600.0) {
                        return true;
                    } else {
                        if (var4xx.title
                            && var4xx.gone == 0L
                            && var4xx.track == this.track
                            && this.sings(var4xx.index + 1) - this.track.now(this.hud.offsetMs) < 1050L) {
                            var4xx.gone = var4;
                        }

                        if (var4xx.gone == 0L && var4 - var4xx.born > (var4xx.title ? 6500000000L : (var4xx.stays ? 45000000000L : Long.MAX_VALUE))) {
                            var4xx.gone = var4;
                        }

                        return var4xx.gone != 0L && var4 - var4xx.gone > 1100000000L;
                    }
                }
            );
        Vec3 var6 = var2.position();
        Vec3 var7 = var2.getDeltaMovement();
        double var8 = Math.hypot(var7.x, var7.z);
        this.debris.removeIf(var2x -> var4 - var2x.born > 9000000000L);

        for (WorldLyrics.Debris var11 : this.debris) {
            float var12 = 3.6000001F * var11.scale;
            double var13 = var11.x - var6.x;
            double var15 = var11.z - var6.z;
            if (var11.lying && var8 > 0.04 && var13 * var13 + var15 * var15 < 0.8 && Math.abs(var11.y - var6.y) < 1.2) {
                var11.lying = false;
                var11.vx = var7.x * 45.0 + var13 * 2.0;
                var11.vz = var7.z * 45.0 + var15 * 2.0;
                var11.vy = 3.0F + this.random.nextFloat() * 2.0F;
                var11.spin = (this.random.nextFloat() - 0.5F) * 14.0F;
            }

            if (!var11.lying) {
                var11.vy -= 15.0F * var3;
                double var17 = var11.x + var11.vx * var3;
                double var19 = var11.z + var11.vz * var3;
                if (this.solid(var17, var11.y, var19)) {
                    var11.vx *= -0.3;
                    var11.vz *= -0.3;
                    var17 = var11.x;
                    var19 = var11.z;
                }

                if ((int)Math.floor(var17) != (int)Math.floor(var11.x) || (int)Math.floor(var19) != (int)Math.floor(var11.z)) {
                    var11.ground = this.ground(var17, var11.y, var19, 40, var11.y - 40.0);
                }

                var11.x = var17;
                var11.z = var19;
                var11.y = var11.y + var11.vy * var3;
                var11.turn = var11.turn + var11.spin * var3;
                if (var11.y <= var11.ground + var12 && var11.vy < 0.0) {
                    var11.y = var11.ground + var12;
                    if (var11.vy < -2.5) {
                        var11.vy *= -0.32;
                        var11.vx *= 0.6;
                        var11.vz *= 0.6;
                        var11.spin *= 0.5F;
                    } else {
                        var11.lying = true;
                        var11.spin = 0.0F;
                        var11.vx = var11.vy = var11.vz = 0.0;
                    }
                }
            }
        }
    }

    void tick(Minecraft var1) {
        if (!this.broken
            && !this.shown.isEmpty()
            && var1.level != null
            && var1.player != null
            && this.hud.style().worldReactive
            && var1.player.tickCount % 3 == 0) {
            WorldLyrics.Shown var2 = this.shown.getLast();
            if (var2.gone == 0L && !var2.stays && !var2.title && var2.style.worldShape == Style.Shape.NORMAL && !var2.words.isEmpty()) {
                BlockPos var6 = BlockPos.containing(var2.x, var2.y, var2.z);
                SimpleParticleType var3;
                double var4;
                if (var1.player.isUnderWater()) {
                    var3 = ParticleTypes.BUBBLE;
                    var4 = 0.12;
                } else if (var1.level.dimension() == Level.NETHER) {
                    var3 = ParticleTypes.SMALL_FLAME;
                    var4 = 0.02;
                } else if (var1.level.dimension() == Level.END) {
                    var3 = ParticleTypes.REVERSE_PORTAL;
                    var4 = 0.02;
                } else {
                    if (!var1.level.isRaining() || !var1.level.isRainingAt(var6)) {
                        return;
                    }

                    var3 = ParticleTypes.FALLING_WATER;
                    var4 = 0.0;
                }

                WorldLyrics.Word var7 = var2.words.get(this.random.nextInt(var2.words.size()));
                Vector3f var8 = new Matrix4f()
                    .rotate(facing(var2, null))
                    .scale(var2.scale, -var2.scale, var2.scale)
                    .transformPosition(
                        new Vector3f(
                            var7.x + (this.random.nextFloat() - 0.5F) * var7.letters.width() * var7.size,
                            var7.y + (this.random.nextFloat() - 0.3F) * 8.0F,
                            var7.z + 0.5F
                        )
                    );
                var1.level
                    .addParticle(
                        var3,
                        var2.x + var8.x,
                        var2.y + var8.y,
                        var2.z + var8.z,
                        (this.random.nextFloat() - 0.5) * 0.02,
                        var4,
                        (this.random.nextFloat() - 0.5) * 0.02
                    );
            }
        }
    }

    private static Quaternionf facing(WorldLyrics.Shown var0, CameraRenderState var1) {
        float var2 = var0.yaw;
        float var3 = var0.pitch;
        if (var1 != null && !var0.fixed) {
            double var4 = var0.x - var1.pos.x;
            double var6 = var0.y - var1.pos.y;
            double var8 = var0.z - var1.pos.z;
            double var10 = Math.hypot(var4, var8);
            if (var10 > 0.01) {
                var2 = (float)Math.toDegrees(Math.atan2(-var4, var8));
                var3 = (float)(-Math.toDegrees(Math.atan2(var6, var10)));
            }
        }

        return new Quaternionf().rotationYXZ((float) Math.PI - (float)Math.toRadians(var2), -((float)Math.toRadians(var3)), 0.0F);
    }

    private static float back(float var0) {
        var0 = Math.clamp(var0, 0.0F, 1.0F) - 1.0F;
        return 1.0F + 2.7F * var0 * var0 * var0 + 1.7F * var0 * var0;
    }

    private static float bounce(float var0) {
        var0 = Math.clamp(var0, 0.0F, 1.0F);
        if (var0 < 0.36F) {
            return 7.56F * var0 * var0;
        } else if (var0 < 0.73F) {
            var0 -= 0.545F;
            return 7.56F * var0 * var0 + 0.75F;
        } else if (var0 < 0.91F) {
            var0 -= 0.818F;
            return 7.56F * var0 * var0 + 0.9375F;
        } else {
            var0 -= 0.955F;
            return Math.min(1.0F, 7.56F * var0 * var0 + 0.984F);
        }
    }

    private void draw(WorldLyrics.Shown var1, CameraRenderState var2, PoseStack var3, SubmitNodeCollector var4, long var5, float var7) {
        Style var8 = var1.style;
        Style.Shape var9 = var1.title ? Style.Shape.NORMAL : var8.worldShape;
        float var10 = (float)(var5 - var1.born) / 1.0E9F;
        float var11 = var1.gone != 0L ? Math.min(1.0F, (float)(var5 - var1.gone) / 1.0E9F) : 0.0F;
        double var12 = var5 / 1.0E9 % 100000.0;
        boolean var14 = var1.stays;
        boolean var15 = var8.worldPlacement == Style.Spot.FOLLOW && var9 == Style.Shape.NORMAL && !var14 && var11 == 0.0F;
        if (var15) {
            float var16 = (float)Math.sqrt(sq(var1.x - var2.pos.x) + sq(var1.y - var2.pos.y) + sq(var1.z - var2.pos.z));
            float var17 = Math.clamp(var16, 2.6F, (float)(var8.worldDistance + 50));
            Vec3 var18 = direction(var2.yRot, Math.clamp(var2.xRot - 3.0F, -80.0F, 80.0F));
            float var19 = var10 < 0.05F ? 1.0F : 1.0F - (float)Math.exp(-var7 * 5.0F);
            var1.x = var1.x + (var2.pos.x + var18.x * var17 - var1.x) * var19;
            var1.y = var1.y + (var2.pos.y + var18.y * var17 - var1.y) * var19;
            var1.z = var1.z + (var2.pos.z + var18.z * var17 - var1.z) * var19;
        }

        if (var9 == Style.Shape.RING || var9 == Style.Shape.RAIN) {
            float var49 = 1.0F - (float)Math.exp(-var7 * 6.0F);
            var1.x = var1.x + (var2.pos.x - var1.x) * var49;
            var1.z = var1.z + (var2.pos.z - var1.z) * var49;
            if (var9 == Style.Shape.RING) {
                var1.y = var1.y + (var2.pos.y + 0.35 - var1.y) * var49;
            }
        }

        float var50 = var8.worldAnimate && !var1.fixed ? (float)Math.sin(var12 * 1.1 + var1.index) * 1.6F : 0.0F;
        float var51 = var8.worldOpacity / 100.0F * (var14 ? 0.5F : 1.0F);
        long var52 = var1.index >= 0
            ? var1.track.now(this.hud.offsetMs) - var1.track.lines.get(Math.min(var1.index, var1.track.lines.size() - 1)).timeMs()
            : 0L;
        int var20 = var1.words.size();
        var3.pushPose();
        var3.translate(var1.x - var2.pos.x, var1.y - var2.pos.y, var1.z - var2.pos.z);
        Matrix4f var21 = new Matrix4f().rotate(facing(var1, var2));
        if (var9 != Style.Shape.RING && var9 != Style.Shape.RAIN) {
            var3.mulPose(var21);
        }

        var3.scale(var1.scale, -var1.scale, var1.scale);
        float[] var22 = var8.worldDodge && !var14 ? aim(var1, var2, var21) : null;

        for (int var23 = 0; var23 < var20; var23++) {
            WorldLyrics.Word var24 = var1.words.get(var23);
            float var25 = var24.x;
            float var26 = var24.y + var50;
            float var27 = var24.z;
            float var28 = var24.turn;
            float var29 = var24.size;
            float var30 = var51;
            float var31 = 0.0F;
            float var32 = 0.0F;
            float var33 = 0.0F;
            float var34 = 0.0F;
            float[] var35 = null;
            float[] var36 = null;
            boolean var37 = false;
            float var38 = var24.order * var1.beat;
            float var39 = Math.clamp((var10 - var38) / 0.42F, 0.0F, 1.0F);
            float var40 = 1.0F - (1.0F - var39) * (1.0F - var39) * (1.0F - var39);
            if (var9 == Style.Shape.NORMAL || var9 == Style.Shape.SPIN) {
                if (!var8.worldAnimate) {
                    var30 = var51 * Math.min(1.0F, var10 / 0.15F);
                } else {
                    switch (var8.worldEnter) {
                        case FOCUS:
                            float var58 = Math.clamp((var10 - var38 * 0.8F) / 0.55F, 0.0F, 1.0F);
                            float var42 = (1.0F - var58) * (1.0F - var58) * (1.0F - var58);
                            var27 += var42 * 26.0F;
                            var26 += var42 * 4.0F;
                            var25 *= 1.0F + 0.07F * var42;
                            var30 = var51 * Math.min(1.0F, var58 * 3.0F);
                            var33 = var42;
                            break;
                        case TYPE:
                            var35 = new float[var24.letters.count()];

                            for (int var57 = 0; var57 < var35.length; var57++) {
                                var35[var57] = Math.clamp((var10 - (var24.letters.first() + var57) * var1.typing) / 0.06F, 0.0F, 1.0F);
                            }
                            break;
                        case FADE:
                            var30 = var51 * Fx.smooth(var10 / 0.6F);
                            break;
                        case POP:
                            var29 *= Math.max(0.0F, back(var39));
                            var30 = var51 * Math.min(1.0F, var39 * 3.0F);
                            break;
                        case SLIDE:
                            var25 -= (1.0F - var40) * 46.0F;
                            var30 = var51 * var40;
                            break;
                        case DROP:
                            var26 -= (1.0F - bounce(var39 * 0.9F + (var39 >= 1.0F ? 0.1F : 0.0F))) * 58.0F;
                            var30 = var51 * Math.min(1.0F, var39 * 4.0F);
                            break;
                        case GATHER:
                            float var41 = 1.0F - Fx.smooth(Math.min(1.0F, var10 / 0.75F));
                            var25 += var24.dice(1) * 95.0F * var41;
                            var26 += var24.dice(2) * 62.0F * var41;
                            var27 += var24.dice(3) * 80.0F * var41;
                            var28 += var24.dice(4) * 2.4F * var41;
                            var30 = var51 * (1.0F - var41 * var41);
                    }
                }
            }

            switch (var9) {
                case GIANT:
                    if (!var1.panorama) {
                        float var61 = Math.clamp((var10 - var24.order * 0.07F) / 0.9F, 0.0F, 1.0F);
                        var26 += (1.0F - back(var61)) * (var1.height + 16.0F);
                        var30 *= Math.min(1.0F, var61 * 6.0F);
                    }
                    break;
                case LAND:
                    float var60 = Math.clamp((var10 - var24.order * 0.16F) / 0.75F, 0.0F, 1.0F);
                    var26 = -4.2F * var29 - (1.0F - bounce(var60)) * 150.0F / Math.max(0.4F, var1.scale / 0.07F);
                    var30 *= Math.min(1.0F, var60 * 8.0F);
                    var32 = (1.0F - var60) * var24.dice(5) * 0.9F;
                case RING:
                case RAIN:
                default:
                    break;
                case SPIN:
                    var31 = (float)(var12 * 1.5 + var24.order * 0.7);
                    var26 += (float)Math.sin(var12 * 2.0 + var24.order) * 2.0F;
                    var37 = true;
                    break;
                case SHOOT:
                    float var59 = var24.from == null ? var10 - var24.order * 0.14F : ((float)var52 - var24.from[0]) / 1000.0F;
                    float var68 = Math.clamp(var59 / 0.5F, 0.0F, 1.0F);
                    float var43 = 1.0F - (1.0F - var68) * (1.0F - var68) * (1.0F - var68);
                    float var44 = (float)Math.sqrt(sq(var1.x - var2.pos.x) + sq(var1.y - var2.pos.y) + sq(var1.z - var2.pos.z)) / var1.scale;
                    var25 *= var43;
                    var26 = var26 * var43 + (1.0F - var43) * 12.0F;
                    var27 += (1.0F - var43) * var44 * 0.93F;
                    var29 *= 0.25F + 0.75F * var43;
                    var30 *= var68 <= 0.0F ? 0.0F : Math.min(1.0F, var68 * 5.0F);
            }

            if (var11 > 0.0F) {
                float var62 = Math.min(1.0F, var11 / (var8.worldExit == Style.Exit.LIGHT ? 0.55F : 0.85F));
                float var69 = Fx.smooth(var62);
                if (!var8.worldAnimate) {
                    var30 *= Math.max(0.0F, 1.0F - var11 / 0.25F);
                } else {
                    switch (var8.worldExit) {
                        case LIGHT:
                            var26 -= var69 * 9.0F;
                            var27 -= var69 * 16.0F;
                            var30 *= (1.0F - var62) * (1.0F - var62);
                            var33 = Math.max(var33, Fx.smooth(var11 / 0.3F));
                            break;
                        case DRIFT:
                            var26 -= var69 * 17.0F;
                            var30 *= 1.0F - var69;
                            break;
                        case FADE:
                            var30 *= 1.0F - var69;
                            break;
                        case SHRINK:
                            var29 *= 1.0F - var69;
                            var30 *= 1.0F - var62 * var62;
                            break;
                        case FALL:
                            var26 += var62 * var62 * 88.0F;
                            var28 += var24.dice(6) * var62 * 1.1F;
                            var30 *= 1.0F - var62 * var62 * var62;
                            break;
                        case ZOOM:
                            var27 += var69 * 72.0F;
                            var29 *= 1.0F + var69 * 0.7F;
                            var30 *= 1.0F - var69;
                    }
                }
            }

            if (var22 != null) {
                float var63 = var25 - var22[0];
                float var70 = var26 - var22[1];
                float var74 = (float)Math.sqrt(var63 * var63 + var70 * var70);
                float var77 = Math.max(0.0F, 1.0F - var74 / 30.0F);
                float var45 = var74 < 0.01F ? 0.0F : var63 / var74 * var77 * var77 * 30.0F;
                float var46 = var74 < 0.01F ? 0.0F : var70 / var74 * var77 * var77 * 30.0F;
                float var47 = 1.0F - (float)Math.exp(-var7 * 10.0F);
                var24.pushX = var24.pushX + (var45 - var24.pushX) * var47;
                var24.pushY = var24.pushY + (var46 - var24.pushY) * var47;
                var25 += var24.pushX;
                var26 += var24.pushY;
            }

            if (!(var30 < 0.03F) && !(var29 < 0.02F)) {
                if (var24.from != null && !var14) {
                    var36 = new float[var24.letters.count()];

                    for (int var64 = 0; var64 < var36.length; var64++) {
                        var36[var64] = Math.clamp(((float)var52 - var24.from[var64]) / var24.span[var64], 0.0F, 1.0F);
                    }

                    if (var8.worldLight && var8.worldAnimate && var9 != Style.Shape.RING) {
                        int var65 = var36.length - 1;
                        float var71 = var24.from[0];
                        float var75 = var24.from[var65] + var24.span[var65];
                        float var78 = var75 - var71;
                        var34 = Fx.smooth(((float)var52 - var71) / Math.clamp(var78, 160.0F, 480.0F)) * (1.0F - Fx.smooth(((float)var52 - var75) / 650.0F));
                        var27 += var34 * 2.5F;
                        var26 -= var34 * 1.1F;
                        var29 *= 1.0F + var34 * Math.min(var78 > 900.0F ? 0.1F : 0.04F, 2.2F / var24.letters.width());
                    }
                }

                if (var1.panorama) {
                    float entering = Fx.smooth(((float)var52 - Math.min(110, var23 * 27)) / 390.0F);
                    float accent = 0.0F;
                    if (var24.from != null && var24.from.length > 0) {
                        int last = var24.from.length - 1;
                        float end = var24.from[last] + var24.span[last];
                        accent = Fx.smooth(((float)var52 - var24.from[0] + 90.0F) / 230.0F) * (1.0F - Fx.smooth(((float)var52 - end) / 420.0F));
                    }

                    var26 += 0.95F * (1.0F - entering) - 0.44F * accent;
                    var27 += 1.18F * accent - 0.55F * (1.0F - entering) - Math.clamp(var24.y * 0.08F, -0.65F, 0.65F);
                    var30 *= 0.45F + 0.55F * entering;
                    var34 = accent;
                }

                var3.pushPose();
                if (var9 == Style.Shape.RING) {
                    float var66 = 3.4F / var1.scale;
                    float var72 = var25 / var66 + (float)Math.sin(var12 * 0.25) * 0.12F;
                    var30 *= Math.min(1.0F, Math.max(0.0F, (var10 - var24.order * 0.02F) / 0.3F));
                    var3.mulPose(new Matrix4f().rotateY((float) Math.PI - (float)Math.toRadians(var1.yaw) - var72));
                    var3.translate(0.0F, var26, -var66);
                } else if (var9 == Style.Shape.RAIN) {
                    float var67 = 2.6F + 3.4F * (var24.dice(1) + 1.0F);
                    float var73 = (float) Math.PI * var24.dice(2);
                    float var76 = 1.1F + 0.5F * (var24.dice(3) + 1.0F);
                    float var79 = 8.0F;
                    float var80 = (var10 * var76 + (var24.dice(4) + 1.0F) * var79 / 2.0F) % var79;
                    float var81 = (float)Math.cos(var73) * var67 + (float)Math.sin(var12 + var24.order) * 0.3F;
                    float var82 = (float)Math.sin(var73) * var67;
                    var30 *= Math.min(1.0F, Math.min(var10 / 0.5F, Math.min(var80 / 0.8F, (var79 - var80) / 1.2F)));
                    if (var30 < 0.03F) {
                        var3.popPose();
                        continue;
                    }

                    var3.translate(var81 / var1.scale, (var80 - 5.5F) / var1.scale, var82 / var1.scale);
                    float var48 = (float)Math.atan2(-var81, var82);
                    var3.mulPose(new Matrix4f().rotateY((float) Math.PI - var48));
                    var28 += (float)Math.sin(var12 * 1.3 + var24.order) * 0.25F;
                } else {
                    var3.translate(var25, var26, var27);
                }

                if (var32 != 0.0F) {
                    var3.mulPose(new Matrix4f().rotateX(var32));
                }

                if (var28 != 0.0F) {
                    var3.mulPose(new Matrix4f().rotateZ(var28));
                }

                if (var31 != 0.0F) {
                    var3.mulPose(new Matrix4f().rotateY(var31));
                }

                var3.scale(var29, var29, var29);
                if (var1.type != null && var1.type.ready()) {
                    if (var8.worldLight && var34 > 0.01F) {
                        Halo.spot(var3, var4, 0.0F, 0.0F, -2.4F, var24.letters.width() + 12.0F, 17.0F, Fx.argb(var1.rgb, 0.34F * var34 * var30));
                    }

                    var1.type.draw(var3, var4, var23, var24.letters, var36, var1.rgb, var30, var34);
                    var3.popPose();
                } else {
                    if (var8.worldLight) {
                        this.shine(var1, var24, var23, var35, var36, var52, var30, var33, var34, var9, var3, var4);
                    }

                    this.paint(
                        var1,
                        var24.letters,
                        var35,
                        var36,
                        var1.glow != null && var1.glow.ready() ? var30 * (1.0F - var33) * (1.0F - var33) : var30 * (1.0F - var33),
                        var3,
                        var4,
                        var12,
                        var9,
                        var37
                    );
                    var3.popPose();
                }
            }
        }

        if (var1.cover != null && var1.cover.ready()) {
            float var53 = var8.worldAnimate ? Fx.smooth(var10 / 0.7F) : 1.0F;
            float var55 = var51 * var53 * (1.0F - Fx.smooth(var11 / 0.6F));
            float var56 = (1.0F - var53) * 20.0F - Fx.smooth(var11) * 16.0F;
            Halo.spot(var3, var4, 0.0F, -13.0F + var50, var56 - 1.5F, 92.0F, 92.0F, Fx.argb(var1.rgb, 0.5F * var55));
            Halo.spot(var3, var4, 0.8F, -11.0F + var50, var56 - 0.8F, 46.0F, 46.0F, Fx.argb(329226, 0.8F * var55));
            Halo.picture(var3, var4, var1.cover.id(), 0.0F, -13.0F + var50, var56, 27.0F, 27.0F, Fx.argb(16777215, var55));
        }

        if (var1.specks != null && var8.worldAnimate && !var14) {
            sparkle(var1, var52, var11, var51, var50, var12, var3, var4);
        }

        if (var1.next != null && var1.gone == 0L && var10 > 0.25F) {
            var3.pushPose();
            var3.translate(0.0F, var1.height / 2.0F + 6.2F + var50, 0.0F);
            var3.scale(0.5F, 0.5F, 0.5F);
            WorldLyrics.WorldPen var54 = new WorldLyrics.WorldPen(var3, var4, -var1.next.width() / 2.0F, var8.worldFont, DisplayMode.NORMAL, 1.0F);
            Fx.draw(
                Style.Effect.NONE, 0.0F, Fx.argb(16777215, var51 * 0.5F * Math.min(1.0F, (var10 - 0.25F) / 0.4F)), var1.next, null, 10.0F, var12, var54, true
            );
            var3.popPose();
        }

        var3.popPose();
    }

    private static double sq(double var0) {
        return var0 * var0;
    }

    private static float[] aim(WorldLyrics.Shown var0, CameraRenderState var1, Matrix4f var2) {
        Matrix4f var3 = new Matrix4f(var2).invert();
        Vector3f var4 = var3.transformDirection(new Vector3f((float)(var1.pos.x - var0.x), (float)(var1.pos.y - var0.y), (float)(var1.pos.z - var0.z)));
        Vec3 var5 = direction(var1.yRot, var1.xRot);
        Vector3f var6 = var3.transformDirection(new Vector3f((float)var5.x, (float)var5.y, (float)var5.z));
        if (Math.abs(var6.z) < 1.0E-4F) {
            return null;
        } else {
            float var7 = -var4.z / var6.z;
            return var7 < 0.0F ? null : new float[]{(var4.x + var6.x * var7) / var0.scale, -(var4.y + var6.y * var7) / var0.scale};
        }
    }

    private static int layers(Style var0, Style.Shape var1) {
        int var2 = var0.solid3d ? var0.solidDepth : (var1 == Style.Shape.GIANT ? 5 : (var1 == Style.Shape.SPIN ? 2 : 0));
        return Math.min(16, var2 * 2);
    }

    private void shine(
        WorldLyrics.Shown var1,
        WorldLyrics.Word var2,
        int var3,
        float[] var4,
        float[] var5,
        long var6,
        float var8,
        float var9,
        float var10,
        Style.Shape var11,
        PoseStack var12,
        SubmitNodeCollector var13
    ) {
        Letters var14 = var2.letters;
        int var15 = var14.count();
        int var16 = WorldLyrics.Shaders.on() ? Fx.mix(var1.rgb, 16777215, 0.1F) : var1.rgb;
        float var17 = -0.3F - layers(var1.style, var11) * 0.5F;
        float var18 = var8 * (1.0F - var9);
        if (var10 > 0.02F) {
            Halo.spot(var12, var13, 0.0F, 0.0F, var17 - 1.2F, var14.width() + 30.0F, 34.0F, Fx.argb(var16, 0.34F * var10 * var18));
        }

        if (var1.glow != null) {
            float[] var19 = new float[var15];
            float[] var20 = new float[var15];
            float[] var21 = new float[var15];

            for (int var22 = 0; var22 < var15; var22++) {
                float var23 = var5 == null ? 1.0F : var5[var22];
                var21[var22] = var4 == null ? 1.0F : var4[var22];
                var19[var22] = var21[var22] * (0.6F + 0.4F * var23);
                var20[var22] = var21[var22]
                    * (
                        var5 == null
                            ? 0.45F
                            : var23 * (0.42F + 0.58F * (float)Math.exp(-Math.max(0.0F, (float)var6 - var2.from[var22] - var2.span[var22]) / 900.0F))
                    );
            }

            Halo.word(var12, var13, var1.glow, var3, var14.x(), var19, 263434, 0.72F * var18, 0.5F, 0.8F, var17 - 0.3F);
            Halo.word(var12, var13, var1.glow, var3, var14.x(), var20, var16, var18, 0.0F, 0.0F, var17);
            if (var9 > 0.01F) {
                Halo.word(var12, var13, var1.glow, var3, var14.x(), var21, Fx.mix(var16, 16777215, 0.45F), var8 * Math.min(1.0F, var9 * 1.6F), 0.0F, 0.0F, 0.1F);
            }
        }
    }

    private static void sparkle(WorldLyrics.Shown var0, long var1, float var3, float var4, float var5, double var6, PoseStack var8, SubmitNodeCollector var9) {
        float[] var10 = new float[88];
        int[] var11 = new int[22];
        int var12 = 0;
        boolean var13 = var3 > 0.0F && var0.style.worldExit == Style.Exit.LIGHT;

        for (int var14 = 0; var14 < 22; var14++) {
            float var15 = var0.specks[var14 * 4 + 3];
            float var16 = noise(var14 * 77L + var0.index);
            float var17 = var0.specks[var14 * 4 + 2];
            float var18 = var13 ? 0.55F + 0.45F * var15 : 1.1F + 1.3F * var15;
            float var19 = var13 ? var3 / var18 : (var17 < 0.0F ? -1.0F : ((float)var1 - var17) / 1000.0F / var18);
            if (!(var19 <= 0.0F) && !(var19 >= 1.0F)) {
                float var20 = var13 ? 20.0F : 13.0F;
                float var21 = (float)Math.sin(var6 * (1.0F + var15) + var14) * 2.0F * var19;
                float var22 = (var13 ? 1.0F - var19 : (float)Math.sin(Math.PI * Math.sqrt(var19)))
                    * (0.6F + 0.4F * (float)Math.sin(var6 * (5.0F + 4.0F * var16) + var14 * 2.3))
                    * (var3 > 0.0F && !var13 ? 1.0F - var3 : 1.0F);
                var10[var12 * 4] = var0.specks[var14 * 4] + var21 + (var16 - 0.5F) * (var13 ? 26 : 8) * var19;
                var10[var12 * 4 + 1] = var0.specks[var14 * 4 + 1] + var5 - (4.0F + var20 * var16) * var19 - 1.0F;
                var10[var12 * 4 + 2] = 1.5F + 7.0F * var15 * var19;
                var10[var12 * 4 + 3] = (2.2F + 3.4F * var16) * (1.0F - 0.4F * var19);
                var11[var12++] = Fx.argb(Fx.mix(var0.rgb, 16777215, 0.55F), var4 * var22);
            }
        }

        Halo.sparks(var8, var9, var10, var11, var12);
    }

    private void paint(
        WorldLyrics.Shown var1,
        Letters var2,
        float[] var3,
        float[] var4,
        float var5,
        PoseStack var6,
        SubmitNodeCollector var7,
        double var8,
        Style.Shape var10,
        boolean var11
    ) {
        Style var12 = var1.style;
        float var13 = -var2.width() / 2.0F;
        Style.Lettering var14 = var12.worldFont;
        float[] var15 = var4 == null ? var3 : (float[])var4.clone();
        if (var4 != null) {
            for (int var16 = 0; var16 < var15.length; var16++) {
                var15[var16] = (0.5F + 0.5F * var4[var16]) * (var3 == null ? 1.0F : var3[var16]);
            }
        }

        boolean var26 = WorldLyrics.Shaders.on();
        int var17 = var26 ? Fx.mix(var1.rgb, 16777215, 0.2F) : var1.rgb;
        if (var12.worldEcho && !var1.title) {
            for (int var18 = 3; var18 > 0; var18--) {
                var6.pushPose();
                var6.translate(0.0F, -var18 * 2.2F, -var18 * 13.0F);
                Fx.draw(
                    Style.Effect.NONE,
                    0.0F,
                    Fx.argb(var17, var5 * 0.42F / var18),
                    var2,
                    var15,
                    10.0F,
                    var8,
                    new WorldLyrics.WorldPen(var6, var7, var13, var14, DisplayMode.NORMAL, 1.0F),
                    false
                );
                var6.popPose();
            }
        }

        if (var12.worldThroughWalls) {
            Fx.draw(
                Style.Effect.NONE,
                0.0F,
                Fx.argb(var17, var5 * 0.3F),
                var2,
                var15,
                10.0F,
                var8,
                new WorldLyrics.WorldPen(var6, var7, var13, var14, DisplayMode.SEE_THROUGH, 1.0F),
                false
            );
        }

        int var27 = layers(var12, var10);
        int var19 = (var27 + 1) / 2;
        if (var19 > 0) {
            for (int var20 = var27; var20 > 0; var20--) {
                var6.pushPose();
                var6.translate(0.0F, 0.0F, -var20 * 0.5F - 0.12F);
                Fx.draw(
                    Style.Effect.NONE,
                    0.0F,
                    Fx.argb(Fx.mix(var17, 658189, (var20 == var27 ? 0.35F : 0.5F + 0.12F * var20 / var27) * (var26 ? 0.55F : 1.0F)), var5),
                    var2,
                    var15,
                    10.0F,
                    var8,
                    new WorldLyrics.WorldPen(var6, var7, var13, var14, DisplayMode.NORMAL, 1.0F),
                    false
                );
                var6.popPose();
            }
        }

        if (var19 > 0 && var15 != null) {
            var15 = (float[])var15.clone();

            for (int var28 = 0; var28 < var15.length; var28++) {
                var15[var28] = 1.0F - (1.0F - var15[var28]) * 0.75F;
            }
        }

        float var29 = var12.worldEffectStrength / 100.0F;
        int var21 = Fx.argb(var17, var5);
        boolean var22 = var1.glow != null && var1.glow.ready();
        if (var12.worldLight && var12.worldEffect == Style.Effect.NONE) {
            var21 = Fx.argb(Fx.mix(var17, 16777215, 0.14F), var5);
            if (var4 != null) {
                float[] var23 = new float[var4.length];
                var15 = new float[var4.length];

                for (int var24 = 0; var24 < var23.length; var24++) {
                    float var25 = var3 == null ? 1.0F : var3[var24];
                    var23[var24] = var25 * (1.0F - var4[var24]) * (var19 > 0 ? 0.85F : 0.66F);
                    var15[var24] = var25 * var4[var24];
                }

                Fx.draw(
                    Style.Effect.NONE,
                    0.0F,
                    Fx.argb(Fx.mix(var17, 16777215, 0.62F), var5),
                    var2,
                    var23,
                    10.0F,
                    var8,
                    new WorldLyrics.WorldPen(var6, var7, var13, var14, DisplayMode.NORMAL, 1.0F),
                    var19 == 0 && !var22
                );
            }
        }

        Fx.draw(
            var12.worldEffect,
            var29,
            var21,
            var2,
            var15,
            10.0F,
            var8,
            new WorldLyrics.WorldPen(var6, var7, var13, var14, DisplayMode.NORMAL, 1.0F),
            var19 == 0 && !var22
        );
        if (var12.boldActive) {
            Fx.draw(
                Style.Effect.NONE,
                0.0F,
                var21,
                var2,
                var15,
                10.0F,
                var8,
                new WorldLyrics.WorldPen(var6, var7, var13 + 0.45F, var14, DisplayMode.NORMAL, 1.0F),
                false
            );
        }

        if (var11) {
            var6.pushPose();
            var6.mulPose(new Matrix4f().rotateY((float) Math.PI));
            var6.translate(0.0F, 0.0F, var19 * 1.0F + 0.3F);
            Fx.draw(
                var12.worldEffect, var29, var21, var2, var15, 10.0F, var8, new WorldLyrics.WorldPen(var6, var7, var13, var14, DisplayMode.NORMAL, 1.0F), false
            );
            var6.popPose();
        }
    }

    private void draw(WorldLyrics.Debris var1, CameraRenderState var2, PoseStack var3, SubmitNodeCollector var4, long var5) {
        float var7 = (float)(var5 - var1.born) / 1.0E9F;
        float var8 = var1.style.worldOpacity / 100.0F * Math.clamp((9.0F - var7) / 1.4F, 0.0F, 1.0F);
        var3.pushPose();
        var3.translate(var1.x - var2.pos.x, var1.y - var2.pos.y, var1.z - var2.pos.z);
        var3.mulPose(new Matrix4f().rotateY((float) Math.PI - (float)Math.toRadians(var1.yaw)).rotateZ(var1.turn));
        var3.scale(var1.scale, -var1.scale, var1.scale);

        for (int var9 = 0; var9 < 2; var9++) {
            if (var9 == 1) {
                var3.mulPose(new Matrix4f().rotateY((float) Math.PI));
            }

            Fx.draw(
                var1.style.worldEffect == Style.Effect.OUTLINE ? Style.Effect.OUTLINE : Style.Effect.NONE,
                0.7F,
                Fx.argb(var1.rgb, var8),
                var1.letter,
                null,
                10.0F,
                0.0,
                new WorldLyrics.WorldPen(var3, var4, -var1.letter.width() / 2.0F, var1.style.worldFont, DisplayMode.NORMAL, 1.0F),
                true
            );
        }

        var3.popPose();
    }

    private static final class Debris {
        Letters letter;
        Style style;
        double x;
        double y;
        double z;
        double vx;
        double vy;
        double vz;
        double ground;
        float yaw;
        float turn;
        float spin;
        float scale;
        int rgb;
        long born;
        boolean lying;
    }

    private static final class Shaders {
        private static final MethodHandle ASK = find();
        private static boolean on;
        private static long next = System.nanoTime();

        private static MethodHandle find() {
            try {
                Class var0 = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                Object var1 = var0.getMethod("getInstance").invoke(null);
                return MethodHandles.publicLookup().unreflect(var0.getMethod("isShaderPackInUse")).bindTo(var1);
            } catch (LinkageError | ReflectiveOperationException var21) {
                return null;
            }
        }

        static boolean on() {
            if (ASK != null && System.nanoTime() - next >= 0L) {
                next = System.nanoTime() + 1000000000L;

                try {
                    on = (boolean)ASK.invoke();
                } catch (Throwable var1) {
                    on = false;
                }

                return on;
            } else {
                return on;
            }
        }
    }

    private static final class Shown {
        boolean panorama;
        PanoramaType type;
        Style style;
        Track track;
        int index;
        boolean title;
        boolean chorus;
        boolean fixed;
        boolean stays;
        List<WorldLyrics.Word> words = List.of();
        Letters next;
        float height;
        float scale;
        float yaw;
        float pitch;
        float wide;
        float tall;
        float beat = 0.05F;
        float typing = 0.045F;
        float ends = -1.0F;
        Words glow;
        Picture cover;
        float[] specks;
        double x;
        double y;
        double z;
        long born;
        long gone;
        int rgb;
    }

    private static final class Word {
        final Letters letters;
        final float[] from;
        final float[] span;
        final float x;
        final float y;
        final float z;
        final float turn;
        final float size;
        final int order;
        final long seed;
        float pushX;
        float pushY;

        Word(Letters var1, float[] var2, float[] var3, float var4, float var5, float var6, float var7, float var8, int var9) {
            this.letters = var1;
            this.from = var2;
            this.span = var3;
            this.x = var4;
            this.y = var5;
            this.z = var6;
            this.turn = var7;
            this.size = var8;
            this.order = var9;
            this.seed = var1.first() * 7919L + var9;
        }

        float dice(int var1) {
            return WorldLyrics.noise(this.seed * 31L + var1) * 2.0F - 1.0F;
        }
    }

    private record WorldPen(PoseStack pose, SubmitNodeCollector out, float left, Style.Lettering font, DisplayMode mode, float size) implements Pen {
        @Override
        public void glyph(String var1, float var2, float var3, float var4, int var5) {
            if (var5 >>> 24 >= 10) {
                FormattedCharSequence var6 = WorldLyrics.SEQUENCES
                    .computeIfAbsent(this.font.name() + var1, var2x -> WorldLyrics.styled(var1, this.font).getVisualOrderText());
                this.pose.pushPose();
                this.pose.translate(this.left + var2, var3 + 3.4F, var4);
                this.out.submitText(this.pose, 0.0F, -7.0F, var6, false, this.mode, 15728880, var5, 0, 0);
                this.pose.popPose();
            }
        }

        @Override
        public void spark(float var1, float var2, float var3, float var4, int var5) {
            if (var5 >>> 24 >= 10 && !(var4 < 0.2F)) {
                FormattedCharSequence var6 = WorldLyrics.SEQUENCES.computeIfAbsent("✦", var0 -> Component.literal(var0).getVisualOrderText());
                this.pose.pushPose();
                this.pose.translate(this.left + var1, var2 + 3.4F, var3);
                this.pose.scale(var4 / 7.0F, var4 / 7.0F, 1.0F);
                this.out.submitText(this.pose, -4.0F, -4.0F, var6, false, this.mode, 15728880, var5, 0, 0);
                this.pose.popPose();
            }
        }
    }
}

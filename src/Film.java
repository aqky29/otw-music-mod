package otw.music;

import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2fStack;
import otw.music.Karaoke.Line;
import otw.music.LyricsView.Block;
import otw.music.LyricsView.Row;
import otw.music.Style.Direction;
import otw.music.Style.Lettering;
import otw.music.Sweep.Word;
import otw.music.Ui.Face;
import otw.music.Ui.Picture;

final class Film {
    private final LyricsHud hud;
    private final Map<Integer, Film.Shot> shots = new HashMap<>();
    private Object lines;
    private int side;
    private int w;
    private int h;
    private float unit;
    private float beat;
    private float loud = 0.02F;
    private Lettering font;
    private boolean caps;
    private static final int VIGNETTE = 128;
    private static Picture vignette;

    Film(LyricsHud var1) {
        this.hud = var1;
    }

    void draw(GuiGraphicsExtractor var1, Track var2, Style var3, float var4, boolean var5, float var6) {
        int var7 = this.hud.director.side();
        if (this.lines != var2.lines
            || this.side != var7
            || this.w != Ui.width
            || this.h != Ui.height
            || this.unit != Ui.scale
            || this.font != var3.lyricsFont
            || this.caps != var3.uppercase) {
            this.shots.clear();
            this.lines = var2.lines;
            this.side = var7;
            this.w = Ui.width;
            this.h = Ui.height;
            this.unit = Ui.scale;
            this.font = var3.lyricsFont;
            this.caps = var3.uppercase;
        }

        long var8 = var2.now(this.hud.offsetMs);
        int var10 = var2.synced && !var2.lines.isEmpty() ? var2.index(var8) : -1;
        Film.Shot var11 = var10 >= 0 && !Track.rest(var2.lines.get(var10)) ? this.shots.computeIfAbsent(var10, var2xx -> this.make(var2, var2xx)) : null;
        this.pulse(var2, var11, var8, var6);
        Ui.fade = Fx.smooth(var4);
        float var12 = var3.vignetteStrength * 0.01F * (var3.musicSync ? 1.0F + 0.14F * this.beat : 1.0F);
        if (var12 > 0.0F) {
            Ui.sprite(var1, vignette(), 128, this.w / 2.0F, this.h / 2.0F, this.w, this.h, 0.0F, Fx.argb(0, Math.min(1.0F, var12)));
        }

        if (var11 != null && (!var3.autoCamera || var3.cameraStyle != Direction.PANORAMA)) {
            Line var13 = var2.lines.get(var10);
            long var14 = var8 - var13.timeMs();
            float var18 = opacity(var2, var10, var8);
            if (var18 > 0.0F) {
                this.words(var1, var11, var3, var14, var18);
            }
        }

        Ui.fade = 1.0F;
    }

    static float opacity(Track song, int index, long time) {
        Line line = song.lines.get(index);
        long end = index + 1 < song.lines.size() ? song.lines.get(index + 1).timeMs() : song.durationMs;
        if (line.endMs() > line.timeMs() && (end <= 0L || end - line.endMs() > 1200L)) {
            end = line.endMs() + 650L;
        }

        return Fx.smooth((float)(time - line.timeMs()) / 300.0F) * (end > 0L ? Fx.smooth((float)(end - time) / 240.0F) : 1.0F);
    }

    private Film.Shot make(Track var1, int var2) {
        int var3 = Math.round(this.w * (this.side == 0 ? 0.78F : 0.46F));
        float var4 = Math.min(this.h * 0.052F / this.unit, 48.0F);
        Face var5 = new Face(this.font.family, Math.max(16.0F, var4));
        String var6 = var1.lines.get(var2).text();
        if (this.caps) {
            var6 = var6.toUpperCase(Locale.ROOT);
        }

        while (var4 > 17.0F && LyricsView.wrap(var6, var5, var3).length > 3) {
            var4 -= 2.0F;
            var5 = new Face(this.font.family, var4);
        }

        return new Film.Shot(var2, LyricsView.block(var1, var2, var5, var3, 0, true, this.caps), var1.chorus(var2));
    }

    private void words(GuiGraphicsExtractor var1, Film.Shot var2, Style var3, long var4, float var6) {
        Block var7 = var2.block;
        float var8 = this.w * (0.5F + this.side * 0.225F);
        float var9 = this.h * (this.side == 0 ? 0.69F : 0.63F);
        float var10 = 1.0F + (var3.musicSync && var3.chorusMoments && var2.chorus ? 0.048F : 0.0F);
        Matrix3x2fStack var11 = var1.pose();
        var11.pushMatrix();
        var11.translate(var8, var9 + (1.0F - var6) * Ui.dp(7.0F));
        var11.scale(var10, var10);
        var11.translate(-var8, -var9);
        float var12 = Ui.fade;
        Ui.fade *= var6;

        for (int var13 = 0; var13 < var7.rows().size(); var13++) {
            Row var14 = var7.rows().get(var13);
            int var15 = Math.round(var8 - var14.letters().width() / 2.0F);
            int var16 = Ui.middle(Math.round(var9 - var7.height() / 2.0F + (var13 + 0.5F) * var7.step()), var7.face());
            Ui.glow(var1, var14.text(), var15, var16 + Ui.dp(2.0F), var7.face(), -536870912);
            if (var7.sweep() != null) {
                var7.sweep().draw(var1, var14.text(), var14.letters().x(), var14.first(), var15, var16, var7.face(), 16777215, 1.0F, 0.46F, (float)var4, true);
            } else {
                Ui.text(var1, var14.text(), var15, var16, var7.face(), -1);
            }

            if (var6 < 0.95F) {
                Ui.glow(var1, var14.text(), var15, var16, var7.face(), Fx.argb(16777215, (1.0F - var6) * 0.65F));
            }
        }

        Ui.fade = var12;
        var11.popMatrix();
    }

    private void pulse(Track var1, Film.Shot var2, long var3, float var5) {
        float var6 = var1.clock.level();
        float var7 = 0.0F;
        if (var6 >= 0.0F) {
            this.loud = Math.max(0.012F, Math.max(var6, this.loud * (1.0F - var5 * 0.12F)));
            var7 = Math.clamp((var6 / this.loud - 0.25F) / 0.75F, 0.0F, 1.0F);
        } else if (var2 != null && var2.block.sweep() != null) {
            float var8 = (float)(var3 - var1.lines.get(var2.index).timeMs());

            for (Word var10 : var2.block.sweep().words) {
                if (var8 >= var10.start()) {
                    var7 = 0.8F * (float)Math.exp((var10.start() - var8) / 300.0F);
                }
            }
        }

        this.beat = this.beat + (var7 - this.beat) * (1.0F - (float)Math.exp(-var5 * (var7 > this.beat ? 22.0F : 3.2F)));
    }

    private static Picture vignette() {
        if (vignette == null) {
            BufferedImage var0 = new BufferedImage(128, 128, 2);

            for (int var1 = 0; var1 < 128; var1++) {
                for (int var2 = 0; var2 < 128; var2++) {
                    double var3 = Math.hypot((var2 - 63.5) / 64.0, (var1 - 63.5) / 64.0);
                    var0.setRGB(var2, var1, Math.round(200.0F * Fx.smooth((float)(var3 - 0.45) / 0.95F)) << 24 | 16777215);
                }
            }

            vignette = new Picture("ui/vignette").fill(var0, true);
        }

        return vignette;
    }

    private record Shot(int index, Block block, boolean chorus) {
    }
}

package otw.music;

import com.mojang.blaze3d.vertex.PoseStack;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import org.slf4j.LoggerFactory;
import otw.music.Fx.Letters;
import otw.music.Ui.Picture;

final class PanoramaType {
    private static final float PAD = 2.5F;
    private static final float HALF_HEIGHT = 8.0F;
    private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);
    private static int slot;
    private final Picture atlas;
    private final CompletableFuture<List<PanoramaType.Glyphs>> baked;
    private final float whiteU;

    static PanoramaType prepare(List<Letters> words, Style.Lettering font) {
        if (font != Style.Lettering.DEFAULT && !words.isEmpty()) {
            float width = 3.0F;
            Font face = Ui.lyricFont(font.family);

            for (Letters word : words) {
                if (word.width() <= 0.0F || face.canDisplayUpTo(word.all()) >= 0) {
                    return null;
                }

                width += word.width() + 5.0F;
            }

            if (width > 900.0F) {
                return null;
            } else {
                float em = font == Style.Lettering.HAND ? 12.0F : (font == Style.Lettering.ITALIC ? 11.6F : 10.0F);
                return new PanoramaType(words, face.deriveFont(em).deriveFont(Map.of(TextAttribute.KERNING, TextAttribute.KERNING_ON)), width);
            }
        } else {
            return null;
        }
    }

    private PanoramaType(List<Letters> words, Font font, float width) {
        this.atlas = new Picture("panorama/line_" + (slot++ & 3));
        this.whiteU = 0.5F / width;
        this.baked = CompletableFuture.<List<PanoramaType.Glyphs>>supplyAsync(() -> this.bake(words, font, width)).exceptionally(error -> {
            LoggerFactory.getLogger("OTW Music").warn("Menggunakan font 3D bawaan untuk baris ini", error);
            return null;
        });
    }

    private List<PanoramaType.Glyphs> bake(List<Letters> words, Font font, float width) {
        double resolution = Math.min(18.0, 4096.0 / width);
        int w = (int)Math.ceil(width * resolution);
        int h = (int)Math.ceil(16.0 * resolution);
        BufferedImage image = new BufferedImage(w, h, 2);
        Graphics2D g = image.createGraphics();
        List<PanoramaType.Glyphs> glyphs = new ArrayList<>();

        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.scale(w / width, h / 16.0F);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 1, 16);
            float x = 3.0F;

            for (Letters letters : words) {
                TextLayout layout = new TextLayout(letters.all(), font, METRICS);
                float span = letters.width() + 5.0F;
                AffineTransform fit = AffineTransform.getTranslateInstance(-letters.width() / 2.0F, 3.4);
                fit.scale(letters.width() / Math.max(0.01F, layout.getAdvance()), 1.0);
                Shape outline = layout.getOutline(fit);
                Rectangle2D box = outline.getBounds2D();
                if (box.getMinX() < -span / 2.0F + 0.15 || box.getMaxX() > span / 2.0F - 0.15 || box.getMinY() < -7.85 || box.getMaxY() > 7.85) {
                    return null;
                }

                glyphs.add(new PanoramaType.Glyphs(x / width, (x + span) / width, edges(outline)));
                AffineTransform origin = g.getTransform();
                g.translate((double)(x + span / 2.0F), 8.0);
                g.setStroke(new BasicStroke(0.22F, 1, 1));
                g.setColor(new Color(1999651163, true));
                g.draw(outline);
                g.setPaint(new GradientPaint(0.0F, -1.5F, Color.WHITE, 0.0F, 5.0F, new Color(14411509)));
                g.fill(outline);
                g.setTransform(origin);
                x += span;
            }
        } finally {
            g.dispose();
        }

        this.atlas.fill(image, true);
        return glyphs;
    }

    private static List<PanoramaType.Edge> edges(Shape outline) {
        List<PanoramaType.Edge> sides = new ArrayList<>();
        float[] point = new float[6];
        float x = 0.0F;
        float y = 0.0F;
        float startX = 0.0F;
        float startY = 0.0F;

        for (PathIterator it = outline.getPathIterator(null, 0.035); !it.isDone(); it.next()) {
            int op = it.currentSegment(point);
            if (op == 0) {
                startX = x = point[0];
                startY = y = point[1];
            } else {
                float nx = op == 4 ? startX : point[0];
                float ny = op == 4 ? startY : point[1];
                float dx = nx - x;
                float dy = ny - y;
                double length = Math.hypot(dx, dy);
                if (length > 0.001) {
                    float light = (float)Math.clamp(0.48 + (0.38 * dx - 0.23 * dy) / length, 0.0, 1.0);
                    sides.add(new PanoramaType.Edge(x, y, nx, ny, light));
                }

                x = nx;
                y = ny;
            }
        }

        return sides;
    }

    void drop() {
        this.atlas.drop();
    }

    boolean ready() {
        return this.atlas.ready() && this.baked.getNow(null) != null;
    }

    void draw(PoseStack pose, SubmitNodeCollector out, int index, Letters letters, float[] progress, int accent, float alpha, float pulse) {
        PanoramaType.Glyphs word = this.baked.join().get(index);
        float span = letters.width() + 5.0F;
        int edge = Fx.mix(1581112, accent, 0.24F);
        int rim = Fx.mix(7964062, accent, 0.38F);
        int lit = Fx.mix(16777215, accent, 0.18F + pulse * 0.51F);
        int unlit = Fx.mix(13293031, accent, 0.18F);
        out.submitCustomGeometry(
            pose,
            RenderTypes.text(this.atlas.id()),
            (matrix, vertices) -> {
                for (PanoramaType.Edge wall : word.edges) {
                    int tint = Fx.mix(edge, rim, wall.light);
                    int front = Fx.argb(tint, alpha);
                    int back = Fx.argb(Fx.mix(tint, 1055537, 0.48F), alpha);
                    Halo.corner(matrix, vertices, wall.x, wall.y, -0.025F, this.whiteU, 0.5F, front);
                    Halo.corner(matrix, vertices, wall.x1, wall.y1, -0.025F, this.whiteU, 0.5F, front);
                    Halo.corner(matrix, vertices, wall.x1, wall.y1, -2.25F, this.whiteU, 0.5F, back);
                    Halo.corner(matrix, vertices, wall.x, wall.y, -2.25F, this.whiteU, 0.5F, back);
                }

                float left = 0.0F;
                int count = progress == null ? 1 : progress.length;

                for (int i = 0; i < count; i++) {
                    float right = i == count - 1 ? 1.0F : (letters.x()[i + 1] + 2.5F) / span;
                    float a = progress == null ? 1.0F : progress[i];
                    float b = i + 1 < count ? progress[i + 1] : a;
                    Halo.quad(
                        matrix,
                        vertices,
                        (left - 0.5F) * span,
                        -8.0F,
                        (right - 0.5F) * span,
                        8.0F,
                        0.0F,
                        word.left + left * (word.right - word.left),
                        word.left + right * (word.right - word.left),
                        Fx.argb(Fx.mix(unlit, lit, a), alpha),
                        Fx.argb(Fx.mix(unlit, lit, b), alpha)
                    );
                    left = right;
                }
            }
        );
    }

    private record Edge(float x, float y, float x1, float y1, float light) {
    }

    private record Glyphs(float left, float right, List<PanoramaType.Edge> edges) {
    }
}

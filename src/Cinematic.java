package otw.music;

import java.lang.reflect.Method;
import java.util.Arrays;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.ClipContext.Block;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult.Type;
import otw.music.CameraPlan.Frame;
import otw.music.CameraPlan.Lens;
import otw.music.CameraPlan.Part;
import otw.music.CameraPlan.Rail;
import otw.music.CameraTiming.Cue;

public final class Cinematic {
    private static Cinematic active;
    private static final Method REPLAY = replayMethod();
    private LocalPlayer owner;
    private Style style;
    private Track song;
    private Vec3 pivot;
    private double heading;
    private float pitch;
    private Rail rail;
    private Rail best;
    private int scanned;
    private int sequence;
    private long begin;
    private long nextScan;
    private long lastMs;
    private long offset;
    private final Rail[] history = new Rail[3];
    private Lens lens;
    private Cue cue;
    private CameraTiming motion;
    private Object lyrics;
    private double bestScore;
    private Part part;
    private boolean planning;
    private Vec3 previous;
    private int lyricSide;
    private Panorama panorama;

    private static Method replayMethod() {
        try {
            return Class.forName("com.moulberry.flashback.Flashback", false, Cinematic.class.getClassLoader()).getMethod("isInReplay");
        } catch (LinkageError | ReflectiveOperationException var1) {
            return null;
        }
    }

    private static boolean replay() {
        if (REPLAY == null) {
            return false;
        } else {
            try {
                return Boolean.TRUE.equals(REPLAY.invoke(null));
            } catch (LinkageError | ReflectiveOperationException var1) {
                return true;
            }
        }
    }

    private boolean moving() {
        return this.style.autoCamera && this.style.cameraStyle != Style.Direction.STATIC;
    }

    static boolean input(LocalPlayer var0) {
        return var0.hurtTime > 0 || var0.isSwinging() || var0.isUsingItem() || !Input.EMPTY.equals(var0.input.keyPresses);
    }

    static boolean eligible(Minecraft var0) {
        LocalPlayer var1 = var0.player;
        return var1 != null
            && var0.level != null
            && var0.gui.screen() == null
            && var0.gui.overlay() == null
            && !var0.isPaused()
            && var1.isAlive()
            && !var1.isSleeping()
            && !var1.isPassenger()
            && !var1.isSpectator()
            && var0.getCameraEntity() == var1
            && !input(var1)
            && !replay();
    }

    void stop() {
        if (active == this) {
            active = null;
        }

        this.rail = this.best = null;
        this.previous = this.pivot = null;
        this.owner = null;
        this.song = null;
        this.lyricSide = this.sequence = 0;
        this.planning = false;
        this.nextScan = 0L;
        Arrays.fill(this.history, null);
        this.cue = null;
        this.motion = null;
        this.lyrics = null;
        this.lens = null;
        this.panorama = null;
    }

    int side() {
        return this.lyricSide;
    }

    String shot() {
        if (this.panorama != null) {
            return this.panorama.shot();
        } else {
            return this.rail == null ? "STATIC" : this.rail.move().name();
        }
    }

    Panorama panorama() {
        return this.panorama;
    }

    void tick(Minecraft var1, Track var2, Style var3, long var4) {
        long var6 = var2.elapsed();
        long var8 = var3.musicSync ? var2.now(var4) : var6;
        double var10 = (double)var1.getWindow().getWidth() / Math.max(1, var1.getWindow().getHeight());
        boolean wide = var3.autoCamera && var3.cameraStyle == Style.Direction.PANORAMA;
        if (this.owner != var1.player
            || this.panorama != null != wide
            || this.song != var2
            || Math.abs(var8 - this.lastMs) > 2500L
            || this.lyrics != var2.lines
            || this.lens != null && Math.abs(this.lens.aspect() - var10) > 0.03) {
            this.stop();
        }

        this.lastMs = var8;
        this.offset = var4;
        if (this.owner == null) {
            this.owner = var1.player;
            this.song = var2;
            this.lyrics = var2.lines;
            this.pivot = this.owner.position().add(0.0, this.owner.getBbHeight() * 0.59, 0.0);
            this.heading = Math.toRadians(this.owner.getYRot());
            this.pitch = this.owner.getXRot();
            this.lens = new Lens(var1.gameRenderer.mainCamera().getFov(), var10, this.owner.getBbHeight(), var3.adaptiveText);
            this.nextScan = var8;
        }

        this.style = var3;
        active = this;
        if (wide) {
            if (this.panorama == null) {
                this.panorama = new Panorama(this.pivot, this.heading, this.lens);
            }

            this.panorama.tick(var1, var2, var3, var8, var6);
        } else {
            if (!this.moving()) {
                this.rail = null;
                this.lyricSide = 0;
            } else {
                if (!this.planning && var8 >= this.nextScan) {
                    this.planning = true;
                    this.part = this.style.musicSync ? CameraPlan.section(var2, this.cue == null ? var8 : this.cue.at()) : Part.VERSE;
                    this.scanned = 0;
                    this.bestScore = -Double.MAX_VALUE;
                    this.best = null;
                }

                if (this.planning) {
                    for (int var12 = 0; var12 < 4 && this.scanned < 48; var12++) {
                        Rail var13 = CameraPlan.candidate(this.scanned++, this.sequence, this.heading, this.part, this.style, this.lens);
                        Vec3 var14 = var13.at(0.5);
                        if (this.clear(var1, var14)) {
                            Vec3 var15 = this.pivot.add(var14);
                            double var16 = var1.level.getMaxLocalRawBrightness(BlockPos.containing(var15)) / 15.0;
                            double var18 = CameraPlan.score(
                                var13, this.part, this.heading, this.history, this.scenery(var1, var14), var16, this.lens, this.sequence
                            );
                            if (var18 > this.bestScore && var13.safe(var2x -> this.clear(var1, var2x))) {
                                this.bestScore = var18;
                                this.best = var13;
                            }
                        }
                    }

                    if (this.scanned >= 48 && (this.rail == null || this.cue.ready(var8, var6, var2.clock.pulse()))) {
                        if (this.rail != null && this.cue.phrase() && var8 - this.cue.at() > 150L) {
                            this.best = null;
                        }

                        this.planning = false;
                        if (this.best != null && this.clear(var1, this.best.at(0.0))) {
                            if (this.rail == null
                                || Math.cos(this.rail.angle() - this.best.angle()) < 0.95
                                || Math.abs(this.rail.radius() - this.best.radius()) > 0.35) {
                                this.rail = this.best;
                                System.arraycopy(this.history, 0, this.history, 1, this.history.length - 1);
                                this.history[0] = this.rail;
                                this.previous = null;
                                this.begin = var8;
                            }

                            this.schedule(var2, var8, var6);
                            this.sequence++;
                        } else if (this.rail == null) {
                            this.nextScan = var8 + 1500L;
                        } else {
                            this.schedule(var2, var8, var6);
                        }
                    }
                }
            }
        }
    }

    private void schedule(Track var1, long var2, long var4) {
        long var6 = CameraPlan.seconds(this.style, this.part, this.sequence) * 1000L;
        this.cue = CameraTiming.next(var1, var2, var4, var6, this.style.musicSync);
        if (this.begin == var2) {
            this.motion = new CameraTiming(var1, var2, this.cue.open(), this.style.musicSync);
        }

        this.nextScan = this.cue.open() - 1000L;
    }

    private double scenery(Minecraft var1, Vec3 var2) {
        Vec3 var3 = new Vec3(-var2.x, 0.0, -var2.z).normalize();
        Vec3 var4 = new Vec3(var3.z, 0.0, -var3.x);
        double var5 = 0.0;

        for (int var7 = -1; var7 <= 1; var7++) {
            Vec3 var8 = var3.add(var4.scale(var7 * 0.62)).add(0.0, var7 == 0 ? 0.22 : 0.045, 0.0).normalize();
            var5 += this.ray(var1, this.pivot, this.pivot.add(var8.scale(14.0))).getLocation().distanceTo(this.pivot) / 14.0;
        }

        return var5 / 3.0;
    }

    private HitResult ray(Minecraft var1, Vec3 var2, Vec3 var3) {
        return var1.level.clip(new ClipContext(var2, var3, Block.COLLIDER, Fluid.ANY, this.owner));
    }

    private boolean clear(Minecraft var1, Vec3 var2) {
        Vec3 var3 = this.pivot.add(var2);
        BlockPos var4 = BlockPos.containing(var3);
        if (var1.level.hasChunkAt(var4) && var1.level.getWorldBorder().isWithinBounds(var4)) {
            double var5 = 0.3;
            AABB var7 = new AABB(var3, var3).inflate(var5);
            if (this.owner.getBoundingBox().inflate(0.18).intersects(var7)) {
                return false;
            } else {
                for (BlockPos var12 : BlockPos.betweenClosed(var7)) {
                    if (!var1.level.hasChunkAt(var12)) {
                        return false;
                    }

                    BlockState var13 = var1.level.getBlockState(var12);
                    if (!var13.getFluidState().isEmpty() || !var13.getCollisionShape(var1.level, var12).isEmpty()) {
                        return false;
                    }
                }

                if (this.ray(var1, this.pivot, var3).getType() == Type.MISS && this.ray(var1, this.owner.getEyePosition(), var3).getType() == Type.MISS) {
                    for (AbstractClientPlayer var9 : var1.level.players()) {
                        if (var9 != this.owner && !var9.isSpectator()) {
                            AABB var10 = var9.getBoundingBox().inflate(0.15);
                            if (var10.intersects(var7) || var10.clip(var3, this.owner.getEyePosition()).isPresent() || var10.clip(var3, this.pivot).isPresent()
                                )
                             {
                                return false;
                            }
                        }
                    }

                    return true;
                } else {
                    return false;
                }
            }
        } else {
            return false;
        }
    }

    private boolean owns(Camera var1) {
        Minecraft var2 = Minecraft.getInstance();
        return this.owner != null
            && var2.player == this.owner
            && var2.getCameraEntity() == this.owner
            && var1 == var2.gameRenderer.mainCamera()
            && var1.entity() == this.owner
            && var2.level != null
            && var2.gui.screen() == null
            && var2.gui.overlay() == null
            && !input(this.owner)
            && this.owner.isAlive()
            && this.owner.getXRot() == this.pitch
            && Math.abs(Math.toRadians(this.owner.getYRot()) - this.heading) < 1.0E-5
            && this.owner.position().add(0.0, this.owner.getBbHeight() * 0.59, 0.0).distanceToSqr(this.pivot) < 1.0E-4;
    }

    public static float fov(Camera var0, float var1) {
        Cinematic var2 = active;
        if (var2 == null || !var2.moving() || !var2.owns(var0)) {
            return var1;
        } else if (var2.panorama != null) {
            return var2.panorama.fov(var1);
        } else {
            return var2.rail != null ? (float)var2.lens.degrees(var2.rail.portrait()) : var1;
        }
    }

    public static Cinematic.Pose view(Camera var0) {
        Cinematic var1 = active;
        if (var1 == null || !var1.moving() || !var1.owns(var0)) {
            return null;
        } else if (var1.panorama != null) {
            return var1.panorama.frame(Minecraft.getInstance());
        } else {
            return var1.rail == null ? null : var1.frame(Minecraft.getInstance());
        }
    }

    private Cinematic.Pose frame(Minecraft var1) {
        long var2 = this.style.musicSync ? this.song.now(this.offset) : this.song.elapsed();
        Frame var4 = this.lens.frame(this.rail, this.motion.progress(var2));
        Vec3 var5 = var4.offset();
        if (this.clear(var1, var5) && (this.previous == null || this.segment(var1, this.previous, var5))) {
            this.previous = var5;
            this.lyricSide = this.lens.split() ? this.rail.side() : 0;
            return new Cinematic.Pose(this.pivot.add(var5), (float)Math.toDegrees(var4.yaw()), (float)Math.toDegrees(var4.pitch()));
        } else {
            this.rail = null;
            this.previous = null;
            this.lyricSide = 0;
            this.planning = false;
            this.cue = null;
            this.nextScan = var2;
            return null;
        }
    }

    private boolean segment(Minecraft var1, Vec3 var2, Vec3 var3) {
        int var4 = (int)Math.ceil(var2.distanceTo(var3) / 0.24);

        for (int var5 = 1; var5 < var4; var5++) {
            if (!this.clear(var1, var2.lerp(var3, (double)var5 / var4))) {
                return false;
            }
        }

        return true;
    }

    public record Pose(Vec3 position, float yaw, float pitch) {
    }
}

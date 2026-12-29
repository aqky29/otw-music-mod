package otw.music;

import java.util.SplittableRandom;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import otw.music.CameraPlan.Lens;
import otw.music.CameraPlan.Part;
import otw.music.CameraTiming.Cue;

final class Panorama {
    private static final int BEARINGS = 12;
    private final SplittableRandom random = new SplittableRandom();
    private final Vec3 pivot;
    private final double heading;
    private final Lens lens;
    private final Panorama.Flight[] recent = new Panorama.Flight[3];
    private final long started = System.nanoTime();
    private Panorama.Flight current;
    private Panorama.Flight best;
    private Cue cue;
    private Cinematic.Pose previous;
    private long startNanos;
    private long durationNanos;
    private long nextScan;
    private int scanned;
    private int sequence;
    private double bestScore;
    private double direction;
    private double preferredRange;
    private Panorama.Motion motion;
    private Part section;
    private float degrees;

    Panorama(Vec3 pivot, double heading, Lens lens) {
        this.pivot = pivot;
        this.heading = heading;
        this.lens = lens;
    }

    String shot() {
        return this.current == null ? "STATIC" : this.current.motion.move.name();
    }

    Panorama.Flight flight() {
        return this.previous == null ? null : this.current;
    }

    float fov(float normal) {
        return this.current == null ? normal : this.degrees;
    }

    static double reach(int chunks) {
        return Math.clamp(chunks * 10.0, 0.0, 112.0);
    }

    static Panorama.Move choose(SplittableRandom random, Part section, Panorama.Flight[] recent) {
        if (recent[0] == null) {
            return Panorama.Move.PULLBACK;
        } else {
            Panorama.Move chosen = null;
            double high = -1.0;

            for (Panorama.Move m : Panorama.Move.values()) {
                boolean used = false;

                for (Panorama.Flight shot : recent) {
                    if (shot != null && shot.motion.move == m) {
                        used = true;
                    }
                }

                if (!used) {
                    boolean var10000 = switch (section) {
                        case BUILD, CHORUS -> {
                            if (m != Panorama.Move.CRANE && m != Panorama.Move.DIVE && m != Panorama.Move.SWEEP) {
                                yield false;
                            }

                            yield true;
                        }
                        case INTRO, BREAK, END -> {
                            if (m != Panorama.Move.GLIDE && m != Panorama.Move.PULLBACK && m != Panorama.Move.REVEAL) {
                                yield false;
                            }

                            yield true;
                        }
                        default -> m == Panorama.Move.HIGH_ARC || m == Panorama.Move.PUSH;
                    };

                    boolean matches = var10000;
                    double score = random.nextDouble() + (matches ? 0.25 : 0.0);
                    if (score > high) {
                        high = score;
                        chosen = m;
                    }
                }
            }

            return chosen;
        }
    }

    static boolean segment(Vec3 start, Vec3 end, Predicate<Vec3> open) {
        int steps = Math.max(1, (int)Math.ceil(start.distanceTo(end) / 0.4));

        for (int i = 1; i <= steps; i++) {
            if (!open.test(start.lerp(end, (double)i / steps))) {
                return false;
            }
        }

        return true;
    }

    void tick(Minecraft mc, Track song, Style style, long time, long elapsed) {
        if (!mc.level.dimensionType().hasCeiling() && time >= this.nextScan) {
            if (this.motion == null) {
                this.section = style.musicSync ? CameraPlan.section(song, this.cue == null ? time : this.cue.at()) : Part.VERSE;
                Panorama.Move move = choose(this.random, this.section, this.recent);
                this.direction = this.heading + Math.PI + this.random.nextDouble(-0.22, 0.22);
                this.preferredRange = this.sequence == 0 ? 1.0 : this.random.nextDouble(0.65, 1.0);
                double fov = Math.clamp(this.lens.degrees(false) * 0.82 + this.random.nextDouble(-6.0, 5.0), 46.0, 66.0);
                this.motion = new Panorama.Motion(
                    move,
                    style.cameraSpeed.factor,
                    this.random.nextBoolean() ? 1 : -1,
                    this.random.nextDouble(-0.12, 0.12),
                    fov,
                    this.lens.aspect(),
                    this.lens.adaptive()
                );
                this.scanned = 0;
                this.best = null;
                this.bestScore = -Double.MAX_VALUE;
            }

            double maxRadius = reach(mc.options.getEffectiveRenderDistance());

            for (int count = 0; count < 3 && this.scanned < 36; this.scanned++) {
                double range = 1.0 - 0.24 * (this.scanned / 12);
                double radius = maxRadius * range;
                if (!(radius < 16.0)) {
                    double angle = this.direction + this.scanned % 12 * Math.PI * 2.0 / 12.0;
                    Panorama.Flight candidate = this.plan(mc, radius, angle);
                    if (candidate != null) {
                        double score = this.score(mc, candidate, radius) - 1.35 * Math.abs(range - this.preferredRange);
                        if (score > this.bestScore && candidate.safe(point -> this.clearCamera(mc, point))) {
                            this.bestScore = score;
                            this.best = candidate;
                        }
                    }
                }

                count++;
            }

            if (this.scanned >= 36 && (this.current == null || this.cue.ready(time, elapsed, song.clock.pulse()))) {
                this.motion = null;
                if (this.best != null && this.clearCamera(mc, this.best.pose(0.0).position())) {
                    this.current = this.best;
                    System.arraycopy(this.recent, 0, this.recent, 1, this.recent.length - 1);
                    this.recent[0] = this.current;
                    this.previous = null;
                    this.degrees = this.current.motion.degrees(0.0);
                    long span = CameraPlan.seconds(style, this.section, this.sequence++) * 1000L;
                    this.cue = CameraTiming.next(song, time, elapsed, span, style.musicSync);
                    this.nextScan = this.cue.open() - 1200L;
                    this.startNanos = System.nanoTime();
                    this.durationNanos = Math.max(1000L, this.cue.at() - time) * 1000000L;
                } else {
                    this.nextScan = time + 550L;
                }
            }
        }
    }

    Cinematic.Pose frame(Minecraft mc) {
        if (this.current == null) {
            return null;
        } else {
            double t = Math.clamp((double)(System.nanoTime() - this.startNanos) / this.durationNanos, 0.0, 1.0);
            Cinematic.Pose pose = this.current.pose(t);
            BlockPos center = BlockPos.containing(this.current.center);
            if (loaded(mc, center.getX() >> 4, center.getZ() >> 4) == null
                || (
                    this.previous == null
                        ? !this.clearCamera(mc, pose.position())
                        : !segment(this.previous.position(), pose.position(), p -> this.clearCamera(mc, p))
                )) {
                this.nextScan = Long.MIN_VALUE;
                this.cue = new Cue(0L, 0L, false);
                if (this.previous != null && this.clearCamera(mc, this.previous.position())) {
                    return this.previous;
                } else {
                    this.current = null;
                    this.previous = null;
                    return null;
                }
            } else {
                this.previous = pose;
                this.degrees = this.current.motion.degrees(t);
                return pose;
            }
        }
    }

    private Panorama.Flight plan(Minecraft mc, double radius, double angle) {
        double depth = Math.min(60.0, radius * 0.64);
        Vec3 target = this.pivot.add(-Math.sin(angle) * (radius - depth), 0.0, Math.cos(angle) * (radius - depth));
        int ground = surface(mc, target);
        if (ground == Integer.MIN_VALUE) {
            return null;
        } else {
            Panorama.Flight path = new Panorama.Flight(target, angle, depth, this.motion);

            for (int i = 0; i <= 4; i++) {
                Vec3 camera = path.pose(i / 4.0).position();
                int below = surface(mc, camera);
                int between = surface(mc, camera.lerp(target, 0.5));
                if (below == Integer.MIN_VALUE || between == Integer.MIN_VALUE) {
                    return null;
                }

                ground = Math.max(ground, Math.max(below, between));
                double dx = (i - 2) * depth * 0.19;
                ground = Math.max(ground, surface(mc, target.add(Math.cos(angle) * dx, 0.0, Math.sin(angle) * dx)));
            }

            double y = ground + Math.max(5.0, depth * 0.24);
            return new Panorama.Flight(new Vec3(target.x, y, target.z), angle, depth, this.motion);
        }
    }

    private double score(Minecraft mc, Panorama.Flight flight, double radius) {
        double angle = flight.angle;
        double value = 0.0;
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;

        for (int row = 0; row < 3; row++) {
            double along = -row * 0.33 * radius;

            for (int column = -2; column <= 2; column++) {
                double across = column * 0.32 * radius;
                int surface = surface(
                    mc, this.pivot.add(Math.cos(angle) * across - Math.sin(angle) * along, 0.0, Math.sin(angle) * across + Math.cos(angle) * along)
                );
                if (surface != Integer.MIN_VALUE) {
                    low = Math.min(low, surface);
                    high = Math.max(high, surface);
                    value += 0.085;
                }
            }
        }

        if (high >= low) {
            value += Math.min(0.45, (high - low) / 65.0);
        }

        for (int i = 0; i < this.recent.length; i++) {
            if (this.recent[i] != null) {
                value -= Math.max(0.0, Math.cos(angle - this.recent[i].angle) + 0.15) * 1.7 / (i + 1);
            }
        }

        return value;
    }

    private boolean clearCamera(Minecraft mc, Vec3 point) {
        return point.subtract(this.pivot).horizontalDistance() <= reach(mc.options.getEffectiveRenderDistance()) + 0.01
            && clear(mc, new AABB(point, point).inflate(0.48));
    }

    private static LevelChunk loaded(Minecraft mc, int x, int z) {
        return mc.level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
    }

    private static int surface(Minecraft mc, Vec3 at) {
        BlockPos pos = BlockPos.containing(at);
        LevelChunk chunk = loaded(mc, pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null && mc.level.getWorldBorder().isWithinBounds(pos)) {
            int y = chunk.getHeight(Types.WORLD_SURFACE, pos.getX(), pos.getZ());
            long fadeMs = Math.round((Double)mc.options.chunkSectionFadeInTime().get() * 1000.0);
            return y >= mc.level.getMinY() && mc.levelRenderer.isSectionCompiledAndVisible(pos.atY(y), fadeMs) ? y + 1 : Integer.MIN_VALUE;
        } else {
            return Integer.MIN_VALUE;
        }
    }

    static boolean clear(Minecraft mc, AABB box) {
        if (!(box.maxY > mc.level.getMaxY() + 1) && !(box.minY < mc.level.getMinY()) && mc.level.getWorldBorder().isWithinBounds(box)) {
            int x0 = (int)Math.floor(box.minX);
            int x1 = (int)Math.floor(box.maxX);
            int z0 = (int)Math.floor(box.minZ);
            int z1 = (int)Math.floor(box.maxZ);

            for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
                for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                    LevelChunk chunk = loaded(mc, cx, cz);
                    if (chunk == null) {
                        return false;
                    }

                    int lastX = Math.min(x1, cx * 16 + 15);
                    int lastZ = Math.min(z1, cz * 16 + 15);

                    for (int x = Math.max(x0, cx * 16); x <= lastX; x++) {
                        for (int z = Math.max(z0, cz * 16); z <= lastZ; z++) {
                            if (chunk.getHeight(Types.WORLD_SURFACE, x, z) + 1 > box.minY) {
                                return false;
                            }
                        }
                    }
                }
            }

            return true;
        } else {
            return false;
        }
    }

    private static double fit(float halfWidth, float height, double halfY, double aspect) {
        return Math.min(halfY * Math.min(2.0, aspect) * 0.56 / halfWidth, halfY * 0.68 / height);
    }

    Panorama.Placement place(Minecraft mc, CameraRenderState camera, float halfWidth, float height, boolean stayClose) {
        Panorama.Flight flight = this.flight();
        if (flight != null && !stayClose) {
            for (int i = 0; i < 3; i++) {
                Panorama.Placement option = flight.place(halfWidth, height, i);
                if (option.visible(mc, camera.pos)) {
                    return option;
                }
            }
        } else if (flight == null && System.nanoTime() - this.started < 750000000L) {
            return null;
        }

        double yaw = Math.toRadians(camera.yRot);
        double pitch = Math.toRadians(camera.xRot);
        Vec3 look = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        double tangent = Math.tan(Math.toRadians(this.fov((float)this.lens.degrees(false))) * 0.5);

        for (double distance = 5.0; distance > 0.22; distance *= 0.55) {
            Panorama.Placement option = Panorama.Placement.at(
                camera.pos.add(look.scale(distance)),
                camera.yRot,
                camera.xRot,
                fit(halfWidth, height, distance * tangent, this.lens.aspect()),
                halfWidth,
                height,
                true
            );
            if (option.visible(mc, camera.pos)) {
                return option;
            }
        }

        return null;
    }

    record Flight(Vec3 center, double angle, double depth, Panorama.Motion motion) {
        Cinematic.Pose pose(double t) {
            double u = this.motion.phase(t);
            Panorama.Move m = this.motion.move;
            double curve = Math.sin(Math.PI * u);
            double turn = this.motion.side * m.arc * (0.32 + 0.52 * this.motion.speed) * (u - 0.5 + this.motion.bend * curve);
            double bearing = this.angle + turn;
            double distance = this.depth * this.motion.distance(u);
            double elevation = m.low + (m.high - m.low) * u + m.bow * curve;
            double height = distance * Math.tan(Math.toRadians(elevation));
            Vec3 camera = this.center.add(-Math.sin(bearing) * distance, height, Math.cos(bearing) * distance);
            double offset = this.motion.adaptive ? this.motion.side * (0.12 - 0.19 * u) * Math.min(1.0, this.motion.aspect) : 0.0;
            double tilt = (this.motion.adaptive ? 1.4 : 0.0) + 1.7 * Math.sin(Math.PI * (u - 0.25));
            return new Cinematic.Pose(camera, (float)Math.toDegrees(bearing + Math.PI + offset), (float)(elevation + tilt));
        }

        boolean safe(Predicate<Vec3> open) {
            Vec3 last = this.pose(0.0).position();
            if (!open.test(last)) {
                return false;
            } else {
                for (int i = 1; i <= 16; i++) {
                    Vec3 next = this.pose(i / 16.0).position();
                    if (!Panorama.segment(last, next, open)) {
                        return false;
                    }

                    last = next;
                }

                return true;
            }
        }

        Panorama.Placement place(float halfWidth, float height, int attempt) {
            double nearest = this.depth * Math.min(this.motion.distance(0.0), this.motion.distance(1.0));
            double halfY = nearest * Math.tan(Math.toRadians(this.motion.fov - 2.0) / 2.0);
            double scale = Panorama.fit(halfWidth, height, halfY, this.motion.aspect);
            double yaw = Math.toDegrees(this.angle) + 180.0 + 7 * this.motion.side;
            double pitch = (this.motion.move.low + this.motion.move.high) * 0.18;
            Vec3 point = this.center;
            if (attempt > 0) {
                double lift = attempt == 1 ? 0.3 : 0.41;
                point = point.add(0.0, lift * halfY, 0.0);
                scale *= attempt == 1 ? 0.91 : 0.66;
            }

            return Panorama.Placement.at(point, yaw, pitch, scale, halfWidth, height, false);
        }
    }

    record Motion(Panorama.Move move, double speed, int side, double bend, double fov, double aspect, boolean adaptive) {
        double phase(double t) {
            return t - 0.36 * Math.sin((Math.PI * 2) * t) / (Math.PI * 2);
        }

        double distance(double u) {
            double gain = 0.45 + 0.42 * this.speed;
            double fraction = this.move.from + (this.move.to - this.move.from) * u;
            return 1.0 - gain * (1.0 - fraction) - 0.045 * Math.sin(u * Math.PI);
        }

        float degrees(double t) {
            return (float)(this.fov + (this.move.to - this.move.from) * 9.0 * (this.phase(t) - 0.5));
        }
    }

    static enum Move {
        PULLBACK(0.56, 1.0, 0.57, 10.0, 21.0, 2.0),
        SWEEP(0.94, 0.86, 1.05, 15.0, 8.0, 4.0),
        CRANE(0.85, 0.74, 0.48, 4.0, 30.0, -3.0),
        DIVE(1.0, 0.65, 0.58, 28.0, 8.0, -2.0),
        GLIDE(0.93, 0.94, 0.77, 5.0, 10.0, -3.0),
        REVEAL(0.74, 0.99, 0.71, 25.0, 6.0, 2.0),
        PUSH(1.0, 0.56, 0.36, 11.0, 16.0, -4.0),
        HIGH_ARC(0.9, 0.86, 0.93, 23.0, 30.0, 4.0);

        final double from;
        final double to;
        final double arc;
        final double low;
        final double high;
        final double bow;

        private Move(double from, double to, double arc, double low, double high, double bow) {
            this.from = from;
            this.to = to;
            this.arc = arc;
            this.low = low;
            this.high = high;
            this.bow = bow;
        }
    }

    record Placement(Vec3 center, float yaw, float pitch, float scale, AABB bounds, boolean close) {
        static Panorama.Placement at(Vec3 center, double yaw, double pitch, double scale, float halfWidth, float height, boolean close) {
            double a = Math.toRadians(yaw);
            double b = Math.toRadians(pitch);
            double w = (halfWidth + 2.5) * scale;
            double h = (height * 0.5 + 3.5) * scale;
            double d = 4.0 * scale;
            double z = Math.abs(Math.sin(b)) * h + Math.abs(Math.cos(b)) * d;
            double y = Math.abs(Math.cos(b)) * h + Math.abs(Math.sin(b)) * d;
            AABB box = new AABB(center, center)
                .inflate(Math.abs(Math.cos(a)) * w + Math.abs(Math.sin(a)) * z, y, Math.abs(Math.sin(a)) * w + Math.abs(Math.cos(a)) * z)
                .inflate(close ? 0.025 : 0.35);
            return new Panorama.Placement(center, (float)yaw, (float)pitch, (float)scale, box, close);
        }

        boolean visible(Minecraft mc, Vec3 camera) {
            if (!this.close) {
                AABB last = new AABB(camera, camera);
                Vec3 min = new Vec3(this.bounds.minX, this.bounds.minY, this.bounds.minZ);
                Vec3 max = new Vec3(this.bounds.maxX, this.bounds.maxY, this.bounds.maxZ);

                for (int i = 1; i <= 5; i++) {
                    AABB next = new AABB(camera.lerp(min, i / 5.0), camera.lerp(max, i / 5.0));
                    if (!Panorama.clear(mc, last.minmax(next))) {
                        return false;
                    }

                    last = next;
                }

                return true;
            } else {
                AABB box = this.bounds.minmax(new AABB(camera, camera));
                if (!mc.level.getWorldBorder().isWithinBounds(box)) {
                    return false;
                } else {
                    for (BlockPos pos : BlockPos.betweenClosed(box)) {
                        if (!mc.level.isInsideBuildHeight(pos)
                            || Panorama.loaded(mc, pos.getX() >> 4, pos.getZ() >> 4) == null
                            || !mc.level.getBlockState(pos).isAir()) {
                            return false;
                        }
                    }

                    return true;
                }
            }
        }
    }
}

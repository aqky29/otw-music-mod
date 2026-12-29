package otw.music;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sound.sampled.*;
import javazoom.jl.decoder.JavaLayerException;

final class Audio {
    interface Failure { void at(long heardMs, Exception cause); }

    /** The server answered but will not play this song, so asking again is pointless. */
    static final class Refused extends IOException {
        Refused(int code) { super("HTTP " + code); }
    }

    volatile int volume = 50;
    volatile float clientVolume = 1.0f;
    volatile float spatialGain = 1.0f;
    volatile boolean muted;
    volatile boolean paused;
    volatile boolean buffering;
    volatile boolean playing;
    volatile String streamClient = "";
    volatile String streamKbps = "";
    volatile String streamMime = "";
    volatile String streamLoudness = "";
    /** True while YouTube's own Opus is playing instead of an MP3 made from it. */
    volatile boolean opus;
    volatile String flacInfo = "";
    volatile String formatInfo = "";
    final FlacCache cache = new FlacCache();
    private static final class Upgrade extends Exception {
        final long ms;
        Upgrade(long ms) { this.ms=ms; }
    }
    private volatile float gain = 1.0f;
    private record Clock(SourceDataLine line, long offset, BeatDetector detector) {}
    BeatDetector.Pulse pulse() {
        Clock c=clock;
        return c==null ? BeatDetector.NONE : c.detector.at(c.offset+Math.max(0,c.line.getMicrosecondPosition()/1000L));
    }
    private volatile Clock clock;
    private volatile long lastMs;
    private volatile Thread worker;
    private volatile HttpURLConnection activeConn;

    void setPaused(boolean pause) {
        this.paused = pause;
        Clock c=clock;
        if (c!=null) {
            if (pause) c.line.stop();
            else c.line.start();
        }
    }

    long elapsedMs() {
        Clock c=clock;
        // While a song loads this is where it will start.
        return c==null ? buffering ? lastMs : 0 : c.offset + Math.max(0,c.line.getMicrosecondPosition()/1000L);
    }

    /** How strong the low notes are, a hundred times a second, for pictures that move with the music. */
    private final float[] bass = new float[1024];
    private float low, lower;

    /** The low notes that are heard right now, or -1 when nothing plays. */
    float level() {
        return clock==null ? -1 : bass[(int) (elapsedMs() / 10) & 1023];
    }

    /** Two gentle low-pass filters at about 140 Hz. at is the time of the first sample. */
    private void listen(short[] samples, int length, int channels, int rate, long at) {
        int part = Math.max(1, rate / 100), count = length / channels;
        float pull = 1 - (float) Math.exp(-2 * Math.PI * 140 / rate);
        for (int from = 0; from < count; from += part) {
            int to = Math.min(count, from + part);
            float sum = 0;
            for (int i = from; i < to; i++) {
                low += (samples[i * channels] - low) * pull;
                lower += (low - lower) * pull;
                sum += Math.abs(lower);
            }
            bass[(int) ((at + from * 1000L / rate) / 10) & 1023] = sum / (to - from) / 32768f;
        }
    }

    long elapsedSeconds() {
        return elapsedMs() / 1000L;
    }

    void stop() {
        reset();
        cache.cancelPending();
    }

    private void reset() {
        Thread old = worker;
        worker = null;
        HttpURLConnection conn = activeConn;
        activeConn = null;
        if (conn != null) {
            // Closing can wait for a read in progress, and stop() runs on the render thread.
            Thread.startVirtualThread(() -> {
                try { conn.disconnect(); } catch (Exception ignored) {}
            });
        }
        if (old != null) old.interrupt();
        paused = false;
        buffering = false;
        playing = false;
        Clock c=clock;
        clock=null;
        if (c!=null) { c.line.flush(); c.line.start(); }
        streamClient = "";
        streamKbps = "";
        streamMime = "";
        streamLoudness = "";
        opus = false;
        flacInfo = "";
        formatInfo = "";
    }

    void start(String url, Runnable onReady, Runnable end, Failure error) {
        start(url, 0L, -1L, onReady, end, error);
    }

    void start(String url, long initialOffsetMs, long targetMs, Runnable onReady, Runnable end, Failure error) {
        start(url,null,false,initialOffsetMs,targetMs,onReady,end,error);
    }

    void start(String url, String alternative, boolean preferFlac, long initialOffsetMs, long targetMs,
               Runnable onReady, Runnable end, Failure error) {
        reset();
        if (alternative==null) cache.cancelPending();
        lastMs = Math.max(0L, Math.max(initialOffsetMs, targetMs));
        long requestedAt=System.nanoTime();
        buffering = true;
        worker = Thread.ofPlatform().daemon().unstarted(() -> {
            try {
                if (!active()) return;
                var entry=alternative==null ? null : cache.get(alternative);
                long at=initialOffsetMs;
                boolean direct=url.equals(alternative);
                boolean useCache=entry!=null && entry.await(at,direct ? 25000 : preferFlac ? 8000 : 0);
                if (direct && !useCache) throw new Refused(415);
                if (!useCache) {
                    try {
                        original(url,entry,initialOffsetMs,targetMs,requestedAt,onReady);
                    } catch (Upgrade switchNow) {
                        at=switchNow.ms;
                        useCache=true;
                    } catch (Exception failure) {
                        if (!active() || entry==null || !entry.await(lastMs,3000)) throw failure;
                        at=lastMs;
                        useCache=true;
                    }
                }
                if (active() && useCache) {
                    boolean first=!playing;
                    streamClient="Muzo";
                    streamMime="audio/flac";
                    streamLoudness=streamKbps="";
                    gain=1f;
                    opus=false;
                    decode(new FlacCache.Cursor(entry,at),at,-1,requestedAt,first ? onReady : null,null);
                }
                if (active()) {
                    playing = false;
                    buffering = false;
                    end.run();
                }
            } catch (Exception ex) {
                if (active()) {
                    playing = false;
                    buffering = false;
                    error.at(lastMs, cause(ex));
                }
            }
        });
        worker.start();
    }

    private void original(String url,FlacCache.Entry entry,long offset,long target,long requested,Runnable ready) throws Exception {
        HttpURLConnection conn=(HttpURLConnection) URI.create(url).toURL().openConnection();
        activeConn=conn;
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(25000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("Accept","audio/flac, audio/ogg, audio/mpeg");
        try {
            if (!active()) return;
            int code;
            if (entry!=null && !entry.failed) {
                // A ready FLAC may win even while the normal resolver is still connecting.
                FutureTask<Integer> status=new FutureTask<>(conn::getResponseCode);
                Thread.startVirtualThread(status);
                while (!status.isDone()) {
                    if (!active()) return;
                    if (entry.ready(offset)) throw new Upgrade(offset);
                    Thread.sleep(20);
                }
                code=status.get();
            } else code=conn.getResponseCode();
            if (!active()) return;
            if (code>=400 && code<500 && code!=408 && code!=429) throw new Refused(code);
            if (code!=200) throw new IOException("HTTP "+code);
            streamClient=nonNull(conn.getHeaderField("X-OTW-Client"));
            streamKbps=nonNull(conn.getHeaderField("X-OTW-Kbps"));
            streamMime=nonNull(conn.getHeaderField("X-OTW-Mime"));
            streamLoudness=nonNull(conn.getHeaderField("X-OTW-Loudness"));
            opus=nonNull(conn.getContentType()).startsWith("audio/ogg");
            gain=gain(conn.getHeaderField("X-OTW-Gain"));
            try (InputStream in=new ReadAhead(conn.getInputStream())) {
                Sound sound=nonNull(conn.getContentType()).startsWith("audio/flac")
                    ? new Sound.Flac(in) : Sound.open(in,opus);
                if (sound instanceof Sound.Flac flac && offset>0)
                    flac.skipFrames(offset*flac.rate/1000);
                decode(sound,Math.max(0L,offset),target,requested,ready,entry);
            }
        } finally {
            if (activeConn==conn) activeConn=null;
            Thread.startVirtualThread(conn::disconnect);
        }
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }

    /** The server evens out the volume of MP3 itself. For Opus it sends the decibels along. */
    static float gain(String db) {
        try {
            return (float) Math.pow(10, Math.max(-10f, Math.min(4f, Float.parseFloat(nonNull(db)))) / 20);
        } catch (NumberFormatException ex) {
            return 1f;
        }
    }

    /** JLayer wraps network errors in its own exceptions, sometimes twice. */
    private static Exception cause(Exception ex) {
        while (ex instanceof JavaLayerException wrapped && wrapped.getException() instanceof Exception inner) ex = inner;
        return ex;
    }

    /**
     * Downloads ahead of playback. Reading only as fast as the song plays keeps the
     * connection open for minutes, and the tunnel resets it after about 70 seconds.
     */
    static final class ReadAhead extends InputStream {
        static final int LIMIT = 32 << 20;
        private final ArrayDeque<byte[]> chunks = new ArrayDeque<>();
        private byte[] head = new byte[0];
        private int at;
        private long held;
        private boolean ended, closed;
        private IOException failure;

        ReadAhead(InputStream in) {
            Thread.ofPlatform().daemon().name("otwmusic-download").start(() -> pump(in));
        }

        private void pump(InputStream in) {
            IOException broken = null;
            try {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (!offer(Arrays.copyOf(buf, n))) return;
                }
            } catch (IOException ex) {
                broken = ex;
            } catch (RuntimeException | InterruptedException ex) {
                broken = new IOException(ex);
            }
            synchronized (this) {
                failure = broken;
                ended = true;
                notifyAll();
            }
        }

        private synchronized boolean offer(byte[] chunk) throws InterruptedException {
            while (held >= LIMIT && !closed) wait();
            if (closed) return false;
            chunks.add(chunk);
            held += chunk.length;
            notifyAll();
            return true;
        }

        /** Everything already downloaded is played before a broken connection is reported. */
        private synchronized boolean advance() throws IOException {
            while (at >= head.length) {
                byte[] next = chunks.poll();
                if (next != null) {
                    head = next;
                    at = 0;
                    held -= next.length;
                    notifyAll();
                } else if (closed || ended) {
                    if (failure != null) throw failure;
                    return false;
                } else {
                    try { wait(); }
                    catch (InterruptedException ex) { throw new InterruptedIOException(); }
                }
            }
            return true;
        }

        @Override public int read() throws IOException {
            return advance() ? head[at++] & 255 : -1;
        }

        @Override public int read(byte[] target, int from, int length) throws IOException {
            if (length == 0) return 0;
            if (!advance()) return -1;
            int n = Math.min(length, head.length - at);
            System.arraycopy(head, at, target, from, n);
            at += n;
            return n;
        }

        @Override public synchronized void close() {
            closed = true;
            chunks.clear();
            notifyAll();
        }
    }

    static boolean catchUp(long seek,long discarded,long target,long wait) {
        return seek+discarded+14 < target+Math.min(30000,wait);
    }

    private boolean active() { return Thread.currentThread() == worker; }

    private static SourceDataLine openLine(Sound sound, int bits) throws LineUnavailableException {
        AudioFormat format = new AudioFormat(sound.rate, bits, sound.channels, true, false);
        SourceDataLine line = AudioSystem.getSourceDataLine(format);
        try {
            line.open(format, Math.max(16384, (int)(format.getFrameRate()*format.getFrameSize()/4)));
            return line;
        } catch (LineUnavailableException | RuntimeException e) {
            line.close();
            throw e;
        }
    }

    private void decode(Sound sound, long initialOffsetMs, long targetMs, long requestedAt, Runnable onReady, FlacCache.Entry entry) throws Exception {
        SourceDataLine line = null;
        byte[] pcm = new byte[0];
        int width = 2;
        try {
            long discarded=0, written=0;
            float smoothScale = currentTargetScale();
            while (active() && sound.next()) {
                while (paused && active()) Thread.sleep(40);
                if (!active()) return;
                if (line == null) {
                    if (sound.wide!=null) {
                        try {
                            line = openLine(sound, 24);
                            width = 3;
                        } catch (IllegalArgumentException | LineUnavailableException unavailable) {
                            // Some mixers only expose 16-bit PCM at this sample rate.
                        }
                    }
                    if (line==null) line = openLine(sound, 16);
                    if (!active()) return;
                    String rate=java.math.BigDecimal.valueOf(sound.rate,3).stripTrailingZeros().toPlainString()+" kHz";
                    if (sound instanceof Sound.Flac || sound instanceof FlacCache.Cursor) {
                        int bits=sound.wide==null ? 16 : 24;
                        flacInfo=bits+"-bit · "+rate+(width*8<bits ? " → 16-bit" : "");
                        formatInfo="FLAC · "+flacInfo;
                    } else formatInfo=(opus?"Opus":"MP3")+" · "+rate;
                }
                if (clock==null) {
                    // Skip decoded frames consumed by setup and network buffering.
                    long skippedMs=discarded*1000L/sound.rate;
                    if (targetMs>=0 && !paused && catchUp(initialOffsetMs,skippedMs,targetMs,
                            (System.nanoTime()-requestedAt)/1000000)) {
                        discarded+=sound.length/sound.channels;
                        continue;
                    }
                    if (!active()) return;
                    clock=new Clock(line,initialOffsetMs+skippedMs,new BeatDetector(sound.rate,initialOffsetMs+skippedMs));
                    if (!paused) line.start();
                    buffering = false;
                    playing = true;
                    if (onReady != null && active()) onReady.run();
                }
                if (entry!=null && written>0 && !paused && entry.ready(initialOffsetMs+written*1000L/sound.rate)) {
                    // Let queued samples finish. Switch at their end, not the position at download time.
                    line.drain();
                    if (!active()) return;
                    throw new Upgrade(initialOffsetMs+written*1000L/sound.rate);
                }
                int len = sound.length;
                short[] samples = sound.samples;
                if (pcm.length < len * width) pcm = new byte[len * width];
                float targetScale = currentTargetScale();
                smoothScale += (targetScale - smoothScale) * 0.2f;
                for (int i = 0; i < len; i++) {
                    int limit = 1 << (width*8-1);
                    int raw = width==3 ? sound.wide[i] : samples[i];
                    int sample = Math.clamp(Math.round(raw * smoothScale), -limit, limit-1);
                    pcm[width*i] = (byte) sample;
                    pcm[width*i+1] = (byte) (sample >> 8);
                    if (width==3) pcm[width*i+2] = (byte) (sample >> 16);
                }
                Clock heard = clock;
                if (heard!=null && heard.line==line) {
                    listen(samples, len, sound.channels, sound.rate, heard.offset + written * 1000L / sound.rate);
                    heard.detector.accept(samples,len,sound.channels);
                }
                written += len / sound.channels;
                line.write(pcm, 0, len * width);
            }
            if (line == null) throw new IOException("Invalid audio stream");
            if (active()) line.drain();
        } finally {
            if (line != null) {
                if (clock!=null && active()) { lastMs=elapsedMs(); clock=null; }
                try { line.stop(); } catch (Exception ignored) {}
                line.close();
            }
        }
    }

    private float currentTargetScale() {
        if (muted) return 0f;
        float vol = Math.max(0, Math.min(100, volume)) / 100.0f;
        float mcVol = Math.max(0f, Math.min(1f, clientVolume));
        float sp = Math.max(0f, Math.min(1f, spatialGain));
        return vol * mcVol * sp * gain;
    }
}

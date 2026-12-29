package otw.music;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

/** Session-only PCM, indexed by sample position. One producer, independent seek cursors. */
final class FlacCache {
    static final long LIMIT = 768L << 20;
    private final Map<String,Entry> tracks = new LinkedHashMap<>(4,.75f,true);

    synchronized Entry get(String url) {
        Entry e=tracks.get(url);
        if (e!=null && !e.failed) return e;
        if (e!=null) e.close();
        for (var it=tracks.values().iterator(); it.hasNext();) {
            Entry old=it.next();
            if (!old.done || old.failed) { it.remove(); old.close(); }
        }
        e=new Entry();
        tracks.put(url,e);
        Entry job=e;
        Thread.ofPlatform().daemon().name("otwmusic-flac").start(()->job.fetch(url));
        return job;
    }

    private synchronized boolean reserve(Entry current, long size) {
        if (size>LIMIT || current.failed) return false;
        long used=size;
        for (Entry entry:tracks.values()) if (entry!=current) used+=entry.bytes;
        for (var it=tracks.values().iterator(); it.hasNext() && (used>LIMIT || tracks.size()>3);) {
            Entry old=it.next();
            if (old==current) continue;
            used-=old.bytes;
            it.remove();
            old.close();
        }
        return true;
    }

    synchronized void cancelPending() {
        for (Entry e:tracks.values()) if (!e.done && !e.failed) e.close();
    }

    synchronized void clear() {
        for (Entry e:tracks.values()) e.close();
        tracks.clear();
    }

    final class Entry {
        private Path path;
        private RandomAccessFile file;
        private volatile HttpURLConnection connection;
        private volatile long bytes;
        volatile boolean done,failed;
        int rate,channels,bits,stride;

        private void fetch(String url) {
            HttpURLConnection c=null;
            try {
                c=(HttpURLConnection)URI.create(url).toURL().openConnection();
                connection=c;
                if (failed) return;
                c.setConnectTimeout(5000);
                c.setReadTimeout(15000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Accept","audio/flac");
                if (c.getResponseCode()!=200 || !"audio/flac".equalsIgnoreCase(c.getContentType()))
                    throw new IOException("No FLAC");
                try (var in=new BufferedInputStream(c.getInputStream(),65536)) {
                    Sound.Flac f=new Sound.Flac(in);
                    synchronized (this) {
                        if (failed) return;
                        rate=f.rate; channels=f.channels; bits=f.bits;
                        stride=channels*(bits/8);
                        path=Files.createTempFile("otwmusic-", ".pcm");
                        path.toFile().deleteOnExit();
                        file=new RandomAccessFile(path.toFile(),"rw");
                    }
                    byte[] buffer=new byte[f.samples.length*(bits/8)];
                    while (!failed && f.next()) {
                        int n=0;
                        for (int i=0;i<f.length;i++) {
                            int sample=bits==24 ? f.wide[i] : f.samples[i];
                            buffer[n++]=(byte)sample;
                            buffer[n++]=(byte)(sample>>8);
                            if (bits==24) buffer[n++]=(byte)(sample>>16);
                        }
                        if (!reserve(this,bytes+n)) throw new IOException("Cache limit");
                        synchronized(this) {
                            if (failed) return;
                            file.seek(bytes);
                            file.write(buffer,0,n);
                            bytes+=n;
                            notifyAll();
                        }
                    }
                    if (bytes==0) throw new EOFException();
                    synchronized(this) { done=true; notifyAll(); }
                }
            } catch (Exception | AssertionError ex) {
                close();
            } finally {
                connection=null;
                if (c!=null) c.disconnect();
            }
        }

        synchronized boolean ready(long ms) {
            if (failed || bytes==0) return false;
            long frames=bytes/stride;
            return done ? frames>ms*rate/1000 : frames>=(ms+1800)*rate/1000;
        }

        synchronized boolean await(long ms,long timeout) throws InterruptedException {
            long until=System.nanoTime()+timeout*1000000L;
            while (!failed && !done && !ready(ms)) {
                long left=until-System.nanoTime();
                if (left<=0) break;
                wait(Math.max(1,left/1000000L));
            }
            return ready(ms);
        }

        synchronized void close() {
            failed=true;
            notifyAll();
            var c=connection;
            if (c!=null) Thread.startVirtualThread(c::disconnect);
            try {
                if (file!=null) file.close();
                if (path!=null) Files.deleteIfExists(path);
            } catch (IOException ignored) {}
        }

        synchronized int read(long position,byte[] buf) throws IOException, InterruptedException {
            long deadline=System.nanoTime()+5000000000L;
            while (!failed && !done && bytes<=position) {
                if (System.nanoTime()>deadline) throw new IOException("FLAC buffer stalled");
                wait(250);
            }
            if (failed) throw new IOException("FLAC interrupted");
            int n=(int)Math.min(bytes-position,buf.length);
            if (n<=0) return 0;
            file.seek(position);
            file.readFully(buf,0,n);
            return n;
        }
    }

    static final class Cursor extends Sound {
        private final Entry entry;
        private final byte[] buffer;
        private long position;

        Cursor(Entry e,long ms) {
            entry=e;
            channels=e.channels;
            rate=e.rate;
            position=ms*rate/1000*e.stride;
            samples=new short[2048*channels];
            if (e.bits==24) wide=new int[samples.length];
            buffer=new byte[2048*e.stride];
        }

        @Override boolean next() throws Exception {
            int count=entry.read(position,buffer);
            position+=count;
            length=0;
            for (int i=0;i<count;) {
                int sample=(buffer[i++]&255) | ((buffer[i++]&255)<<8);
                if (wide!=null) {
                    wide[length]=sample | (buffer[i++]<<16);
                    sample=wide[length]>>8;
                }
                samples[length++]=(short)sample;
            }
            return count>0;
        }
    }
}

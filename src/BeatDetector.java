package otw.music;

/** One decoder stream. Accumulate 10 ms windows across codec packet boundaries.
 * Only publish attacks that have reached the output device's playback clock. */
final class BeatDetector {
    record Pulse(long ms,long period) {
        boolean rhythmic(long now) { return period>0 && now>=ms && now-ms<=period+160; }
        boolean near(long target) {
            return period>0 && Math.abs(Math.IEEEremainder(target-ms,period))<=90;
        }
    }
    static final Pulse NONE=new Pulse(-1,0);
    private final Pulse[] recent=new Pulse[32];
    private final int rate,window;
    private final long start;
    private final double pull;
    private int used,count;
    private long frames,last=-2000,interval,prior;
    private double low,energy,bass,previous,prevBass,mean,noise;

    BeatDetector(int rate,long start) {
        this.rate=rate;
        this.start=start;
        window=Math.max(1,rate/100);
        pull=1-Math.exp(-2*Math.PI*155/rate);
    }

    void accept(short[] pcm,int length,int channels) {
        for (int i=0;i<length;i+=channels) {
            double sample=0;
            for (int j=0;j<channels;j++) sample+=pcm[i+j];
            sample/=32768.*channels;
            low+=(sample-low)*pull;
            energy+=sample*sample;
            bass+=low*low;
            if (++used<window) continue;
            double full=Math.sqrt(energy/window), bottom=Math.sqrt(bass/window);
            double flux=Math.max(0,full-previous)+1.5*Math.max(0,bottom-prevBass);
            long at=start+frames*1000/rate;
            // Compare attacks to recent changes, not absolute loudness or sustained bass.
            if (at-last>=235 && flux>Math.max(.018,mean+3.5*noise) &&
                    (full>previous*1.28 || bottom>prevBass*1.55 && bottom>.045)) {
                long gap=at-last;
                long period=gap>=260 && gap<=1050 && Math.abs(gap-interval)<=50 && Math.abs(gap-prior)<=50
                        ? (gap+interval+prior)/3 : 0;
                publish(new Pulse(at,period));
                prior=interval;
                interval=gap;
                last=at;
            }
            noise+=(Math.abs(flux-mean)-noise)*.04;
            mean+=(flux-mean)*.04;
            previous=full;
            prevBass=bottom;
            frames+=window;
            used=0;
            energy=bass=0;
        }
    }

    private synchronized void publish(Pulse p) { recent[count++ & 31]=p; }
    synchronized Pulse at(long heard) {
        for (int i=1;i<=Math.min(count,32);i++) {
            Pulse p=recent[(count-i)&31];
            if (p.ms<=heard) return p;
        }
        return NONE;
    }
}

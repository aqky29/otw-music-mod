package otw.music;

import java.io.*;
import javazoom.jl.decoder.*;
import otw.music.opus.OpusDecoder;

/** Turns the bytes of a song into 16-bit samples. */
abstract class Sound {
    /** The bytes arrived but cannot be played. Asking for MP3 instead may help, asking again does not. */
    static final class Damaged extends IOException {
        Damaged(String what, Throwable cause) { super(what, cause); }
    }

    /** Interleaved samples. Only the first {@code length} count, and the next frame reuses the array. */
    short[] samples;
    int length, channels, rate;
    int[] wide;

    static final class Flac extends Sound {
        private final otw.music.flac.FLACDecoder decoder;
        private final long total;
        private long frames;
        final int bits;

        Flac(InputStream source) throws IOException {
            // Keep STREAMINFO only. Skip artwork and comments without allocating them.
            DataInputStream in = new DataInputStream(source);
            byte[] header = new byte[42];
            in.readFully(header);
            if (header[0]!='f' || header[1]!='L' || header[2]!='a' || header[3]!='C'
                    || (header[4]&127)!=0 || header[5]!=0 || header[6]!=0 || header[7]!=34)
                throw new Damaged("FLAC header", null);
            boolean last = header[4]<0;
            while (!last) {
                int block = in.readInt();
                last = block<0;
                in.skipNBytes(block & 0xffffff);
            }
            header[4]=(byte)128;
            decoder = new otw.music.flac.FLACDecoder(new SequenceInputStream(new ByteArrayInputStream(header), in));
            var info = decoder.readStreamInfo();
            channels = info.getChannels();
            rate = info.getSampleRate();
            bits = info.getBitsPerSample();
            total = info.getTotalSamples();
            if (channels>2 || rate<=0 || (bits!=16 && bits!=24)) throw new Damaged("FLAC format", null);
            samples = new short[65535 * channels];
            if (bits==24) wide = new int[samples.length];
        }

        private long skip;

        void skipFrames(long count) { skip = count; }

        @Override boolean next() throws IOException {
            while (readBlock()) {
                int cut = (int)Math.min(skip, length/channels);
                skip -= cut;
                if (cut==0) return true;
                int offset = cut*channels;
                length -= offset;
                if (length==0) continue;
                System.arraycopy(samples, offset, samples, 0, length);
                if (wide!=null) System.arraycopy(wide, offset, wide, 0, length);
                return true;
            }
            return false;
        }

        private boolean readBlock() throws IOException {
            var frame = decoder.readNextFrame();
            if (decoder.getBadFrames()!=0) throw new Damaged("FLAC frame", null);
            if (frame==null) {
                if (total>0 && frames!=total) throw new EOFException("FLAC truncated");
                return false;
            }
            var h = frame.header;
            if (h.channels!=channels || h.bitsPerSample!=bits || h.sampleRate!=rate || h.blockSize>65535)
                throw new Damaged("FLAC format change", null);
            frames += h.blockSize;
            length = h.blockSize * channels;
            for (int ch=0; ch<channels; ch++) {
                int[] values = decoder.getChannelData()[ch].getOutput();
                for (int i=0, j=ch; i<h.blockSize; i++, j+=channels) {
                    if (wide!=null) wide[j]=values[i];
                    samples[j]=(short)(values[i] >> (bits-16));
                }
            }
            return true;
        }
    }

    /** Reads the next frame. False at the end of the song. */
    abstract boolean next() throws Exception;

    static Sound open(InputStream in, boolean opus) {
        return opus ? new Opus(in) : new Mp3(in);
    }

    private static final class Mp3 extends Sound {
        private final Bitstream bits;
        private final Decoder decoder = new Decoder();
        private boolean open;

        Mp3(InputStream in) { bits = new Bitstream(in); }

        @Override boolean next() throws Exception {
            if (open) bits.closeFrame();
            Header header = bits.readFrame();
            open = header != null;
            if (!open) return false;
            SampleBuffer frame = (SampleBuffer) decoder.decodeFrame(header, bits);
            samples = frame.getBuffer();
            length = frame.getBufferLength();
            channels = frame.getChannelCount();
            rate = frame.getSampleFrequency();
            return true;
        }
    }

    /** Opus in Ogg pages (RFC 7845), the way YouTube encoded it. */
    private static final class Opus extends Sound {
        private static final int LONGEST = 5760; // 120 ms at 48 kHz
        private final DataInputStream in;
        private final byte[] head = new byte[27], sizes = new byte[255];
        private byte[] packet = new byte[2048];
        private int size, part, parts, skip;
        private boolean last;
        private OpusDecoder decoder;

        Opus(InputStream in) {
            this.in = new DataInputStream(in);
            samples = new short[LONGEST * 2];
            channels = 2; // The decoder turns mono into stereo.
            rate = 48000;
        }

        @Override boolean next() throws IOException {
            if (decoder == null && !begin()) return false;
            while (packet()) {
                int count;
                try {
                    count = decoder.decode(packet, 0, size, samples, 0, LONGEST, false);
                } catch (Exception | AssertionError ex) {
                    throw new Damaged("Opus", ex);
                }
                int cut = Math.min(skip, count);
                skip -= cut;
                length = (count - cut) * 2;
                if (cut > 0) System.arraycopy(samples, cut * 2, samples, 0, length);
                if (length > 0) return true;
            }
            return false;
        }

        private boolean begin() throws IOException {
            if (!packet()) return false;
            if (size < 19 || !new String(packet, 0, 8, java.nio.charset.StandardCharsets.ISO_8859_1).equals("OpusHead") || packet[18] != 0) {
                throw new Damaged("OpusHead", null);
            }
            skip = (packet[10] & 255) | (packet[11] & 255) << 8;
            int gain = (packet[16] & 255) | packet[17] << 8;
            try {
                decoder = new OpusDecoder(rate, channels);
                decoder.setGain(gain);
            } catch (Exception ex) {
                throw new Damaged("Opus", ex);
            }
            return packet(); // OpusTags
        }

        /** Joins the parts of the next packet. A song that stops without its last page was cut off. */
        private boolean packet() throws IOException {
            size = 0;
            while (true) {
                if (part == parts) {
                    if (last) return false;
                    page();
                    continue;
                }
                int n = sizes[part++] & 255;
                if (size + n > packet.length) packet = java.util.Arrays.copyOf(packet, Math.max(packet.length * 2, size + n));
                in.readFully(packet, size, n);
                size += n;
                if (n < 255) return true;
            }
        }

        private void page() throws IOException {
            in.readFully(head);
            if (head[0] != 'O' || head[1] != 'g' || head[2] != 'g' || head[3] != 'S') throw new Damaged("Ogg", null);
            last = (head[5] & 4) != 0;
            parts = head[26] & 255;
            part = 0;
            in.readFully(sizes, 0, parts);
        }
    }
}

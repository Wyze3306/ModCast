package modcast.bedrock;

import com.jcraft.jogg.Packet;
import com.jcraft.jogg.Page;
import com.jcraft.jogg.StreamState;
import com.jcraft.jogg.SyncState;
import com.jcraft.jorbis.Block;
import com.jcraft.jorbis.Comment;
import com.jcraft.jorbis.DspState;
import com.jcraft.jorbis.Info;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** What is needed from a sound file to recognise it when the game plays it. length = samples per channel; some decoders give up to 2000 more. */
record Ogg(int rate, int channels, long length) {
    static final int SHAPE = 16;

    /** Read from the page headers, without decoding the sound. Null if this is not a Vorbis file. */
    static Ogg read(byte[] f) {
        ByteBuffer b = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN);
        int rate = 0, channels = 0;
        long length = 0;
        for (int p = 0; p + 27 <= f.length && f[p] == 'O' && f[p + 1] == 'g' && f[p + 2] == 'g' && f[p + 3] == 'S'; ) {
            int n = f[p + 26] & 255, d = p + 27 + n;
            if (p == 0) {
                if (d + 30 > f.length || f[d + 1] != 'v' || f[d + 6] != 's') return null;
                channels = f[d + 11] & 255; rate = b.getInt(d + 12);
            }
            length = Math.max(length, b.getLong(p + 6));
            for (int i = 0; i < n; i++) d += f[p + 27 + i] & 255;
            p = d;
        }
        return rate <= 0 || channels == 0 || length == 0 ? null : new Ogg(rate, channels, length);
    }

    /** Average loudness of 16 equal parts of the first samples, computed exactly as the agent does. */
    static short[] shape(byte[] f, int length) {
        long[] sum = new long[SHAPE];
        int[] channels = {1};
        decode(f, length, (pcm, from, done, n, c) -> {
            channels[0] = c;
            for (int i = 0; i < n; i++) {
                int part = part(done + i, length);
                for (int k = 0; k < c; k++) sum[part] += Math.min(32767, Math.abs((int) (pcm[k][from[k] + i] * 32767)));
            }
        });
        short[] s = new short[SHAPE];
        for (int i = 0; i < SHAPE; i++) {
            long n = ((long) length * (i + 1) / SHAPE - (long) length * i / SHAPE) * channels[0];
            s[i] = (short) (n == 0 ? 0 : Math.min(32767, sum[i] / n));
        }
        return s;
    }
    private static int part(long i, int length) {
        int p = (int) (i * SHAPE / length);
        while (p < SHAPE - 1 && i >= (long) length * (p + 1) / SHAPE) p++;
        while (p > 0 && i < (long) length * p / SHAPE) p--;
        return p;
    }

    private interface Reader { void read(float[][] pcm, int[] from, long done, int count, int channels); }

    private static void decode(byte[] f, long limit, Reader r) {
        SyncState sync = new SyncState();
        StreamState stream = new StreamState();
        Page page = new Page();
        Packet packet = new Packet();
        Info info = new Info();
        Comment comment = new Comment();
        DspState dsp = new DspState();
        Block block = new Block(dsp);
        info.init(); comment.init(); sync.init();
        int o = sync.buffer(f.length);
        System.arraycopy(f, 0, sync.data, o, f.length);
        sync.wrote(f.length);
        int seen = 0;
        long done = 0;
        float[][][] pcm = new float[1][][];
        int[] from = null;
        while (sync.pageout(page) == 1) {
            if (seen == 0) stream.init(page.serialno());
            stream.pagein(page);
            while (stream.packetout(packet) == 1) {
                if (seen < 3) {
                    if (info.synthesis_headerin(comment, packet) < 0) return;
                    if (++seen == 3) { dsp.synthesis_init(info); block.init(dsp); from = new int[info.channels]; }
                    continue;
                }
                if (block.synthesis(packet) == 0) dsp.synthesis_blockin(block);
                for (int n; (n = dsp.synthesis_pcmout(pcm, from)) > 0; dsp.synthesis_read(n)) {
                    int k = (int) Math.min(n, limit - done);
                    if (k > 0) r.read(pcm[0], from, done, k, info.channels);
                    done += k;
                    if (done >= limit) return;
                }
            }
        }
    }
}

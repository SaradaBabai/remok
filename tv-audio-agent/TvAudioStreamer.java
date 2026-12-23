import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Lightweight on-TV audio streamer launched via `adb exec: app_process`.
 * Uses `uid=2000` (shell) CAPTURE_AUDIO_OUTPUT permission with REMOTE_SUBMIX,
 * downmixes 48kHz stereo -> 24kHz mono 16-bit PCM (~48 KB/s) for ultra-low-latency streaming.
 */
public class TvAudioStreamer {
    public static void main(String[] args) {
        int[][] configs = {
                {48000, AudioFormat.CHANNEL_IN_STEREO, 2},
                {48000, AudioFormat.CHANNEL_IN_MONO, 1},
                {44100, AudioFormat.CHANNEL_IN_STEREO, 2},
                {44100, AudioFormat.CHANNEL_IN_MONO, 1}
        };

        AudioRecord rec = null;
        int chosenRate = 48000;
        int chosenCh = 2;

        for (int[] cfg : configs) {
            int rate = cfg[0];
            int chMask = cfg[1];
            int chCount = cfg[2];
            try {
                int minBuf = AudioRecord.getMinBufferSize(rate, chMask, AudioFormat.ENCODING_PCM_16BIT);
                if (minBuf <= 0) continue;
                int bufSize = Math.max(minBuf * 2, rate * chCount * 2 / 10);
                AudioRecord candidate = new AudioRecord(
                        MediaRecorder.AudioSource.REMOTE_SUBMIX,
                        rate,
                        chMask,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufSize
                );
                if (candidate.getState() == AudioRecord.STATE_INITIALIZED) {
                    rec = candidate;
                    chosenRate = rate;
                    chosenCh = chCount;
                    break;
                }
                candidate.release();
            } catch (Throwable ignored) {}
        }

        if (rec == null) {
            try {
                System.out.write("ERR:TV OS blocks system audio capture (REMOTE_SUBMIX unavailable)\n".getBytes("UTF-8"));
                System.out.flush();
            } catch (Exception ignored) {}
            return;
        }

        try {
            int outRate = chosenRate / 2; // 24000Hz or 22050Hz mono -> crisp & <48 KB/s
            OutputStream out = System.out;
            ByteBuffer hdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            hdr.put((byte) 'R');
            hdr.put((byte) 'M');
            hdr.put((byte) 'K');
            hdr.put((byte) 'A');
            hdr.putInt(outRate);
            out.write(hdr.array());
            out.flush();

            rec.startRecording();
            // 20ms input chunk at 48kHz: 960 samples * chCount * 2 bytes
            int inSamplesPerFrame = chosenRate / 50;
            int inBytesLen = inSamplesPerFrame * chosenCh * 2;
            byte[] inBuf = new byte[inBytesLen];
            byte[] outBuf = new byte[(inSamplesPerFrame / 2) * 2];

            while (true) {
                int n = rec.read(inBuf, 0, inBuf.length);
                if (n <= 0) {
                    if (n < 0) break;
                    continue;
                }
                int outIdx = 0;
                if (chosenCh == 2) {
                    // 2x stereo frame (8 bytes: L0,R0,L1,R1) -> 1 mono sample (2 bytes)
                    for (int i = 0; i + 7 < n && outIdx + 1 < outBuf.length; i += 8) {
                        int l0 = (short) ((inBuf[i] & 0xFF) | (inBuf[i + 1] << 8));
                        int r0 = (short) ((inBuf[i + 2] & 0xFF) | (inBuf[i + 3] << 8));
                        int l1 = (short) ((inBuf[i + 4] & 0xFF) | (inBuf[i + 5] << 8));
                        int r1 = (short) ((inBuf[i + 6] & 0xFF) | (inBuf[i + 7] << 8));
                        int mixed = (l0 + r0 + l1 + r1) >> 2;
                        outBuf[outIdx++] = (byte) (mixed & 0xFF);
                        outBuf[outIdx++] = (byte) ((mixed >> 8) & 0xFF);
                    }
                } else {
                    // 2x mono samples (4 bytes: S0,S1) -> 1 mono sample (2 bytes)
                    for (int i = 0; i + 3 < n && outIdx + 1 < outBuf.length; i += 4) {
                        int s0 = (short) ((inBuf[i] & 0xFF) | (inBuf[i + 1] << 8));
                        int s1 = (short) ((inBuf[i + 2] & 0xFF) | (inBuf[i + 3] << 8));
                        int mixed = (s0 + s1) >> 1;
                        outBuf[outIdx++] = (byte) (mixed & 0xFF);
                        outBuf[outIdx++] = (byte) ((mixed >> 8) & 0xFF);
                    }
                }
                if (outIdx > 0) {
                    out.write(outBuf, 0, outIdx);
                    out.flush();
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { rec.stop(); } catch (Exception ignored) {}
            try { rec.release(); } catch (Exception ignored) {}
        }
    }
}

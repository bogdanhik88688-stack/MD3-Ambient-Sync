package com.md3.ambientsync;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Handles all low-latency speaker playback on the phone:
 * 1) Live PC audio streaming (/audio_stream 22050Hz 16-bit mono PCM)
 * 2) Russian TTS WAV playback received from PC Irina voice
 * 3) Crystalline wake-up chime animation sound
 * 4) Volume-calibrated confirmation tone after -10% / +10% commands
 */
public final class PcAudioStreamPlayer {
    public interface StreamStatusListener {
        void onStreamStateChanged(boolean streaming, String label);
    }

    private final PcSyncClient pcClient;
    private volatile boolean streaming = false;
    private Thread streamThread;
    private StreamStatusListener listener;

    public PcAudioStreamPlayer(PcSyncClient pcClient) {
        this.pcClient = pcClient;
    }

    public void setListener(StreamStatusListener listener) {
        this.listener = listener;
    }

    public boolean isStreaming() {
        return streaming;
    }

    public void toggleStreaming() {
        if (streaming) stopStreaming();
        else startStreaming();
    }

    public synchronized void startStreaming() {
        if (streaming) return;
        streaming = true;
        if (listener != null) listener.onStreamStateChanged(true, "Подключение к аудио ПК...");

        streamThread = new Thread(() -> {
            final int sampleRate = 22050;
            AudioTrack track = null;
            HttpURLConnection conn = null;
            try {
                String host = pcClient != null ? pcClient.resolveActiveHost() : "127.0.0.1";
                if (host == null || host.isEmpty()) host = "127.0.0.1";

                URL url = new URL("http://" + host + ":18493/audio_stream");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(4000);

                if (conn.getResponseCode() != 200) {
                    throw new IllegalStateException("HTTP " + conn.getResponseCode());
                }

                int minBuf = AudioTrack.getMinBufferSize(
                        sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(sampleRate)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(Math.max(minBuf * 2, 8192))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                track.play();
                if (listener != null) listener.onStreamStateChanged(true, "Играет звук с ПК (" + host + ")");

                byte[] buf = new byte[2048];
                try (InputStream is = conn.getInputStream()) {
                    while (streaming) {
                        int n = is.read(buf);
                        if (n <= 0) break;
                        track.write(buf, 0, n);
                    }
                }
            } catch (Exception e) {
                if (listener != null && streaming) {
                    listener.onStreamStateChanged(false, "Нет аудио-канала с ПК");
                }
            } finally {
                streaming = false;
                if (track != null) {
                    try { track.stop(); } catch (Exception ignored) {}
                    try { track.release(); } catch (Exception ignored) {}
                }
                if (conn != null) conn.disconnect();
                if (listener != null) listener.onStreamStateChanged(false, "Динамик телефона выкл");
            }
        }, "PcAudioStreamThread");
        streamThread.start();
    }

    public synchronized void stopStreaming() {
        streaming = false;
        if (streamThread != null) {
            try { streamThread.interrupt(); } catch (Exception ignored) {}
            streamThread = null;
        }
        if (listener != null) listener.onStreamStateChanged(false, "Динамик телефона выкл");
    }

    /** Plays a standard PCM WAV byte array (used for Russian TTS audio from PC). */
    public void playWavBytesAsync(final byte[] wav) {
        if (wav == null || wav.length < 48) return;
        new Thread(() -> playWavBlocking(wav), "WavPlayerThread").start();
    }

    public static void playWavBlocking(byte[] wav) {
        if (wav == null || wav.length < 48) return;
        int channels = (wav[22] & 0xFF) | ((wav[23] & 0xFF) << 8);
        int sampleRate = (wav[24] & 0xFF) | ((wav[25] & 0xFF) << 8)
                | ((wav[26] & 0xFF) << 16) | ((wav[27] & 0xFF) << 24);
        int bits = (wav[34] & 0xFF) | ((wav[35] & 0xFF) << 8);
        if (sampleRate < 8000 || sampleRate > 96000) sampleRate = 22050;
        if (bits != 16) bits = 16;

        // Locate "data" chunk cleanly in RIFF header
        int dataStart = 44;
        int dataLen = wav.length - 44;
        for (int i = 12; i + 8 < Math.min(wav.length, 256); ) {
            if (wav[i] == 'd' && wav[i + 1] == 'a' && wav[i + 2] == 't' && wav[i + 3] == 'a') {
                dataStart = i + 8;
                int sz = (wav[i + 4] & 0xFF) | ((wav[i + 5] & 0xFF) << 8)
                        | ((wav[i + 6] & 0xFF) << 16) | ((wav[i + 7] & 0xFF) << 24);
                dataLen = Math.min(sz, wav.length - dataStart);
                break;
            }
            int chunkSz = (wav[i + 4] & 0xFF) | ((wav[i + 5] & 0xFF) << 8)
                    | ((wav[i + 6] & 0xFF) << 16) | ((wav[i + 7] & 0xFF) << 24);
            if (chunkSz <= 0) break;
            i += 8 + chunkSz + (chunkSz & 1);
        }
        if (dataLen <= 0 || dataStart >= wav.length) return;

        AudioTrack track = null;
        try {
            int chMask = (channels >= 2) ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
            int minBuf = AudioTrack.getMinBufferSize(sampleRate, chMask, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(chMask)
                            .build())
                    .setBufferSizeInBytes(Math.max(minBuf, 4096))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.play();
            int off = dataStart;
            int end = dataStart + dataLen;
            while (off < end) {
                int len = Math.min(4096, end - off);
                track.write(wav, off, len);
                off += len;
            }
            Thread.sleep(220L);
        } catch (Exception ignored) {
        } finally {
            if (track != null) {
                try { track.stop(); } catch (Exception ignored) {}
                try { track.release(); } catch (Exception ignored) {}
            }
        }
    }

    /** Synthesizes a crystalline glassy wake-up chime when the assistant wakes up. */
    public static void playWakeChime() {
        new Thread(() -> {
            final int sr = 22050;
            final double[] freqs = new double[]{587.33, 880.0, 1174.66}; // D5 -> A5 -> D6 crystalline winter chime
            final int noteSamples = (int) (sr * 0.11);
            final int tailSamples = (int) (sr * 0.18);
            short[] pcm = new short[noteSamples * freqs.length + tailSamples];
            int pos = 0;
            for (int n = 0; n < freqs.length; n++) {
                double f = freqs[n];
                int len = (n == freqs.length - 1) ? (noteSamples + tailSamples) : noteSamples;
                for (int i = 0; i < len && pos < pcm.length; i++) {
                    double t = i / (double) sr;
                    double env = Math.min(1.0, i / 120.0) * Math.exp(-t * (n == freqs.length - 1 ? 9.0 : 12.0));
                    double sig = Math.sin(2.0 * Math.PI * f * t) + 0.35 * Math.sin(4.0 * Math.PI * f * t);
                    pcm[pos++] = (short) Math.max(-32000, Math.min(32000, sig * 9500.0 * env));
                }
            }
            playStaticPcm(pcm, sr, 0.85f);
        }, "WakeChimeThread").start();
    }

    /**
     * Plays a brief calibrated chime right after volume change (-10% / +10%),
     * scaled to the resulting volume level so the user clearly hears how loud/quiet it became.
     */
    public static void playVolumeConfirmationTone(final float newLevel01, final boolean louder) {
        new Thread(() -> {
            final int sr = 22050;
            double f1 = louder ? 660.0 : 587.0;
            double f2 = louder ? 880.0 : 440.0;
            int n1 = (int) (sr * 0.09);
            int n2 = (int) (sr * 0.16);
            short[] pcm = new short[n1 + n2];
            for (int i = 0; i < n1; i++) {
                double t = i / (double) sr;
                double env = Math.min(1.0, i / 80.0) * Math.exp(-t * 10.0);
                pcm[i] = (short) (Math.sin(2.0 * Math.PI * f1 * t) * 18000.0 * env);
            }
            for (int i = 0; i < n2; i++) {
                double t = i / (double) sr;
                double env = Math.min(1.0, i / 80.0) * Math.exp(-t * 11.0);
                pcm[n1 + i] = (short) (Math.sin(2.0 * Math.PI * f2 * t) * 19500.0 * env);
            }
            float gain = Math.max(0.05f, Math.min(1.0f, newLevel01));
            playStaticPcm(pcm, sr, gain);
        }, "VolToneThread").start();
    }

    private static void playStaticPcm(short[] pcm, int sr, float gain) {
        AudioTrack track = null;
        try {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(sr)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(pcm.length * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
            track.write(pcm, 0, pcm.length);
            track.setVolume(gain);
            track.play();
            Thread.sleep((long) ((pcm.length / (double) sr) * 1000.0) + 120L);
        } catch (Exception ignored) {
        } finally {
            if (track != null) {
                try { track.stop(); } catch (Exception ignored) {}
                try { track.release(); } catch (Exception ignored) {}
            }
        }
    }

    public static void ensureAudioStreamVolume(AudioManager am, int deltaPct) {
        if (am == null) return;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int step = Math.max(1, Math.round(max * (Math.abs(deltaPct) / 100f)));
        int next = deltaPct >= 0 ? Math.min(max, cur + step) : Math.max(0, cur - step);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0);
    }
}

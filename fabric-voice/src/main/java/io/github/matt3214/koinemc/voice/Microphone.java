package io.github.matt3214.koinemc.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;

/**
 * Reads the microphone on its own thread and cuts the sound into sentences: stretches of
 * speech louder than the room's background noise, ended by a short pause. Each sentence is
 * handed on as 16 kHz mono samples.
 */
public final class Microphone implements Runnable {
    public static final int RATE = 16000;
    private static final int FRAME = 480;          // 30 ms at 16 kHz
    private static final int PRE_ROLL_FRAMES = 10; // 300 ms kept from before speech starts
    private static final float MIN_THRESHOLD = 0.0035f;

    private final Consumer<float[]> sink;
    private volatile boolean running;
    private volatile String status = "";
    private volatile String deviceName = "";
    /** Smoothed loudness 0..1 for the meter, and whether the gate is open. */
    private volatile float level;
    private volatile boolean speaking;
    private Thread thread;

    public Microphone(Consumer<float[]> sink) { this.sink = sink; }

    public synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this, "KoineVoice-mic");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
        level = 0;
        speaking = false;
    }

    public boolean running() { return running; }
    public String status() { return status; }
    public String deviceName() { return deviceName; }
    public float level() { return level; }
    public boolean speaking() { return speaking; }

    /** Names of every capture device Java can see. */
    public static List<String> devices() {
        List<String> out = new ArrayList<>();
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            Mixer m = AudioSystem.getMixer(info);
            for (Line.Info li : m.getTargetLineInfo()) {
                if (li instanceof DataLine.Info && TargetDataLine.class.isAssignableFrom(li.getLineClass())) {
                    out.add(info.getName());
                    break;
                }
            }
        }
        return out;
    }

    private record Opened(TargetDataLine line, int rate, String name) {}

    private static Opened open(String wanted) throws Exception {
        float[] rates = {RATE, 48000, 44100, 32000};
        List<Mixer.Info> mixers = new ArrayList<>();
        if (wanted != null && !wanted.isBlank()) {
            String w = wanted.toLowerCase();
            for (Mixer.Info info : AudioSystem.getMixerInfo()) {
                if (info.getName().toLowerCase().contains(w)) mixers.add(info);
            }
            if (mixers.isEmpty()) throw new IllegalStateException("no microphone matches \"" + wanted + "\"");
        }
        Exception last = null;
        for (float rate : rates) {
            AudioFormat fmt = new AudioFormat(rate, 16, 1, true, false);
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
            try {
                if (mixers.isEmpty()) {
                    TargetDataLine line = (TargetDataLine) AudioSystem.getLine(info);
                    line.open(fmt, (int) rate / 5 * 2);
                    return new Opened(line, (int) rate, "default");
                }
                for (Mixer.Info mi : mixers) {
                    Mixer m = AudioSystem.getMixer(mi);
                    if (!m.isLineSupported(info)) continue;
                    TargetDataLine line = (TargetDataLine) m.getLine(info);
                    line.open(fmt, (int) rate / 5 * 2);
                    return new Opened(line, (int) rate, mi.getName());
                }
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("microphone does not support 16-bit mono");
    }

    @Override
    public void run() {
        while (running) {
            try {
                capture();
            } catch (Exception e) {
                if (!running) break;
                status = "Microphone: " + e.getMessage();
                KoineVoice.LOG.warn("Microphone error", e);
                level = 0;
                try { Thread.sleep(3000); } catch (InterruptedException ie) { break; }
            }
        }
    }

    private void capture() throws Exception {
        String fake = System.getProperty("koinevoice.fakeMic");
        if (fake != null && !fake.isBlank()) { fakeCapture(fake); return; }
        Opened o = open(VoiceConfig.get().microphone);
        deviceName = o.name();
        status = "";
        KoineVoice.LOG.info("Listening on {} at {} Hz", o.name(), o.rate());
        TargetDataLine line = o.line();
        line.start();
        Resampler rs = new Resampler(o.rate());
        Gate gate = new Gate();
        byte[] buf = new byte[(int) (o.rate() * 0.03) * 2];
        try {
            while (running) {
                int n = line.read(buf, 0, buf.length);
                if (n <= 0) continue;
                float[] in = new float[n / 2];
                for (int i = 0; i < in.length; i++) {
                    in[i] = (short) ((buf[2 * i] & 0xff) | (buf[2 * i + 1] << 8)) / 32768f;
                }
                rs.push(in, gate);
            }
        } finally {
            line.stop();
            line.close();
        }
    }

    /**
     * For testing without a microphone: -Dkoinevoice.fakeMic=a.wav,b.wav plays 16 kHz mono WAV
     * files into the gate in real time (after a 15 s wait), then silence.
     */
    private void fakeCapture(String files) throws Exception {
        deviceName = "test files";
        Gate gate = new Gate();
        Resampler rs = new Resampler(RATE);
        float[] quiet = new float[FRAME];
        java.util.Random noise = new java.util.Random(1);
        for (int i = 0; i < 500 && running; i++) { feedNoise(quiet, noise); rs.push(quiet, gate); Thread.sleep(30); }
        for (String f : files.split(",")) {
            try (javax.sound.sampled.AudioInputStream in = AudioSystem.getAudioInputStream(new java.io.File(f.strip()))) {
                byte[] buf = new byte[FRAME * 2];
                int n;
                while (running && (n = in.readNBytes(buf, 0, buf.length)) > 0) {
                    float[] x = new float[n / 2];
                    for (int i = 0; i < x.length; i++) x[i] = (short) ((buf[2 * i] & 0xff) | (buf[2 * i + 1] << 8)) / 32768f;
                    rs.push(x, gate);
                    Thread.sleep(30);
                }
            }
            for (int i = 0; i < 50 && running; i++) { feedNoise(quiet, noise); rs.push(quiet, gate); Thread.sleep(30); }
        }
        while (running) { feedNoise(quiet, noise); rs.push(quiet, gate); Thread.sleep(30); }
    }

    private static void feedNoise(float[] f, java.util.Random r) {
        for (int i = 0; i < f.length; i++) f[i] = (float) (r.nextGaussian() * 0.0005);
    }

    /** Converts device samples to 16 kHz and feeds 30 ms frames to the gate. */
    private final class Resampler {
        private final double step;
        private double pos;
        private float prev;
        private final float[] frame = new float[FRAME];
        private int fill;

        Resampler(int rate) { step = rate / (double) RATE; }

        void push(float[] in, Gate gate) {
            if (step == 1.0) {
                for (float v : in) add(v, gate);
                return;
            }
            // Linear interpolation, averaging over the step to avoid aliasing.
            while (pos < in.length) {
                int i = (int) pos;
                int j = Math.min(in.length - 1, (int) (pos + step));
                float sum = 0; int c = 0;
                for (int k = i; k <= j; k++) { sum += in[k]; c++; }
                add(c == 0 ? prev : sum / c, gate);
                pos += step;
            }
            pos -= in.length;
            prev = in[in.length - 1];
        }

        private void add(float v, Gate gate) {
            frame[fill++] = v;
            if (fill == FRAME) {
                gate.frame(frame.clone());
                fill = 0;
            }
        }
    }

    /** Energy gate with an adaptive noise floor. */
    private final class Gate {
        private float floor = -1;
        private final ArrayList<float[]> pre = new ArrayList<>();
        private final ArrayList<float[]> cur = new ArrayList<>();
        private boolean inSpeech;
        private int voicedFrames, silentFrames;

        void frame(float[] f) {
            double sum = 0;
            for (float v : f) sum += v * v;
            float rms = (float) Math.sqrt(sum / f.length);
            if (floor < 0) floor = rms;
            // Fall quickly to quieter background, rise slowly so speech doesn't lift it.
            if (rms < floor) floor += (rms - floor) * 0.2f;
            else if (!inSpeech) floor += (rms - floor) * 0.01f;
            else floor += (rms - floor) * 0.001f;

            VoiceConfig c = VoiceConfig.get();
            float threshold = Math.max(floor * (float) c.loudness, MIN_THRESHOLD);
            boolean loud = rms > threshold;
            level = level * 0.7f + Math.min(1f, rms / 0.15f) * 0.3f;

            int pauseFrames = Math.max(1, c.pauseMs / 30);
            int maxFrames = Math.max(10, c.maxSentenceMs / 30);
            if (!inSpeech) {
                pre.add(f);
                if (pre.size() > PRE_ROLL_FRAMES) pre.remove(0);
                if (loud) {
                    inSpeech = true;
                    cur.clear();
                    cur.addAll(pre);
                    pre.clear();
                    voicedFrames = 1;
                    silentFrames = 0;
                }
            } else {
                cur.add(f);
                if (loud) { voicedFrames++; silentFrames = 0; } else silentFrames++;
                if (silentFrames >= pauseFrames || cur.size() >= maxFrames) {
                    if (voicedFrames * 30 >= c.minSpeechMs) emit();
                    inSpeech = false;
                    cur.clear();
                }
            }
            speaking = inSpeech;
        }

        private void emit() {
            // Drop most of the trailing silence but keep a little tail.
            int keep = Math.max(0, cur.size() - Math.max(0, silentFrames - 7));
            float[] out = new float[keep * FRAME];
            for (int i = 0; i < keep; i++) System.arraycopy(cur.get(i), 0, out, i * FRAME, FRAME);
            sink.accept(out);
        }
    }
}

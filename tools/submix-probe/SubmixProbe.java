package io.github.shaonialife.cardeck.diagnostics;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Disposable app_process entry point. Never loaded by CarDeck or its Shizuku service. */
public final class SubmixProbe {
    private static final class AudioContext extends ContextWrapper {
        private final AttributionSource attribution;
        private final String pkg;

        AudioContext(Context base, ProbeConfig config) throws Exception {
            super(base);
            pkg = config.attributionPackage;
            AttributionSource.Builder builder = new AttributionSource.Builder(config.attributionUid)
                    .setPackageName(pkg);
            // Explicit PID for the attribution comparison. Do not swallow reflection errors.
            AttributionSource.Builder.class.getMethod("setPid", int.class)
                    .invoke(builder, Process.myPid());
            attribution = builder.build();
        }

        @Override
        public AttributionSource getAttributionSource() {
            return attribution;
        }

        @Override
        public String getPackageName() {
            return pkg;
        }

        @Override
        public String getOpPackageName() {
            return pkg;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public int getDeviceId() {
            return 0;
        }
    }

    public static void main(String[] args) {
        int result = 1;
        try {
            ProbeConfig config = ProbeConfig.parse(args, Process.myUid());
            // Last-resort bound even for a stuck framework Binder call. Process death closes its
            // native AudioRecord connection. Normal completion always runs release() in finally.
            Thread watchdog = new Thread(() -> {
                try {
                    Thread.sleep(12000);
                    System.err.println("WATCHDOG: probe exceeded 12 seconds; terminating own process");
                    Runtime.getRuntime().halt(124);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "submix-probe-timeout");
            watchdog.setDaemon(true);
            watchdog.start();
            run(config);
            result = 0;
        } catch (Throwable error) {
            System.err.println("PROBE FAILED");
            error.printStackTrace(System.err);
        }
        System.exit(result);
    }

    private static void run(ProbeConfig config) throws Exception {
        System.out.println("BEGIN actualUid=" + Process.myUid() + " pid=" + Process.myPid()
                + " attributionUid=" + config.attributionUid
                + " attributionPackage=" + config.attributionPackage
                + " attributionPid=" + Process.myPid() + " deviceId=0"
                + " source=" + config.source + " sampleRate=" + config.sampleRate
                + " seconds=" + config.seconds);
        System.out.println("SELINUX=" + new String(
                Files.readAllBytes(Paths.get("/proc/self/attr/current")), StandardCharsets.UTF_8).trim());
        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        Context base = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
        AudioContext context = new AudioContext(base, config);
        System.out.println("ATTRIBUTION=" + context.getAttributionSource());
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .setSampleRate(config.sampleRate)
                .build();
        int minimum = AudioRecord.getMinBufferSize(config.sampleRate,
                AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) throw new IllegalStateException("minBufferSize=" + minimum);
        AudioRecord.Builder builder = new AudioRecord.Builder()
                .setAudioSource(config.source)
                .setAudioFormat(format)
                .setBufferSizeInBytes(Math.max(minimum * 4, 16384));
        Method setContext = AudioRecord.Builder.class.getMethod("setContext", Context.class);
        setContext.invoke(builder, context);
        AudioRecord record = null;
        try {
            System.out.println("BUILD minBufferBytes=" + minimum);
            record = builder.build();
            System.out.println("INITIALIZED state=" + record.getState()
                    + " actualRate=" + record.getSampleRate()
                    + " bufferFrames=" + record.getBufferSizeInFrames()
                    + " session=" + record.getAudioSessionId());
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("AudioRecord not initialized");
            }
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("AudioRecord not recording");
            }
            PcmStats stats = new PcmStats();
            short[] pcm = new short[4096];
            long start = SystemClock.elapsedRealtime();
            long end = start + config.seconds * 1000L;
            while (SystemClock.elapsedRealtime() < end) {
                int count = record.read(pcm, 0, pcm.length, AudioRecord.READ_NON_BLOCKING);
                if (count < 0) throw new IllegalStateException("AudioRecord.read=" + count);
                if (count == 0) {
                    Thread.sleep(5);
                } else {
                    stats.add(pcm, count);
                }
            }
            System.out.println("RESULT samples=" + stats.samples + " nonzero=" + stats.nonzero
                    + " peak=" + stats.peak + " rms=" + stats.rms()
                    + " elapsedMs=" + (SystemClock.elapsedRealtime() - start));
            if (stats.samples == 0) throw new IllegalStateException("No PCM samples received");
        } finally {
            if (record != null) {
                try {
                    if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        record.stop();
                    }
                } finally {
                    record.release();
                    System.out.println("RELEASED");
                }
            }
        }
    }
}

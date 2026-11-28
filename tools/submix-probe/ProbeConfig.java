package io.github.shaonialife.cardeck.diagnostics;

/** Standalone diagnostic policy; not linked into the app. */
final class ProbeConfig {
    final int callerUid;
    final int attributionUid;
    final String attributionPackage;
    final int sampleRate;
    final int seconds;
    final int source = 8;

    private ProbeConfig(int callerUid, int attributionUid, String attributionPackage,
            int sampleRate, int seconds) {
        this.callerUid = callerUid;
        this.attributionUid = attributionUid;
        this.attributionPackage = attributionPackage;
        this.sampleRate = sampleRate;
        this.seconds = seconds;
    }

    static ProbeConfig parse(String[] args, int actualUid) {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                    "Usage: root-root|root-shell|shell-shell 48000|44100 seconds(1..5)");
        }
        int caller;
        int attributed;
        String pkg;
        switch (args[0]) {
            case "root-root":
                caller = 0;
                attributed = 0;
                pkg = "root";
                break;
            case "root-shell":
                caller = 0;
                attributed = 2000;
                pkg = "com.android.shell";
                break;
            case "shell-shell":
                caller = 2000;
                attributed = 2000;
                pkg = "com.android.shell";
                break;
            default:
                throw new IllegalArgumentException("Unknown identity mode: " + args[0]);
        }
        if (actualUid != caller) {
            throw new IllegalArgumentException("Requires actual UID " + caller + ", got " + actualUid);
        }
        int rate = Integer.parseInt(args[1]);
        int seconds = Integer.parseInt(args[2]);
        if (rate != 48000 && rate != 44100) {
            throw new IllegalArgumentException("Only 48000 and 44100 Hz permitted");
        }
        if (seconds < 1 || seconds > 5) {
            throw new IllegalArgumentException("Duration must be 1..5 seconds");
        }
        return new ProbeConfig(caller, attributed, pkg, rate, seconds);
    }
}

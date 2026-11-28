package io.github.shaonialife.cardeck.diagnostics;

/** No Android runtime or test dependency required. */
public final class ProbeConfigTest {
    public static void main(String[] args) {
        check("root-root", 0, 0, "root");
        check("root-shell", 0, 2000, "com.android.shell");
        check("shell-shell", 2000, 2000, "com.android.shell");
        rejects(new String[]{"root-root", "48000", "2"}, 2000);
        rejects(new String[]{"root-shell", "48000", "2"}, 2000);
        rejects(new String[]{"shell-shell", "48000", "2"}, 0);
        rejects(new String[]{"mic", "48000", "2"}, 0);
        rejects(new String[]{"root-root", "16000", "2"}, 0);
        rejects(new String[]{"root-root", "48000", "0"}, 0);
        rejects(new String[]{"root-root", "48000", "6"}, 0);
        rejects(new String[]{"root-root"}, 0);
        System.out.println("PASS ProbeConfig: identities, source, rates, duration and UID guards");
    }

    private static void check(String mode, int caller, int attributed, String pkg) {
        for (String rate : new String[]{"44100", "48000"}) {
            ProbeConfig config = ProbeConfig.parse(new String[]{mode, rate, "2"}, caller);
            if (config.callerUid != caller || config.attributionUid != attributed
                    || !config.attributionPackage.equals(pkg) || config.source != 8
                    || config.sampleRate != Integer.parseInt(rate) || config.seconds != 2) {
                throw new AssertionError("wrong policy for " + mode + " at " + rate);
            }
        }
    }

    private static void rejects(String[] args, int uid) {
        try {
            ProbeConfig.parse(args, uid);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("unsafe arguments accepted");
    }
}

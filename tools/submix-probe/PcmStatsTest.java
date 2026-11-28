package io.github.shaonialife.cardeck.diagnostics;

public final class PcmStatsTest {
    public static void main(String[] args) {
        PcmStats stats = new PcmStats();
        if (stats.samples != 0 || stats.rms() != 0) throw new AssertionError("empty stats");
        stats.add(new short[]{0, Short.MIN_VALUE, Short.MAX_VALUE, 0, 1234}, 4);
        if (stats.samples != 4 || stats.nonzero != 2 || stats.peak != 32768) {
            throw new AssertionError("signed PCM peak/count or read length incorrect");
        }
        double expected = Math.sqrt((32768.0 * 32768 + 32767.0 * 32767) / 4);
        if (Math.abs(stats.rms() - expected) > 0.00001) throw new AssertionError("RMS");
        stats.add(new short[]{0, 0}, 2);
        if (stats.samples != 6 || stats.nonzero != 2 || stats.peak != 32768) {
            throw new AssertionError("cumulative stats");
        }
        System.out.println("PASS PcmStats: signed peak, nonzero, RMS, read length and accumulation");
    }
}

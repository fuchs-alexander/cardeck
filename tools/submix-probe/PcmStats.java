package io.github.shaonialife.cardeck.diagnostics;

final class PcmStats {
    long samples;
    long nonzero;
    int peak;
    double squareSum;

    void add(short[] data, int length) {
        for (int i = 0; i < length; i++) {
            int sample = data[i];
            samples++;
            if (sample != 0) nonzero++;
            peak = Math.max(peak, Math.abs(sample));
            squareSum += (double) sample * sample;
        }
    }

    double rms() {
        return samples == 0 ? 0 : Math.sqrt(squareSum / samples);
    }
}

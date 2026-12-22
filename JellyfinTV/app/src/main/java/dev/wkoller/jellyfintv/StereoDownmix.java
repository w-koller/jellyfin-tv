package dev.wkoller.jellyfintv;

import androidx.annotation.OptIn;
import androidx.media3.common.audio.ChannelMixingAudioProcessor;
import androidx.media3.common.audio.ChannelMixingMatrix;
import androidx.media3.common.util.UnstableApi;

/** Folds 1 to 8 channel sound down to stereo without clipping, keeping dialogue (the centre channel) clear. */
@OptIn(markerClass = UnstableApi.class)
final class StereoDownmix {

    static final int MAX_CHANNELS = 8;

    private static final float CENTRE = 0.9f;
    private static final float SURROUND = 0.5f;

    private StereoDownmix() {}

    static ChannelMixingAudioProcessor createProcessor() {
        ChannelMixingAudioProcessor p = new ChannelMixingAudioProcessor();
        // The processor rejects any channel count it has no matrix for, so cover them all.
        for (int ch = 1; ch <= MAX_CHANNELS; ch++) {
            p.putChannelMixingMatrix(new ChannelMixingMatrix(ch, 2, coefficients(ch)));
        }
        return p;
    }

    /**
     * Row per input channel, {left, right} per row. Each output side sums to at most 1, so full-scale input can't clip.
     * The subwoofer channel is left out, as is usual for stereo.
     */
    static float[] coefficients(int channels) {
        float[][] rows;
        switch (channels) {
            case 1: return new float[] { 1f, 1f };
            case 2: return new float[] { 1f, 0f, 0f, 1f }; // identity: the processor switches itself off
            case 3: rows = new float[][] { left(1f), right(1f), both(CENTRE) }; break;
            // 4 channels can be L R + two rears or L R + centre + rear: feed both sides so a centre stays central.
            case 4: rows = new float[][] { left(1f), right(1f), both(SURROUND), both(SURROUND) }; break;
            case 5: rows = new float[][] { left(1f), right(1f), both(CENTRE), left(SURROUND), right(SURROUND) }; break;
            case 6: rows = new float[][] { left(1f), right(1f), both(CENTRE), both(0f), left(SURROUND), right(SURROUND) }; break;
            // 6.1: decoders disagree on the order of the last three channels.
            case 7: rows = new float[][] { left(1f), right(1f), both(CENTRE), both(0f), both(0.3f), both(0.3f), both(0.3f) }; break;
            case 8: rows = new float[][] { left(1f), right(1f), both(CENTRE), both(0f),
                    left(0.4f), right(0.4f), left(0.4f), right(0.4f) }; break;
            default: throw new IllegalArgumentException("Unsupported channel count: " + channels);
        }
        float sum = 0f;
        for (float[] r : rows) sum += r[0];
        float[] out = new float[channels * 2];
        for (int i = 0; i < channels; i++) {
            out[i * 2] = rows[i][0] / sum;
            out[i * 2 + 1] = rows[i][1] / sum;
        }
        return out;
    }

    private static float[] left(float g) { return new float[] { g, 0f }; }
    private static float[] right(float g) { return new float[] { 0f, g }; }
    private static float[] both(float g) { return new float[] { g, g }; }
}

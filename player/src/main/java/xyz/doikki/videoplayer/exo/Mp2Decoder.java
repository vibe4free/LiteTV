package xyz.doikki.videoplayer.exo;

import java.util.Arrays;

/**
 * Clean-room pure-Java decoder for MPEG-1 (ISO/IEC 11172-3) and MPEG-2 LSF (ISO/IEC 13818-3)
 * Audio Layer II (MP2) streams.
 *
 * <p>Outputs interleaved 16-bit signed little-endian PCM ({@value #SAMPLES_PER_FRAME} samples per
 * channel per MP2 frame). Corrupt or truncated frames are rejected safely without throwing.
 * Instances are not thread-safe and should be owned by a single decoder thread.
 */
public final class Mp2Decoder {

    /** Every MPEG-1/2 Layer II frame contains 36 subband samples x 32 subbands = 1152 PCM samples per channel. */
    public static final int SAMPLES_PER_FRAME = 1152;
    private static final int SUBBAND_COUNT = 32;
    private static final int GROUPS_PER_FRAME = 12;
    private static final int SAMPLES_PER_GROUP = 3;
    private static final int MAX_CHANNELS = 2;
    private static final int SYNTH_V_SIZE = 1024;
    private static final int SYNTH_V_MASK = SYNTH_V_SIZE - 1;

    private static final int VERSION_MPEG2_LSF = 2;
    private static final int VERSION_MPEG1 = 3;
    private static final int LAYER_II = 2;

    private static final int MODE_JOINT_STEREO = 1;
    private static final int MODE_MONO = 3;

    // Bitrates in kbps indexed by header bitrate_index (1..14). Index 0 (free) and 15 (forbidden) rejected.
    private static final int[] BITRATES_MPEG1_L2 = {
            0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 0
    };
    private static final int[] BITRATES_MPEG2_LSF_L2 = {
            0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0
    };

    private static final int[] SAMPLE_RATES_MPEG1 = {44100, 48000, 32000};
    private static final int[] SAMPLE_RATES_MPEG2_LSF = {22050, 24000, 16000};

    // Quantizer classes: index 0 = unused; indices 1..17 map to ISO 11172-3 Layer II step counts.
    private static final int[] QUANT_STEPS = {
            0, 3, 5, 7, 9, 15, 31, 63, 127, 255, 511, 1023, 2047, 4095, 8191, 16383, 32767, 65535
    };
    private static final int[] QUANT_BITS = {
            0, 5, 7, 3, 10, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16
    };
    private static final boolean[] QUANT_GROUPED = {
            false, true, true, false, true, false, false, false, false,
            false, false, false, false, false, false, false, false, false
    };

    // Bit allocation index -> quantizer class tables (ISO 11172-3 Table 3-B.2 / ISO 13818-3 Table B.1).
    private static final int[] ALLOC_LOW_16 = {
            0, 1, 3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17
    };
    private static final int[] ALLOC_MID_16 = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 17
    };
    private static final int[] ALLOC_8 = {
            0, 1, 2, 3, 4, 5, 6, 17
    };
    private static final int[] ALLOC_4 = {
            0, 1, 2, 17
    };
    // Table 3-B.2c/d (low bitrate MPEG-1 Layer II): skips 7-level and 65535-level quantizers.
    private static final int[] ALLOC_CD_16 = {
            0, 1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16
    };
    private static final int[] ALLOC_CD_8 = {
            0, 1, 2, 4, 5, 6, 7, 8
    };
    // ISO 13818-3 Table B.1 (MPEG-2 LSF Layer II).
    private static final int[] ALLOC_LSF_16 = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
    };
    private static final int[] ALLOC_LSF_4 = {
            0, 1, 2, 4
    };

    private static final class AllocTable {
        final int sbLimit;
        final int[] nbal;
        final int[][] quantMap;

        AllocTable(int sbLimit, int[] nbal, int[][] quantMap) {
            this.sbLimit = sbLimit;
            this.nbal = nbal;
            this.quantMap = quantMap;
        }
    }

    private static final AllocTable TABLE_A = buildTable(27,
            new int[]{3, 11, 23, 27},
            new int[]{4, 4, 3, 2},
            new int[][]{ALLOC_LOW_16, ALLOC_MID_16, ALLOC_8, ALLOC_4});
    private static final AllocTable TABLE_B = buildTable(30,
            new int[]{3, 11, 23, 30},
            new int[]{4, 4, 3, 2},
            new int[][]{ALLOC_LOW_16, ALLOC_MID_16, ALLOC_8, ALLOC_4});
    private static final AllocTable TABLE_C = buildTable(8,
            new int[]{2, 8},
            new int[]{4, 3},
            new int[][]{ALLOC_CD_16, ALLOC_CD_8});
    private static final AllocTable TABLE_D = buildTable(12,
            new int[]{2, 12},
            new int[]{4, 3},
            new int[][]{ALLOC_CD_16, ALLOC_CD_8});
    private static final AllocTable TABLE_LSF = buildTable(30,
            new int[]{4, 11, 30},
            new int[]{4, 3, 2},
            new int[][]{ALLOC_LSF_16, ALLOC_CD_8, ALLOC_LSF_4});

    // ISO 11172-3 Table 3-B.1 scale factors: 2 * 2^(-i/3) for i = 0..62; index 63 = 0.
    private static final double[] SCALE_FACTORS = new double[64];

    // Synthesis matrixing cosine table M[i][k] = cos((16 + i) * (2*k + 1) * PI / 64).
    private static final double[][] SYNTH_MATRIX = new double[64][SUBBAND_COUNT];

    // ISO 11172-3 Table 3-B.3 synthesis window D[0..511], expanded from the 257 symmetric coefficients.
    private static final int[] ENWINDOW_HALF = {
                0,    -1,    -1,    -1,    -1,    -1,    -1,    -2,
               -2,    -2,    -2,    -3,    -3,    -4,    -4,    -5,
               -5,    -6,    -7,    -7,    -8,    -9,   -10,   -11,
              -13,   -14,   -16,   -17,   -19,   -21,   -24,   -26,
              -29,   -31,   -35,   -38,   -41,   -45,   -49,   -53,
              -58,   -63,   -68,   -73,   -79,   -85,   -91,   -97,
             -104,  -111,  -117,  -125,  -132,  -139,  -147,  -154,
             -161,  -169,  -176,  -183,  -190,  -196,  -202,  -208,
              213,   218,   222,   225,   227,   228,   228,   227,
              224,   221,   215,   208,   200,   189,   177,   163,
              146,   127,   106,    83,    57,    29,    -2,   -36,
              -72,  -111,  -153,  -197,  -244,  -294,  -347,  -401,
             -459,  -519,  -581,  -645,  -711,  -779,  -848,  -919,
             -991, -1064, -1137, -1210, -1283, -1356, -1428, -1498,
            -1567, -1634, -1698, -1759, -1817, -1870, -1919, -1962,
            -2001, -2032, -2057, -2075, -2085, -2087, -2080, -2063,
             2037,  2000,  1952,  1893,  1822,  1739,  1644,  1535,
             1414,  1280,  1131,   970,   794,   605,   402,   185,
              -45,  -288,  -545,  -814, -1095, -1388, -1692, -2006,
            -2330, -2663, -3004, -3351, -3705, -4063, -4425, -4788,
            -5153, -5517, -5879, -6237, -6589, -6935, -7271, -7597,
            -7910, -8209, -8491, -8755, -8998, -9219, -9416, -9585,
            -9727, -9838, -9916, -9959, -9966, -9935, -9863, -9750,
            -9592, -9389, -9139, -8840, -8492, -8092, -7640, -7134,
             6574,  5959,  5288,  4561,  3776,  2935,  2037,  1082,
               70,  -998, -2122, -3300, -4533, -5818, -7154, -8540,
            -9975, -11455, -12980, -14548, -16155, -17799, -19478, -21189,
           -22929, -24694, -26482, -28289, -30112, -31947, -33791, -35640,
           -37489, -39336, -41176, -43006, -44821, -46617, -48390, -50137,
           -51853, -53534, -55178, -56778, -58333, -59838, -61289, -62684,
           -64019, -65290, -66494, -67629, -68692, -69679, -70590, -71420,
           -72169, -72835, -73415, -73908, -74313, -74630, -74856, -74992,
            75038
    };
    private static final double[] SYNTH_WINDOW = new double[512];

    static {
        for (int i = 0; i < 63; i++) {
            SCALE_FACTORS[i] = 2.0 * Math.pow(2.0, -i / 3.0);
        }
        SCALE_FACTORS[63] = 0.0;

        for (int i = 0; i < 64; i++) {
            for (int k = 0; k < SUBBAND_COUNT; k++) {
                SYNTH_MATRIX[i][k] = Math.cos(((16 + i) * (2 * k + 1) * Math.PI) / 64.0);
            }
        }

        // Expand ENWINDOW_HALF (scaled by 2^16) to the 512-tap ISO/IEC 11172-3 Table 3-B.3 window.
        // ENWINDOW_HALF already carries inverted sign on odd 64-element blocks relative to the smooth
        // prototype h[i]; recover h[m] symmetrically, then apply the odd-block sign flip for Table 3-B.3.
        for (int i = 0; i < 512; i++) {
            int mirror = (i <= 256) ? i : (512 - i);
            double h = ENWINDOW_HALF[mirror] / 65536.0;
            if (((mirror >>> 6) & 1) != 0) {
                h = -h;
            }
            SYNTH_WINDOW[i] = (((i >>> 6) & 1) != 0) ? -h : h;
        }
    }

    private static AllocTable buildTable(int sbLimit, int[] ends, int[] nbalGroups, int[][] mapGroups) {
        int[] nbal = new int[sbLimit];
        int[][] quantMap = new int[sbLimit][];
        int start = 0;
        for (int g = 0; g < ends.length; g++) {
            for (int sb = start; sb < ends[g]; sb++) {
                nbal[sb] = nbalGroups[g];
                quantMap[sb] = mapGroups[g];
            }
            start = ends[g];
        }
        return new AllocTable(sbLimit, nbal, quantMap);
    }

    /** Parsed header metadata for a single MPEG-1/2 Layer II frame. */
    public static final class FrameHeader {
        public int version;
        public boolean crcProtected;
        public int bitrateKbps;
        public int sampleRate;
        public int padding;
        public int channelMode;
        public int modeExtension;
        public int channels;
        public int frameSize;
    }

    // Per-instance synthesis filterbank state.
    private final double[][] synthV = new double[MAX_CHANNELS][SYNTH_V_SIZE];
    private final int[] synthOffset = new int[MAX_CHANNELS];

    // Reusable per-frame scratch buffers (single-threaded decoder, zero per-frame allocation).
    private final int[][] allocation = new int[MAX_CHANNELS][SUBBAND_COUNT];
    private final int[][] scfsi = new int[MAX_CHANNELS][SUBBAND_COUNT];
    private final int[][][] scaleFactorIndex = new int[MAX_CHANNELS][SUBBAND_COUNT][3];
    private final double[][][] subbandSamples = new double[MAX_CHANNELS][SAMPLES_PER_GROUP][SUBBAND_COUNT];
    private final double[] matrixOut = new double[64];
    private final int[] groupedCodes = new int[3];
    private final FrameHeader header = new FrameHeader();
    private final BitReader bitReader = new BitReader();

    private int lastSampleRate = 48000;
    private int lastChannelCount = 2;

    /** Resets filterbank history (call on seek, stream switch, or discontinuity). */
    public void reset() {
        for (int ch = 0; ch < MAX_CHANNELS; ch++) {
            Arrays.fill(synthV[ch], 0.0);
            synthOffset[ch] = 0;
        }
    }

    public int getSampleRate() {
        return lastSampleRate;
    }

    public int getChannelCount() {
        return lastChannelCount;
    }

    /**
     * Parses and validates an MPEG-1/2 Layer II header at {@code data[offset]}.
     *
     * @return {@code true} if the bytes form a valid Layer II header, {@code false} otherwise.
     */
    public static boolean parseHeader(byte[] data, int offset, int length, FrameHeader out) {
        if (data == null || offset < 0 || length < 4 || offset + 4 > data.length) {
            return false;
        }
        int h = ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
        if ((h & 0xFFE00000) != 0xFFE00000) {
            return false;
        }
        int version = (h >>> 19) & 0x3;
        if (version != VERSION_MPEG1 && version != VERSION_MPEG2_LSF) {
            return false;
        }
        int layer = (h >>> 17) & 0x3;
        if (layer != LAYER_II) {
            return false;
        }
        int protectionBit = (h >>> 16) & 0x1;
        int bitrateIndex = (h >>> 12) & 0xF;
        if (bitrateIndex == 0 || bitrateIndex == 15) {
            return false;
        }
        int sampleRateIndex = (h >>> 10) & 0x3;
        if (sampleRateIndex == 3) {
            return false;
        }
        int padding = (h >>> 9) & 0x1;
        int channelMode = (h >>> 6) & 0x3;
        int modeExtension = (h >>> 4) & 0x3;

        int bitrateKbps;
        int sampleRate;
        if (version == VERSION_MPEG1) {
            bitrateKbps = BITRATES_MPEG1_L2[bitrateIndex];
            sampleRate = SAMPLE_RATES_MPEG1[sampleRateIndex];
        } else {
            bitrateKbps = BITRATES_MPEG2_LSF_L2[bitrateIndex];
            sampleRate = SAMPLE_RATES_MPEG2_LSF[sampleRateIndex];
        }
        if (bitrateKbps <= 0 || sampleRate <= 0) {
            return false;
        }

        // Layer II always has 1152 samples per frame (1152 / 8 = 144) for both MPEG-1 and MPEG-2 LSF.
        int frameSize = (144000 * bitrateKbps) / sampleRate + padding;
        if (frameSize < 6) {
            return false;
        }

        out.version = version;
        out.crcProtected = (protectionBit == 0);
        out.bitrateKbps = bitrateKbps;
        out.sampleRate = sampleRate;
        out.padding = padding;
        out.channelMode = channelMode;
        out.modeExtension = modeExtension;
        out.channels = (channelMode == MODE_MONO) ? 1 : 2;
        out.frameSize = frameSize;
        return true;
    }

    /**
     * Decodes a single MPEG-1/2 Layer II frame starting at {@code data[offset]}.
     *
     * @param data      input byte array containing the MP2 frame
     * @param offset    start offset of the frame in {@code data}
     * @param length    number of bytes available starting at {@code offset}
     * @param pcmOut    destination array receiving interleaved 16-bit signed PCM samples (short units)
     * @param pcmOffset starting index in {@code pcmOut}
     * @return number of bytes consumed from {@code data} (the frame size) if decoded successfully,
     *     or {@code 0} if the input does not contain a valid complete Layer II frame.
     */
    public int decodeFrame(byte[] data, int offset, int length, short[] pcmOut, int pcmOffset) {
        if (!parseHeader(data, offset, length, header)) {
            return 0;
        }
        if (length < header.frameSize || offset + header.frameSize > data.length) {
            return 0;
        }
        int requiredShorts = SAMPLES_PER_FRAME * header.channels;
        if (pcmOut == null || pcmOffset < 0 || pcmOffset + requiredShorts > pcmOut.length) {
            return 0;
        }

        int payloadStart = offset + 4 + (header.crcProtected ? 2 : 0);
        int frameEnd = offset + header.frameSize;
        if (payloadStart >= frameEnd) {
            return 0;
        }

        AllocTable table = selectAllocTable(header);
        int sbLimit = table.sbLimit;
        int channels = header.channels;
        int bound = (header.channelMode == MODE_JOINT_STEREO)
                ? Math.min((header.modeExtension + 1) * 4, sbLimit)
                : sbLimit;

        bitReader.reset(data, payloadStart, frameEnd);

        // 1. Read bit allocation indices.
        for (int sb = 0; sb < sbLimit; sb++) {
            int nbal = table.nbal[sb];
            int[] quantMap = table.quantMap[sb];
            if (sb < bound) {
                for (int ch = 0; ch < channels; ch++) {
                    int idx = bitReader.readBits(nbal);
                    if (idx < 0) {
                        return 0;
                    }
                    allocation[ch][sb] = quantMap[idx];
                }
            } else {
                int idx = bitReader.readBits(nbal);
                if (idx < 0) {
                    return 0;
                }
                int q = quantMap[idx];
                allocation[0][sb] = q;
                if (channels > 1) {
                    allocation[1][sb] = q;
                }
            }
        }
        for (int ch = 0; ch < channels; ch++) {
            for (int sb = sbLimit; sb < SUBBAND_COUNT; sb++) {
                allocation[ch][sb] = 0;
            }
        }

        // 2. Read SCFSI (2 bits per allocated subband per channel).
        for (int sb = 0; sb < sbLimit; sb++) {
            for (int ch = 0; ch < channels; ch++) {
                if (allocation[ch][sb] != 0) {
                    int s = bitReader.readBits(2);
                    if (s < 0) {
                        return 0;
                    }
                    scfsi[ch][sb] = s;
                }
            }
        }

        // 3. Read 6-bit scale factors according to SCFSI.
        for (int sb = 0; sb < sbLimit; sb++) {
            for (int ch = 0; ch < channels; ch++) {
                if (allocation[ch][sb] == 0) {
                    continue;
                }
                int sf0;
                int sf1;
                int sf2;
                switch (scfsi[ch][sb]) {
                    case 0:
                        sf0 = bitReader.readBits(6);
                        sf1 = bitReader.readBits(6);
                        sf2 = bitReader.readBits(6);
                        break;
                    case 1:
                        sf0 = bitReader.readBits(6);
                        sf1 = sf0;
                        sf2 = bitReader.readBits(6);
                        break;
                    case 2:
                        sf0 = bitReader.readBits(6);
                        sf1 = sf0;
                        sf2 = sf0;
                        break;
                    case 3:
                        sf0 = bitReader.readBits(6);
                        sf1 = bitReader.readBits(6);
                        sf2 = sf1;
                        break;
                    default:
                        return 0;
                }
                if (sf0 < 0 || sf1 < 0 || sf2 < 0) {
                    return 0;
                }
                scaleFactorIndex[ch][sb][0] = sf0;
                scaleFactorIndex[ch][sb][1] = sf1;
                scaleFactorIndex[ch][sb][2] = sf2;
            }
        }

        // 4. Decode 12 groups of 3 subband samples and run the 32-band synthesis filterbank.
        int outPos = pcmOffset;
        for (int gr = 0; gr < GROUPS_PER_FRAME; gr++) {
            int sfPart = gr / 4;

            for (int sb = 0; sb < sbLimit; sb++) {
                if (sb < bound) {
                    for (int ch = 0; ch < channels; ch++) {
                        int qClass = allocation[ch][sb];
                        if (qClass == 0) {
                            subbandSamples[ch][0][sb] = 0.0;
                            subbandSamples[ch][1][sb] = 0.0;
                            subbandSamples[ch][2][sb] = 0.0;
                            continue;
                        }
                        if (!readQuantizedTriplet(qClass, groupedCodes)) {
                            return 0;
                        }
                        double nsteps = QUANT_STEPS[qClass];
                        double sf = SCALE_FACTORS[scaleFactorIndex[ch][sb][sfPart]];
                        for (int s = 0; s < SAMPLES_PER_GROUP; s++) {
                            double requant = (2.0 * groupedCodes[s] + 1.0 - nsteps) / nsteps;
                            subbandSamples[ch][s][sb] = requant * sf;
                        }
                    }
                } else {
                    // Intensity stereo: shared quantized samples, per-channel scale factors.
                    int qClass = allocation[0][sb];
                    if (qClass == 0) {
                        for (int ch = 0; ch < channels; ch++) {
                            subbandSamples[ch][0][sb] = 0.0;
                            subbandSamples[ch][1][sb] = 0.0;
                            subbandSamples[ch][2][sb] = 0.0;
                        }
                        continue;
                    }
                    if (!readQuantizedTriplet(qClass, groupedCodes)) {
                        return 0;
                    }
                    double nsteps = QUANT_STEPS[qClass];
                    double sf0 = SCALE_FACTORS[scaleFactorIndex[0][sb][sfPart]];
                    double sf1 = channels > 1 ? SCALE_FACTORS[scaleFactorIndex[1][sb][sfPart]] : 0.0;
                    for (int s = 0; s < SAMPLES_PER_GROUP; s++) {
                        double requant = (2.0 * groupedCodes[s] + 1.0 - nsteps) / nsteps;
                        subbandSamples[0][s][sb] = requant * sf0;
                        if (channels > 1) {
                            subbandSamples[1][s][sb] = requant * sf1;
                        }
                    }
                }
            }
            for (int ch = 0; ch < channels; ch++) {
                for (int sb = sbLimit; sb < SUBBAND_COUNT; sb++) {
                    subbandSamples[ch][0][sb] = 0.0;
                    subbandSamples[ch][1][sb] = 0.0;
                    subbandSamples[ch][2][sb] = 0.0;
                }
            }

            for (int s = 0; s < SAMPLES_PER_GROUP; s++) {
                for (int ch = 0; ch < channels; ch++) {
                    synthesizeSubbandSample(ch, subbandSamples[ch][s], pcmOut, outPos + ch, channels);
                }
                outPos += SUBBAND_COUNT * channels;
            }
        }

        lastSampleRate = header.sampleRate;
        lastChannelCount = channels;
        return header.frameSize;
    }

    /**
     * Decodes a single frame and writes interleaved 16-bit signed little-endian PCM bytes directly
     * into {@code pcmBytes}.
     */
    public int decodeFrameBytes(byte[] data, int offset, int length, byte[] pcmBytes, int outOffset,
                                short[] scratchPcm) {
        int consumed = decodeFrame(data, offset, length, scratchPcm, 0);
        if (consumed <= 0) {
            return 0;
        }
        int totalShorts = SAMPLES_PER_FRAME * lastChannelCount;
        int outPos = outOffset;
        for (int i = 0; i < totalShorts; i++) {
            int sample = scratchPcm[i];
            pcmBytes[outPos++] = (byte) (sample & 0xFF);
            pcmBytes[outPos++] = (byte) ((sample >>> 8) & 0xFF);
        }
        return consumed;
    }

    private boolean readQuantizedTriplet(int qClass, int[] out) {
        int bits = QUANT_BITS[qClass];
        if (QUANT_GROUPED[qClass]) {
            int code = bitReader.readBits(bits);
            if (code < 0) {
                return false;
            }
            int nsteps = QUANT_STEPS[qClass];
            out[0] = code % nsteps;
            code /= nsteps;
            out[1] = code % nsteps;
            code /= nsteps;
            out[2] = code % nsteps;
            return true;
        }
        int c0 = bitReader.readBits(bits);
        int c1 = bitReader.readBits(bits);
        int c2 = bitReader.readBits(bits);
        if (c0 < 0 || c1 < 0 || c2 < 0) {
            return false;
        }
        out[0] = c0;
        out[1] = c1;
        out[2] = c2;
        return true;
    }

    private void synthesizeSubbandSample(int ch, double[] samples, short[] pcmOut, int outStart, int stride) {
        double[] v = synthV[ch];
        int offset = (synthOffset[ch] - 64) & SYNTH_V_MASK;
        synthOffset[ch] = offset;

        for (int i = 0; i < 64; i++) {
            double[] row = SYNTH_MATRIX[i];
            double sum = 0.0;
            for (int k = 0; k < SUBBAND_COUNT; k++) {
                sum += row[k] * samples[k];
            }
            matrixOut[i] = sum;
        }
        System.arraycopy(matrixOut, 0, v, offset, 64);

        for (int j = 0; j < SUBBAND_COUNT; j++) {
            double acc = 0.0;
            for (int i = 0; i < 8; i++) {
                int vBase = offset + i * 128;
                int wBase = i * 64;
                acc += v[(vBase + j) & SYNTH_V_MASK] * SYNTH_WINDOW[wBase + j];
                acc += v[(vBase + 96 + j) & SYNTH_V_MASK] * SYNTH_WINDOW[wBase + 32 + j];
            }
            int sample = (int) Math.round(acc * 32768.0);
            if (sample > 32767) {
                sample = 32767;
            } else if (sample < -32768) {
                sample = -32768;
            }
            pcmOut[outStart + j * stride] = (short) sample;
        }
    }

    private static AllocTable selectAllocTable(FrameHeader h) {
        if (h.version == VERSION_MPEG2_LSF) {
            return TABLE_LSF;
        }
        int bitratePerChannel = (h.channelMode == MODE_MONO) ? h.bitrateKbps : (h.bitrateKbps / 2);
        if (bitratePerChannel >= 56 && bitratePerChannel <= 80) {
            return TABLE_A;
        }
        if (bitratePerChannel >= 96) {
            return (h.sampleRate == 48000) ? TABLE_A : TABLE_B;
        }
        return (h.sampleRate == 32000) ? TABLE_D : TABLE_C;
    }

    /** Bounds-checked MSB-first bit reader over a byte array slice. */
    private static final class BitReader {
        private byte[] data;
        private int bytePos;
        private int endPos;
        private int bitOffset; // bits already consumed from current byte (0..7)

        void reset(byte[] data, int start, int end) {
            this.data = data;
            this.bytePos = start;
            this.endPos = end;
            this.bitOffset = 0;
        }

        int readBits(int count) {
            if (count == 0) {
                return 0;
            }
            int remaining = (endPos - bytePos) * 8 - bitOffset;
            if (count > remaining) {
                return -1;
            }
            int result = 0;
            int need = count;
            while (need > 0) {
                int avail = 8 - bitOffset;
                int take = Math.min(avail, need);
                int shift = avail - take;
                int mask = (1 << take) - 1;
                int bits = ((data[bytePos] & 0xFF) >>> shift) & mask;
                result = (result << take) | bits;
                bitOffset += take;
                if (bitOffset == 8) {
                    bitOffset = 0;
                    bytePos++;
                }
                need -= take;
            }
            return result;
        }
    }
}

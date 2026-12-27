package xyz.doikki.videoplayer.exo;

import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.SimpleDecoder;
import androidx.media3.decoder.SimpleDecoderOutputBuffer;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Media3 {@link SimpleDecoder} wrapping {@link Mp2Decoder} to decode MPEG-1/2 Audio Layer II
 * frames into interleaved 16-bit signed little-endian PCM buffers.
 */
public final class Mp2AudioDecoder
        extends SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, Mp2DecoderException> {

    private static final int NUM_BUFFERS = 16;
    private static final int INITIAL_INPUT_BUFFER_SIZE = 4096;
    private static final int MAX_CHANNELS = 2;
    private static final int MAX_FRAME_PCM_SHORTS = Mp2Decoder.SAMPLES_PER_FRAME * MAX_CHANNELS;
    private static final int MAX_FRAME_PCM_BYTES = MAX_FRAME_PCM_SHORTS * 2;

    private final Mp2Decoder mp2Decoder = new Mp2Decoder();
    private final Mp2Decoder.FrameHeader scanHeader = new Mp2Decoder.FrameHeader();
    private final short[] framePcmShorts = new short[MAX_FRAME_PCM_SHORTS];
    private final byte[] framePcmBytes = new byte[MAX_FRAME_PCM_BYTES];
    private final ByteArrayOutputStream multiFrameOut = new ByteArrayOutputStream(MAX_FRAME_PCM_BYTES);
    private byte[] inputScratch = new byte[INITIAL_INPUT_BUFFER_SIZE];

    private volatile int sampleRate;
    private volatile int channelCount;

    public Mp2AudioDecoder(@Nullable Format format) {
        super(new DecoderInputBuffer[NUM_BUFFERS], new SimpleDecoderOutputBuffer[NUM_BUFFERS]);
        setInitialInputBufferSize(INITIAL_INPUT_BUFFER_SIZE);
        if (format != null) {
            this.sampleRate = format.sampleRate != Format.NO_VALUE ? format.sampleRate : 48000;
            this.channelCount = format.channelCount != Format.NO_VALUE ? format.channelCount : 2;
        } else {
            this.sampleRate = 48000;
            this.channelCount = 2;
        }
    }

    @Override
    public String getName() {
        return "LiteTvMp2AudioDecoder";
    }

    public int getSampleRate() {
        return sampleRate;
    }

    public int getChannelCount() {
        return channelCount;
    }

    @Override
    protected DecoderInputBuffer createInputBuffer() {
        return new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL);
    }

    @Override
    protected SimpleDecoderOutputBuffer createOutputBuffer() {
        return new SimpleDecoderOutputBuffer(this::releaseOutputBuffer);
    }

    @Override
    protected Mp2DecoderException createUnexpectedDecodeException(Throwable error) {
        return new Mp2DecoderException("Unexpected MP2 decode error", error);
    }

    @Nullable
    @Override
    protected Mp2DecoderException decode(
            DecoderInputBuffer inputBuffer,
            SimpleDecoderOutputBuffer outputBuffer,
            boolean reset) {
        if (reset) {
            mp2Decoder.reset();
        }
        ByteBuffer inputData = inputBuffer.data;
        if (inputData == null || !inputData.hasRemaining()) {
            outputBuffer.shouldBeSkipped = true;
            return null;
        }

        int size = inputData.remaining();
        if (inputScratch.length < size) {
            inputScratch = new byte[size];
        }
        int originalPos = inputData.position();
        inputData.get(inputScratch, 0, size);
        inputData.position(originalPos);

        // Fast path: single clean MP2 frame at offset 0.
        if (Mp2Decoder.parseHeader(inputScratch, 0, size, scanHeader)
                && scanHeader.frameSize == size) {
            int consumed = mp2Decoder.decodeFrameBytes(
                    inputScratch, 0, size, framePcmBytes, 0, framePcmShorts);
            if (consumed <= 0) {
                outputBuffer.shouldBeSkipped = true;
                return null;
            }
            sampleRate = mp2Decoder.getSampleRate();
            channelCount = mp2Decoder.getChannelCount();
            int pcmBytes = Mp2Decoder.SAMPLES_PER_FRAME * channelCount * 2;
            ByteBuffer out = outputBuffer.init(inputBuffer.timeUs, pcmBytes);
            out.order(ByteOrder.LITTLE_ENDIAN);
            out.put(framePcmBytes, 0, pcmBytes);
            out.flip();
            return null;
        }

        // General path: handle concatenated frames, leading junk, or trailing padding.
        multiFrameOut.reset();
        int offset = 0;
        int decodedFrames = 0;
        while (offset + 4 <= size) {
            int remaining = size - offset;
            if (!Mp2Decoder.parseHeader(inputScratch, offset, remaining, scanHeader)
                    || scanHeader.frameSize > remaining) {
                offset++;
                continue;
            }
            int consumed = mp2Decoder.decodeFrameBytes(
                    inputScratch, offset, remaining, framePcmBytes, 0, framePcmShorts);
            if (consumed <= 0) {
                offset++;
                continue;
            }
            sampleRate = mp2Decoder.getSampleRate();
            channelCount = mp2Decoder.getChannelCount();
            int pcmBytes = Mp2Decoder.SAMPLES_PER_FRAME * channelCount * 2;
            multiFrameOut.write(framePcmBytes, 0, pcmBytes);
            decodedFrames++;
            offset += consumed;
        }

        if (decodedFrames == 0 || multiFrameOut.size() == 0) {
            outputBuffer.shouldBeSkipped = true;
            return null;
        }

        int totalBytes = multiFrameOut.size();
        ByteBuffer out = outputBuffer.init(inputBuffer.timeUs, totalBytes);
        out.order(ByteOrder.LITTLE_ENDIAN);
        out.put(multiFrameOut.toByteArray());
        out.flip();
        return null;
    }
}

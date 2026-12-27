package com.cabletv.player.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.DrmInitData;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.SimpleDecoderOutputBuffer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.RenderersFactory;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import androidx.media3.exoplayer.metadata.MetadataOutput;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import xyz.doikki.videoplayer.exo.ExoMediaPlayer;
import xyz.doikki.videoplayer.exo.Mp2AudioDecoder;
import xyz.doikki.videoplayer.exo.Mp2AudioRenderer;
import xyz.doikki.videoplayer.exo.Mp2Decoder;

/**
 * Offline unit tests for the pure-Java MPEG-1/2 Audio Layer II decoder, Media3 renderer, and
 * {@link ExoMediaPlayer#createRenderersFactory(Context)} wiring (issue #17).
 *
 * <p>Fixtures under {@code src/test/resources/mp2/} are pre-generated with {@code ffmpeg} so CI
 * runs completely offline without {@code ffmpeg} or LAN access.
 */
@RunWith(RobolectricTestRunner.class)
public class Mp2AudioDecoderTest {

    private static final double MIN_SNR_DB = 45.0;

    @Test
    public void mpeg1_48kHz_stereo_matchesFfmpegAndDominantFrequencies() throws Exception {
        DecodeResult decoded = decodeResource("mp2/m1_48k_stereo.mp2");
        short[] ref = readPcmResource("mp2/m1_48k_stereo.ref.pcm");

        assertEquals(48000, decoded.sampleRate);
        assertEquals(2, decoded.channels);
        assertTrue("expected multiple decoded frames", decoded.frameCount >= 8);
        assertEquals("PCM sample count must match ffmpeg reference", ref.length, decoded.samples.length);

        double snr = computeSnrDb(ref, decoded.samples, 0);
        System.out.printf("m1_48k_stereo: frames=%d samples=%d SNR=%.2f dB%n",
                decoded.frameCount, decoded.samples.length, snr);
        assertTrue("SNR too low for m1_48k_stereo: " + snr + " dB", snr > MIN_SNR_DB);

        // Verify independent L (1000 Hz) and R (440 Hz) channels via DFT peak check.
        double leftPeakHz = dominantFrequencyHz(decoded.samples, 0, 2, 48000);
        double rightPeakHz = dominantFrequencyHz(decoded.samples, 1, 2, 48000);
        assertTrue("expected ~1000 Hz on left channel, got " + leftPeakHz,
                Math.abs(leftPeakHz - 1000.0) < 25.0);
        assertTrue("expected ~440 Hz on right channel, got " + rightPeakHz,
                Math.abs(rightPeakHz - 440.0) < 25.0);
    }

    @Test
    public void mpeg1_44k1_128k_stereo_matchesFfmpeg() throws Exception {
        DecodeResult decoded = decodeResource("mp2/m1_44k1_128k_stereo.mp2");
        short[] ref = readPcmResource("mp2/m1_44k1_128k_stereo.ref.pcm");

        assertEquals(44100, decoded.sampleRate);
        assertEquals(2, decoded.channels);
        assertEquals(ref.length, decoded.samples.length);

        double snr = computeSnrDb(ref, decoded.samples, 0);
        System.out.printf("m1_44k1_128k_stereo: frames=%d samples=%d SNR=%.2f dB%n",
                decoded.frameCount, decoded.samples.length, snr);
        assertTrue("SNR too low for m1_44k1_128k_stereo: " + snr + " dB", snr > MIN_SNR_DB);
    }

    @Test
    public void mpeg1_48kHz_48k_mono_tableC_matchesFfmpeg() throws Exception {
        DecodeResult decoded = decodeResource("mp2/m1_48k_48k_mono.mp2");
        short[] ref = readPcmResource("mp2/m1_48k_48k_mono.ref.pcm");

        assertEquals(48000, decoded.sampleRate);
        assertEquals(1, decoded.channels);
        assertEquals(ref.length, decoded.samples.length);

        double snr = computeSnrDb(ref, decoded.samples, 0);
        System.out.printf("m1_48k_48k_mono: frames=%d samples=%d SNR=%.2f dB%n",
                decoded.frameCount, decoded.samples.length, snr);
        assertTrue("SNR too low for m1_48k_48k_mono: " + snr + " dB", snr > MIN_SNR_DB);
    }

    @Test
    public void mpeg1_32kHz_48k_mono_tableD_matchesFfmpeg() throws Exception {
        DecodeResult decoded = decodeResource("mp2/m1_32k_48k_mono.mp2");
        short[] ref = readPcmResource("mp2/m1_32k_48k_mono.ref.pcm");

        assertEquals(32000, decoded.sampleRate);
        assertEquals(1, decoded.channels);
        assertEquals(ref.length, decoded.samples.length);

        double snr = computeSnrDb(ref, decoded.samples, 0);
        System.out.printf("m1_32k_48k_mono: frames=%d samples=%d SNR=%.2f dB%n",
                decoded.frameCount, decoded.samples.length, snr);
        assertTrue("SNR too low for m1_32k_48k_mono: " + snr + " dB", snr > MIN_SNR_DB);
    }

    @Test
    public void mpeg2_lsf_24kHz_stereo_and_mono_matchFfmpeg() throws Exception {
        DecodeResult stereo = decodeResource("mp2/m2_24k_stereo.mp2");
        short[] stereoRef = readPcmResource("mp2/m2_24k_stereo.ref.pcm");
        assertEquals(24000, stereo.sampleRate);
        assertEquals(2, stereo.channels);
        assertEquals(stereoRef.length, stereo.samples.length);
        double snrStereo = computeSnrDb(stereoRef, stereo.samples, 0);
        System.out.printf("m2_24k_stereo: frames=%d samples=%d SNR=%.2f dB%n",
                stereo.frameCount, stereo.samples.length, snrStereo);
        assertTrue("SNR too low for m2_24k_stereo: " + snrStereo + " dB", snrStereo > MIN_SNR_DB);

        DecodeResult mono = decodeResource("mp2/m2_24k_mono.mp2");
        short[] monoRef = readPcmResource("mp2/m2_24k_mono.ref.pcm");
        assertEquals(24000, mono.sampleRate);
        assertEquals(1, mono.channels);
        assertEquals(monoRef.length, mono.samples.length);
        double snrMono = computeSnrDb(monoRef, mono.samples, 0);
        System.out.printf("m2_24k_mono: frames=%d samples=%d SNR=%.2f dB%n",
                mono.frameCount, mono.samples.length, snrMono);
        assertTrue("SNR too low for m2_24k_mono: " + snrMono + " dB", snrMono > MIN_SNR_DB);
    }

    @Test
    public void realCctv1Sample_matchesFfmpeg() throws Exception {
        DecodeResult decoded = decodeResource("mp2/cctv1_sample.mp2");
        short[] ref = readPcmResource("mp2/cctv1_sample.ref.pcm");

        assertEquals(48000, decoded.sampleRate);
        assertEquals(2, decoded.channels);
        assertTrue("expected real CCTV1 frames", decoded.frameCount >= 5);
        assertEquals(ref.length, decoded.samples.length);

        double snr = computeSnrDb(ref, decoded.samples, 0);
        System.out.printf("cctv1_sample: frames=%d samples=%d SNR=%.2f dB%n",
                decoded.frameCount, decoded.samples.length, snr);
        assertTrue("SNR too low for cctv1_sample: " + snr + " dB", snr > MIN_SNR_DB);
    }

    @Test
    public void jointStereo_intensityBound_decodesDistinctChannelsSafely() {
        // Construct a minimal valid MPEG-1 48 kHz 256 kbps Joint Stereo (mode=1, mode_ext=0 -> bound=4)
        // frame: header (0xFF 0xFD 0xC4 0x40 = v1, L2, no CRC, 256kbps, 48kHz, pad=0, jstereo, bound=4).
        int frameSize = 768;
        byte[] frame = new byte[frameSize];
        frame[0] = (byte) 0xFF;
        frame[1] = (byte) 0xFD;
        frame[2] = (byte) 0xC4;
        frame[3] = (byte) 0x40;
        // Allocate subband 4 (above intensity bound=4):
        // sb 0..3: 4 bits each per channel (0 = unallocated) -> 32 bits (bytes 4..7 = 0).
        // sb 4 (shared): 4 bits = 2 (5-level grouped, 7 bits/group).
        frame[8] = (byte) 0x20;
        // SCFSI for sb 4 ch0 (2 bits = 2, 1 sf) and ch1 (2 bits = 2, 1 sf) -> next 4 bits = 1010 -> 0xA.
        // Remaining bytes are zero (valid scale factor 0 and quantized code 0).
        // Put non-zero scale factor index for ch0 (sf=3 -> 1.0) vs ch1 (sf=12 -> 0.125) to verify
        // intensity stereo applies per-channel scale factors above bound.
        // Bit layout starting at byte 4 (bit 0):
        //   alloc: sb0..3 (32 bits) + sb4..10 (7*4=28 bits) + sb11..22 (12*3=36 bits) + sb23..26 (4*2=8 bits)
        //   Wait: sb0..3 are below bound (2 ch each = 32 bits), sb4..26 are shared (1 ch):
        //   sb4..10 = 7*4 = 28 bits, sb11..22 = 12*3 = 36 bits, sb23..26 = 4*2 = 8 bits -> total alloc = 104 bits.
        int bitPos = 4 * 8;
        // sb 0..3 (both channels) = 0
        bitPos += 32;
        // sb 4 = 2 (5-level grouped)
        writeBits(frame, bitPos, 4, 2);
        bitPos += 104 - 32;
        // SCFSI for sb4 ch0 = 2 (single SF), ch1 = 2 (single SF)
        writeBits(frame, bitPos, 2, 2);
        bitPos += 2;
        writeBits(frame, bitPos, 2, 2);
        bitPos += 2;
        // Scale factors: ch0 = 3 (1.0), ch1 = 15 (0.0625)
        writeBits(frame, bitPos, 6, 3);
        bitPos += 6;
        writeBits(frame, bitPos, 6, 15);
        bitPos += 6;
        // 12 groups of 7-bit grouped code for 5-level quantizer: code = 0 -> (-4/5, -4/5, -4/5) (non-zero!).

        Mp2Decoder decoder = new Mp2Decoder();
        short[] pcm = new short[Mp2Decoder.SAMPLES_PER_FRAME * 2];
        int consumed = decoder.decodeFrame(frame, 0, frame.length, pcm, 0);
        assertEquals(frameSize, consumed);
        assertEquals(48000, decoder.getSampleRate());
        assertEquals(2, decoder.getChannelCount());

        double energyL = 0.0;
        double energyR = 0.0;
        for (int i = 0; i < pcm.length; i += 2) {
            energyL += (double) pcm[i] * pcm[i];
            energyR += (double) pcm[i + 1] * pcm[i + 1];
        }
        assertTrue("expected non-zero left energy in intensity stereo", energyL > 1e5);
        assertTrue("expected non-zero right energy in intensity stereo", energyR > 1e3);
        assertTrue("left channel (sf=3) must be much louder than right (sf=15)",
                energyL > energyR * 50.0);
    }

    @Test
    public void corruptTruncatedGarbageAndMp3Inputs_doNotCrash() throws Exception {
        Mp2Decoder decoder = new Mp2Decoder();
        short[] pcm = new short[Mp2Decoder.SAMPLES_PER_FRAME * 2];

        assertEquals(0, decoder.decodeFrame(null, 0, 0, pcm, 0));
        assertEquals(0, decoder.decodeFrame(new byte[0], 0, 0, pcm, 0));
        assertEquals(0, decoder.decodeFrame(new byte[]{0x00, 0x01, 0x02}, 0, 3, pcm, 0));

        // Random garbage bytes.
        byte[] garbage = new byte[1024];
        for (int i = 0; i < garbage.length; i++) {
            garbage[i] = (byte) ((i * 73 + 19) & 0xFF);
        }
        assertEquals(0, decoder.decodeFrame(garbage, 0, garbage.length, pcm, 0));

        // Truncated valid frame.
        byte[] valid = readBytesResource("mp2/m1_48k_stereo.mp2");
        assertEquals(0, decoder.decodeFrame(valid, 0, 100, pcm, 0));

        // MP3 (Layer III) frame must be rejected cleanly.
        byte[] mp3 = readBytesResource("mp2/not_mp2_layer3.mp3");
        int offset = 0;
        while (offset + 4 <= mp3.length) {
            assertEquals("MP3 Layer III must not be decoded by Mp2Decoder",
                    0, decoder.decodeFrame(mp3, offset, mp3.length - offset, pcm, 0));
            offset++;
        }
    }

    @Test
    public void mp2AudioDecoder_handlesConcatenatedFramesAndReset() throws Exception {
        byte[] stream = readBytesResource("mp2/m1_48k_stereo.mp2");
        Mp2Decoder.FrameHeader h = new Mp2Decoder.FrameHeader();
        assertTrue(Mp2Decoder.parseHeader(stream, 0, stream.length, h));
        int twoFramesLen = h.frameSize * 2;
        byte[] twoFramesPlusJunk = new byte[twoFramesLen + 17];
        System.arraycopy(stream, 0, twoFramesPlusJunk, 0, twoFramesLen);

        Mp2AudioDecoder decoder = new Mp2AudioDecoder(
                new Format.Builder()
                        .setSampleMimeType(MimeTypes.AUDIO_MPEG_L2)
                        .setSampleRate(48000)
                        .setChannelCount(2)
                        .build());
        try {
            DecoderInputBuffer in = decoder.dequeueInputBuffer();
            assertNotNull(in);
            in.ensureSpaceForWrite(twoFramesPlusJunk.length);
            in.data.put(twoFramesPlusJunk);
            in.data.flip();
            in.timeUs = 123_456L;
            decoder.queueInputBuffer(in);

            SimpleDecoderOutputBuffer out = waitForOutputBuffer(decoder);
            assertNotNull(out);
            assertEquals(123_456L, out.timeUs);
            assertEquals(Mp2Decoder.SAMPLES_PER_FRAME * 2 * 2 * 2, out.data.remaining());
            out.release();

            decoder.flush();
            assertEquals(48000, decoder.getSampleRate());
            assertEquals(2, decoder.getChannelCount());
        } finally {
            decoder.release();
        }
    }

    @Test
    public void mp2AudioRenderer_supportsOnlyUnencryptedMpegL2() {
        Context context = RuntimeEnvironment.getApplication();
        AudioSink audioSink = new DefaultAudioSink.Builder(context).build();
        Mp2AudioRenderer renderer = new Mp2AudioRenderer(null, null, audioSink);

        Format mp2 = new Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_MPEG_L2)
                .setSampleRate(48000)
                .setChannelCount(2)
                .build();
        Format mp2NoMeta = new Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_MPEG_L2)
                .build();
        Format aac = new Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setSampleRate(48000)
                .setChannelCount(2)
                .build();
        Format mp3 = new Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_MPEG)
                .setSampleRate(44100)
                .setChannelCount(2)
                .build();
        Format encryptedMp2 = new Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_MPEG_L2)
                .setSampleRate(48000)
                .setChannelCount(2)
                .setCryptoType(C.CRYPTO_TYPE_FRAMEWORK)
                .setDrmInitData(new DrmInitData())
                .build();

        assertEquals(C.FORMAT_HANDLED,
                RendererCapabilities.getFormatSupport(renderer.supportsFormat(mp2)));
        assertEquals(C.FORMAT_HANDLED,
                RendererCapabilities.getFormatSupport(renderer.supportsFormat(mp2NoMeta)));
        assertEquals(C.FORMAT_UNSUPPORTED_TYPE,
                RendererCapabilities.getFormatSupport(renderer.supportsFormat(aac)));
        assertEquals(C.FORMAT_UNSUPPORTED_TYPE,
                RendererCapabilities.getFormatSupport(renderer.supportsFormat(mp3)));
        assertFalse(RendererCapabilities.getFormatSupport(renderer.supportsFormat(encryptedMp2))
                == C.FORMAT_HANDLED);
    }

    @Test
    public void exoMediaPlayerRenderersFactory_placesMp2RendererBeforeMediaCodecAudioRenderer() {
        Context context = RuntimeEnvironment.getApplication();
        RenderersFactory factory = ExoMediaPlayer.createRenderersFactory(context);
        Handler handler = new Handler(Looper.getMainLooper());
        Renderer[] renderers = factory.createRenderers(
                handler,
                new VideoRendererEventListener() {},
                new AudioRendererEventListener() {},
                cues -> {},
                metadata -> {});

        int mp2Index = -1;
        int mediaCodecAudioIndex = -1;
        for (int i = 0; i < renderers.length; i++) {
            if (renderers[i] instanceof Mp2AudioRenderer && mp2Index < 0) {
                mp2Index = i;
            } else if (renderers[i] instanceof MediaCodecAudioRenderer && mediaCodecAudioIndex < 0) {
                mediaCodecAudioIndex = i;
            }
        }
        assertTrue("Mp2AudioRenderer must be registered", mp2Index >= 0);
        assertTrue("MediaCodecAudioRenderer must be registered", mediaCodecAudioIndex >= 0);
        assertTrue("Mp2AudioRenderer must precede MediaCodecAudioRenderer",
                mp2Index < mediaCodecAudioIndex);
    }

    private static SimpleDecoderOutputBuffer waitForOutputBuffer(Mp2AudioDecoder decoder)
            throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            SimpleDecoderOutputBuffer out = decoder.dequeueOutputBuffer();
            if (out != null) {
                return out;
            }
            Thread.sleep(5L);
        }
        return null;
    }

    private static final class DecodeResult {
        final short[] samples;
        final int sampleRate;
        final int channels;
        final int frameCount;

        DecodeResult(short[] samples, int sampleRate, int channels, int frameCount) {
            this.samples = samples;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.frameCount = frameCount;
        }
    }

    private static DecodeResult decodeResource(String path) throws IOException {
        byte[] data = readBytesResource(path);
        Mp2Decoder decoder = new Mp2Decoder();
        short[] frameBuf = new short[Mp2Decoder.SAMPLES_PER_FRAME * 2];
        ByteArrayOutputStream pcmBytes = new ByteArrayOutputStream();
        int offset = 0;
        int frames = 0;
        while (offset + 4 <= data.length) {
            int consumed = decoder.decodeFrame(data, offset, data.length - offset, frameBuf, 0);
            if (consumed <= 0) {
                offset++;
                continue;
            }
            int shorts = Mp2Decoder.SAMPLES_PER_FRAME * decoder.getChannelCount();
            for (int i = 0; i < shorts; i++) {
                pcmBytes.write(frameBuf[i] & 0xFF);
                pcmBytes.write((frameBuf[i] >>> 8) & 0xFF);
            }
            frames++;
            offset += consumed;
        }
        byte[] raw = pcmBytes.toByteArray();
        short[] samples = new short[raw.length / 2];
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
        return new DecodeResult(samples, decoder.getSampleRate(), decoder.getChannelCount(), frames);
    }

    private static short[] readPcmResource(String path) throws IOException {
        byte[] raw = readBytesResource(path);
        short[] samples = new short[raw.length / 2];
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
        return samples;
    }

    private static byte[] readBytesResource(String path) throws IOException {
        ClassLoader cl = Mp2AudioDecoderTest.class.getClassLoader();
        assertNotNull(cl);
        try (InputStream is = cl.getResourceAsStream(path)) {
            assertNotNull("missing test resource: " + path, is);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static double computeSnrDb(short[] ref, short[] test, int offset) {
        double signalPower = 0.0;
        double noisePower = 0.0;
        int len = Math.min(ref.length, test.length - offset);
        for (int i = 0; i < len; i++) {
            double r = ref[i];
            double err = r - test[i + offset];
            signalPower += r * r;
            noisePower += err * err;
        }
        if (noisePower == 0.0) {
            return 100.0;
        }
        return 10.0 * Math.log10(signalPower / noisePower);
    }

    private static double dominantFrequencyHz(short[] interleaved, int ch, int channels, int sampleRate) {
        int n = interleaved.length / channels;
        int skip = Math.min(1152, n / 4); // skip filterbank warmup
        int count = n - skip;
        double bestMag = -1.0;
        double bestFreq = 0.0;
        for (int f = 100; f <= 4000; f += 10) {
            double omega = 2.0 * Math.PI * f / sampleRate;
            double re = 0.0;
            double im = 0.0;
            for (int i = 0; i < count; i++) {
                double s = interleaved[(skip + i) * channels + ch];
                re += s * Math.cos(omega * i);
                im -= s * Math.sin(omega * i);
            }
            double mag = re * re + im * im;
            if (mag > bestMag) {
                bestMag = mag;
                bestFreq = f;
            }
        }
        return bestFreq;
    }

    private static void writeBits(byte[] data, int bitPos, int count, int value) {
        for (int i = count - 1; i >= 0; i--) {
            int bit = (value >>> i) & 1;
            int byteIdx = bitPos >>> 3;
            int bitInByte = 7 - (bitPos & 7);
            if (bit != 0) {
                data[byteIdx] |= (byte) (1 << bitInByte);
            } else {
                data[byteIdx] &= (byte) ~(1 << bitInByte);
            }
            bitPos++;
        }
    }
}

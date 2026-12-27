package xyz.doikki.videoplayer.exo;

import android.os.Handler;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.Util;
import androidx.media3.decoder.CryptoConfig;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DecoderAudioRenderer;

/**
 * Media3 {@link DecoderAudioRenderer} that decodes unencrypted MPEG-1/2 Audio Layer II
 * ({@link MimeTypes#AUDIO_MPEG_L2}) using the pure-Java {@link Mp2AudioDecoder}.
 *
 * <p>All other MIME types (AAC, MP3, AC-3, Opus, etc.) return {@link C#FORMAT_UNSUPPORTED_TYPE}
 * so they remain on {@code MediaCodecAudioRenderer}.
 */
public final class Mp2AudioRenderer extends DecoderAudioRenderer<Mp2AudioDecoder> {

    private static final String TAG = "Mp2AudioRenderer";

    public Mp2AudioRenderer(
            @Nullable Handler eventHandler,
            @Nullable AudioRendererEventListener eventListener,
            AudioSink audioSink) {
        super(eventHandler, eventListener, audioSink);
    }

    @Override
    public String getName() {
        return "Mp2AudioRenderer";
    }

    @Override
    protected int supportsFormatInternal(Format format) {
        if (!MimeTypes.AUDIO_MPEG_L2.equals(format.sampleMimeType)) {
            return C.FORMAT_UNSUPPORTED_TYPE;
        }
        if (format.cryptoType != C.CRYPTO_TYPE_NONE) {
            return C.FORMAT_UNSUPPORTED_DRM;
        }
        int channelCount = format.channelCount != Format.NO_VALUE ? format.channelCount : 2;
        int sampleRate = format.sampleRate != Format.NO_VALUE ? format.sampleRate : 48000;
        Format pcmFormat = Util.getPcmFormat(C.ENCODING_PCM_16BIT, channelCount, sampleRate);
        if (!sinkSupportsFormat(pcmFormat)) {
            return C.FORMAT_UNSUPPORTED_SUBTYPE;
        }
        return C.FORMAT_HANDLED;
    }

    @Override
    protected Mp2AudioDecoder createDecoder(Format format, @Nullable CryptoConfig cryptoConfig)
            throws Mp2DecoderException {
        Log.i(TAG, "Creating pure-Java MP2 decoder: mime=" + format.sampleMimeType
                + " sampleRate=" + format.sampleRate
                + " channels=" + format.channelCount);
        return new Mp2AudioDecoder(format);
    }

    @Override
    protected Format getOutputFormat(Mp2AudioDecoder decoder) {
        return Util.getPcmFormat(
                C.ENCODING_PCM_16BIT,
                decoder.getChannelCount(),
                decoder.getSampleRate());
    }
}

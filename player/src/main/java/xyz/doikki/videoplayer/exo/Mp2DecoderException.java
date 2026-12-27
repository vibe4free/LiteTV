package xyz.doikki.videoplayer.exo;

import androidx.media3.decoder.DecoderException;

/**
 * Thrown when an unexpected fatal error occurs in {@link Mp2AudioDecoder}.
 * Recoverable frame corruption is skipped without throwing.
 */
public final class Mp2DecoderException extends DecoderException {

    public Mp2DecoderException(String message) {
        super(message);
    }

    public Mp2DecoderException(Throwable cause) {
        super(cause);
    }

    public Mp2DecoderException(String message, Throwable cause) {
        super(message, cause);
    }
}

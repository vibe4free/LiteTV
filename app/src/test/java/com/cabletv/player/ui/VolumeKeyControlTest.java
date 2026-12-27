package com.cabletv.player.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.media.AudioManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

/**
 * Guards the volume-key fallback for firmware that denies cross-user
 * {@link AudioManager#adjustStreamVolume} (MiTV Android 5.1.1, issue #15).
 */
@RunWith(RobolectricTestRunner.class)
public class VolumeKeyControlTest {

    @Test
    public void adjustMusicVolume_returnsFalseWhenAudioManagerIsNull() {
        assertFalse(MainActivity.adjustMusicVolume(null, AudioManager.ADJUST_RAISE));
        assertFalse(MainActivity.adjustMusicVolume(null, AudioManager.ADJUST_LOWER));
    }

    @Test
    public void adjustMusicVolume_adjustsMusicStreamWhenAllowed() {
        AudioManager audioManager = (AudioManager) RuntimeEnvironment.getApplication()
                .getSystemService(Context.AUDIO_SERVICE);
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0);

        assertTrue(MainActivity.adjustMusicVolume(audioManager, AudioManager.ADJUST_RAISE));
        assertEquals(6, audioManager.getStreamVolume(AudioManager.STREAM_MUSIC));

        assertTrue(MainActivity.adjustMusicVolume(audioManager, AudioManager.ADJUST_LOWER));
        assertEquals(5, audioManager.getStreamVolume(AudioManager.STREAM_MUSIC));
    }

    @Test
    @Config(shadows = ThrowingAudioManagerShadow.class)
    public void adjustMusicVolume_returnsFalseOnSecurityException() {
        AudioManager audioManager = (AudioManager) RuntimeEnvironment.getApplication()
                .getSystemService(Context.AUDIO_SERVICE);

        assertFalse(MainActivity.adjustMusicVolume(audioManager, AudioManager.ADJUST_RAISE));
        assertFalse(MainActivity.adjustMusicVolume(audioManager, AudioManager.ADJUST_LOWER));
    }

    @Implements(AudioManager.class)
    public static class ThrowingAudioManagerShadow {
        @Implementation
        protected void adjustStreamVolume(int streamType, int direction, int flags) {
            throw new SecurityException("Permission Denial: INTERACT_ACROSS_USERS_FULL");
        }
    }
}

package com.cabletv.player.ui;

import static org.junit.Assert.assertEquals;

import com.cabletv.player.epg.EpgManager;
import com.cabletv.player.model.Channel;
import com.cabletv.player.util.CatchupUrlBuilder;

import org.junit.Test;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Verifies {@link MainActivity#catchupWindowEnd(EpgManager.Program, long)} so catchup requests
 * honour EPG stop times instead of adding a multi-hour tail past "now" (Issue #14).
 */
public class CatchupWindowEndTest {

    private static long epochMs(String tzId, int year, int month1Based, int day,
                                int hour, int minute, int second) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone(tzId));
        cal.set(Calendar.MILLISECOND, 0);
        cal.set(year, month1Based - 1, day, hour, minute, second);
        return cal.getTimeInMillis();
    }

    @Test
    public void pastProgramme_usesProgramEndTime() {
        long start = epochMs("GMT+08:00", 2026, 11, 19, 16, 57, 0);
        long stop = epochMs("GMT+08:00", 2026, 11, 19, 18, 28, 0);
        EpgManager.Program prog = new EpgManager.Program("2026/2027斯诺克国际锦标赛决赛", start, stop);

        assertEquals(stop, MainActivity.catchupWindowEnd(prog, start));
    }

    @Test
    public void seekingInsidePastProgramme_keepsProgramEndTime() {
        long start = epochMs("GMT+08:00", 2026, 11, 19, 16, 57, 0);
        long stop = epochMs("GMT+08:00", 2026, 11, 19, 18, 28, 0);
        long seekTarget = epochMs("GMT+08:00", 2026, 11, 19, 17, 30, 0);
        EpgManager.Program prog = new EpgManager.Program("Snooker Final", start, stop);

        assertEquals(stop, MainActivity.catchupWindowEnd(prog, seekTarget));
    }

    @Test
    public void airingProgramme_usesProgramEndTime() {
        long start = epochMs("GMT+08:00", 2026, 11, 19, 20, 0, 0);
        long stop = epochMs("GMT+08:00", 2026, 11, 19, 22, 0, 0);
        long playhead = epochMs("GMT+08:00", 2026, 11, 19, 21, 6, 0);
        EpgManager.Program prog = new EpgManager.Program("Evening Show", start, stop);

        assertEquals(stop, MainActivity.catchupWindowEnd(prog, playhead));
    }

    @Test
    public void noProgram_fallsBackToLiveTailPastPlayhead() {
        long playhead = epochMs("GMT+08:00", 2026, 11, 19, 21, 4, 0);

        assertEquals(playhead + MainActivity.CATCHUP_LIVE_TAIL_MS,
                MainActivity.catchupWindowEnd(null, playhead));
    }

    @Test
    public void staleOrCorruptProgram_fallsBackToLiveTailPastPlayhead() {
        long start = epochMs("GMT+08:00", 2026, 11, 19, 16, 57, 0);
        long badStop = epochMs("GMT+08:00", 2026, 11, 19, 16, 57, 0);
        long playhead = epochMs("GMT+08:00", 2026, 11, 19, 17, 0, 0);
        EpgManager.Program bad = new EpgManager.Program("Broken", start, badStop);

        assertEquals(playhead + MainActivity.CATCHUP_LIVE_TAIL_MS,
                MainActivity.catchupWindowEnd(bad, playhead));
    }

    @Test
    public void issue14_endToEnd_windowEndFeedsExactPlayseekUrl() {
        long start = epochMs("GMT+08:00", 2026, 11, 19, 16, 57, 0);
        long stop = epochMs("GMT+08:00", 2026, 11, 19, 18, 28, 0);
        EpgManager.Program prog = new EpgManager.Program("2026/2027斯诺克国际锦标赛决赛", start, stop);

        Channel ch = new Channel("CCTV5+", "http://192.168.0.1:5140/IPTV/CCTV-5+/catchup");
        ch.catchupType = "append";
        ch.catchupSource = "&playseek={utc:YmdHMS}-{utcend:YmdHMS}";

        long end = MainActivity.catchupWindowEnd(prog, start);
        String url = CatchupUrlBuilder.buildUrl(ch, start, end);

        assertEquals(
                "http://192.168.0.1:5140/IPTV/CCTV-5+/catchup?playseek=20261119085700-20261119102800",
                url);
    }
}

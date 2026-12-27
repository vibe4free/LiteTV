package com.cabletv.player.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.cabletv.player.model.Channel;

import org.junit.Test;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Tests for {@link CatchupUrlBuilder}, including the exact Issue #14 scenario
 * ({@code &playseek={utc:YmdHMS}-{utcend:YmdHMS}} with UTC+8 EPG times).
 */
public class CatchupUrlBuilderTest {

    private static long epochMs(String tzId, int year, int month1Based, int day,
                                int hour, int minute, int second) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone(tzId));
        cal.set(Calendar.MILLISECOND, 0);
        cal.set(year, month1Based - 1, day, hour, minute, second);
        return cal.getTimeInMillis();
    }

    private static Channel channel(String url, String type, String source, String replace) {
        Channel ch = new Channel("CCTV5+", url);
        ch.catchupType = type;
        ch.catchupSource = source;
        ch.catchupReplace = replace;
        return ch;
    }

    @Test
    public void issue14_appendLeadingAmpersand_baseWithoutQuery_becomesQuestionMark() {
        long startMs = epochMs("GMT+08:00", 2026, 11, 19, 16, 57, 0);
        long endMs = epochMs("GMT+08:00", 2026, 11, 19, 18, 28, 0);
        Channel ch = channel(
                "http://192.168.0.1:5140/IPTV/CCTV-5+/catchup",
                "append",
                "&playseek={utc:YmdHMS}-{utcend:YmdHMS}",
                "");

        String url = CatchupUrlBuilder.buildUrl(ch, startMs, endMs);

        assertEquals(
                "http://192.168.0.1:5140/IPTV/CCTV-5+/catchup?playseek=20261119085700-20261119102800",
                url);
    }

    @Test
    public void issue14_appendLeadingAmpersand_baseWithQuery_keepsAmpersand() {
        long startMs = epochMs("GMT+08:00", 2026, 11, 19, 16, 57, 0);
        long endMs = epochMs("GMT+08:00", 2026, 11, 19, 18, 28, 0);
        Channel ch = channel(
                "http://192.168.0.1:5140/IPTV/CCTV-5+/catchup?foo=1",
                "append",
                "&playseek={utc:YmdHMS}-{utcend:YmdHMS}",
                "");

        String url = CatchupUrlBuilder.buildUrl(ch, startMs, endMs);

        assertEquals(
                "http://192.168.0.1:5140/IPTV/CCTV-5+/catchup?foo=1&playseek=20261119085700-20261119102800",
                url);
    }

    @Test
    public void appendLeadingQuestionMark_baseWithQuery_becomesAmpersand() {
        long startMs = epochMs("UTC", 2026, 11, 19, 8, 57, 0);
        long endMs = epochMs("UTC", 2026, 11, 19, 10, 28, 0);
        Channel ch = channel(
                "http://example.com/live?token=abc",
                "append",
                "?playseek=${(b)yyyyMMddHHmmss|UTC}-${(e)yyyyMMddHHmmss|UTC}",
                "");

        String url = CatchupUrlBuilder.buildUrl(ch, startMs, endMs);

        assertEquals(
                "http://example.com/live?token=abc&playseek=20261119085700-20261119102800",
                url);
    }

    @Test
    public void defaultMode_utcAndDurationAndUtcSuffix() {
        long startMs = epochMs("UTC", 2026, 11, 19, 8, 57, 0);
        long endMs = epochMs("UTC", 2026, 11, 19, 10, 28, 0);
        long startSec = startMs / 1000;
        long endSec = endMs / 1000;
        long durSec = (endMs - startMs) / 1000;

        Channel chFormatted = channel(
                "http://example.com/live",
                "default",
                "http://example.com/catchup?playseek=${(b)yyyyMMddHHmmss|UTC}-${(e)yyyyMMddHHmmss|UTC}",
                "");
        assertEquals(
                "http://example.com/catchup?playseek=20261119085700-20261119102800",
                CatchupUrlBuilder.buildUrl(chFormatted, startMs, endMs));

        Channel chUnix = channel(
                "http://example.com/live",
                "default",
                "https://example.com/archive?s=${utc}&e=${utcend}&d={duration}",
                "");
        assertEquals(
                "https://example.com/archive?s=" + startSec + "&e=" + endSec + "&d=" + durSec,
                CatchupUrlBuilder.buildUrl(chUnix, startMs, endMs));
    }

    @Test
    public void appendMode_appliesCatchupReplace() {
        long startMs = epochMs("UTC", 2026, 11, 19, 8, 57, 0);
        long endMs = epochMs("UTC", 2026, 11, 19, 10, 28, 0);
        Channel ch = channel(
                "http://example.com/live/cctv5.m3u8",
                "shift",
                "&playseek={utc:YmdHMS}-{utcend:YmdHMS}",
                "/live/,/catchup/");

        assertEquals(
                "http://example.com/catchup/cctv5.m3u8?playseek=20261119085700-20261119102800",
                CatchupUrlBuilder.buildUrl(ch, startMs, endMs));
    }

    @Test
    public void rejectsInvalidWindowsAndNonHttpSchemes() {
        long startMs = epochMs("UTC", 2026, 11, 19, 8, 57, 0);
        Channel valid = channel("http://example.com/live", "default",
                "http://example.com/catchup?s=${utc}&e=${utcend}", "");
        assertNull(CatchupUrlBuilder.buildUrl(valid, startMs, startMs));
        assertNull(CatchupUrlBuilder.buildUrl(valid, startMs, startMs - 1000L));
        assertNull(CatchupUrlBuilder.buildUrl(valid, 0, startMs));

        Channel rtsp = channel("rtsp://example.com/live", "default",
                "rtsp://example.com/catchup?s=${utc}&e=${utcend}", "");
        assertNull(CatchupUrlBuilder.buildUrl(rtsp, startMs, startMs + 60_000L));
    }
}

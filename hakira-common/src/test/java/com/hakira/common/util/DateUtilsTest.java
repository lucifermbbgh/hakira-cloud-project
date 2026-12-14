package com.hakira.common.util;

import org.junit.Test;

import java.text.ParseException;
import java.util.Calendar;
import java.util.Date;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DateUtilsTest {

    @Test
    public void testFormatNull() {
        assertEquals("", DateUtils.customFormat(null));
        assertEquals("", DateUtils.detailFormat(null));
        assertEquals("", DateUtils.lshFormat(null));
        assertEquals("", DateUtils.detailLSHFormat(null));
        assertEquals("", DateUtils.shortFormat(null));
        assertEquals("", DateUtils.shortYearFormat(null));
        assertEquals("", DateUtils.nsFormat(null));
    }

    @Test
    public void testFormatNonNull() {
        Date now = new Date();
        assertTrue(DateUtils.customFormat(now).matches("\\d{4}-\\d{2}-\\d{2}"));
        assertTrue(DateUtils.detailFormat(now).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
        assertTrue(DateUtils.lshFormat(now).matches("\\d{8}"));
        assertTrue(DateUtils.detailLSHFormat(now).matches("\\d{14}"));
        assertTrue(DateUtils.shortFormat(now).matches("\\d{6}"));
        assertTrue(DateUtils.shortYearFormat(now).matches("\\d{2}-\\d{2}-\\d{1,2} \\d{2}:\\d{2}"));
        assertTrue(DateUtils.nsFormat(now).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{1,3}"));
    }

    @Test
    public void testAddNull() {
        assertNull(DateUtils.addYear(null, 1));
        assertNull(DateUtils.addDay(null, 1));
        assertNull(DateUtils.addMonth(null, 1));
        assertNull(DateUtils.addHour(null, 1));
        assertNull(DateUtils.addMinute(null, 1));
        assertNull(DateUtils.addSecond(null, 1));
    }

    @Test
    public void testAddNonNull() {
        Date date = new Date();
        assertNotNull(DateUtils.addYear(date, 1));
        assertNotNull(DateUtils.addDay(date, 1));
        assertNotNull(DateUtils.addMonth(date, 1));
        assertNotNull(DateUtils.addHour(date, 1));
        assertNotNull(DateUtils.addMinute(date, 1));
        assertNotNull(DateUtils.addSecond(date, 1));
    }

    @Test
    public void testSetNull() {
        assertNull(DateUtils.setDay(null, 1));
        assertNull(DateUtils.setHour(null, 1));
        assertNull(DateUtils.setMinute(null, 1));
        assertNull(DateUtils.setSecond(null, 1));
        assertNull(DateUtils.setMillisecond(null, 1));
        assertNull(DateUtils.round(null));
    }

    @Test
    public void testSetNonNullAndBounds() {
        Date date = new Date();
        assertNotNull(DateUtils.setDay(date, 1));
        assertNotNull(DateUtils.setHour(date, 1));
        assertNotNull(DateUtils.setMinute(date, 1));
        assertNotNull(DateUtils.setSecond(date, 1));
        assertNotNull(DateUtils.round(date));
    }

    @Test
    public void testSetMillisecond() {
        Date date = new Date();
        Date result = DateUtils.setMillisecond(date, 123);
        Calendar c = Calendar.getInstance();
        c.setTime(result);
        assertEquals(123, c.get(Calendar.MILLISECOND));
    }

    @Test
    public void testParseDate() throws ParseException {
        assertNull(DateUtils.parseDate(null));
        assertNotNull(DateUtils.parseDate("2026-12-10 12:00:00"));
    }
}

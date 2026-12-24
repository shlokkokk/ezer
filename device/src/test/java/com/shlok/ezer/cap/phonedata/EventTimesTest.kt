package com.shlok.ezer.cap.phonedata

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventTimesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun utc(text: String) = LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun changed(old: EventTimes?, start: Long? = null, end: Long? = null, allDay: Boolean? = null) =
        EventTimes.changed(old, start, end, allDay, zone)

    private val meeting = EventTimes(at("2026-12-24T14:00"), at("2026-12-24T17:00"), false)
    private val trip = EventTimes(utc("2026-12-24T00:00"), utc("2026-12-27T00:00"), true)

    @Test fun aMovedMeetingKeepsItsLength() =
        assertEquals(EventTimes(at("2026-12-24T16:00"), at("2026-12-24T19:00"), false), changed(meeting, start = at("2026-12-24T16:00")))

    @Test fun aMovedTripStaysAllDayAndKeepsItsDays() =
        assertEquals(EventTimes(utc("2026-12-30T00:00"), utc("2027-01-02T00:00"), true), changed(trip, start = at("2026-12-30T09:00")))

    @Test fun onlyTheEndChanges() {
        assertEquals(meeting.copy(end = at("2026-12-24T15:00")), changed(meeting, end = at("2026-12-24T15:00")))
        assertEquals(trip.copy(end = utc("2026-12-26T00:00")), changed(trip, end = at("2026-12-26T00:00")))
    }

    @Test fun bothTimesAreTakenAsGiven() =
        assertEquals(EventTimes(at("2026-12-25T08:00"), at("2026-12-25T08:30"), false),
            changed(meeting, at("2026-12-25T08:00"), at("2026-12-25T08:30")))

    @Test fun otherEditsLeaveTheTimesAlone() {
        assertNull(changed(meeting))
        assertNull(changed(meeting, allDay = false))
        assertNull(changed(trip, allDay = true))
    }

    @Test fun switchingBetweenTimedAndAllDayKeepsTheDate() {
        assertEquals(EventTimes(utc("2026-12-24T00:00"), utc("2026-12-25T00:00"), true), changed(meeting, allDay = true))
        assertEquals(EventTimes(at("2026-12-24T00:00"), at("2026-12-24T01:00"), false), changed(trip, allDay = false))
        assertEquals(EventTimes(at("2026-12-24T10:00"), at("2026-12-24T11:00"), false), changed(trip, start = at("2026-12-24T10:00"), allDay = false))
    }

    @Test fun aNewEventWithoutAnEndLastsAnHourOrADay() {
        assertEquals(EventTimes(at("2026-12-24T10:00"), at("2026-12-24T11:00"), false), changed(null, start = at("2026-12-24T10:00")))
        assertEquals(EventTimes(utc("2026-12-24T00:00"), utc("2026-12-25T00:00"), true), changed(null, start = at("2026-12-24T10:00"), allDay = true))
        assertNull(changed(null, end = at("2026-12-24T10:00")))
    }

    @Test fun anAllDayEventNeverLastsNothing() =
        assertEquals(trip.copy(end = utc("2026-12-25T00:00")), changed(trip, end = at("2026-12-24T00:00")))

    @Test fun lengthsOfRepeatingEvents() {
        mapOf("P3600S" to 3_600L, "PT1H30M" to 5_400L, "P1D" to 86_400L, "P2W" to 1_209_600L, "P1DT2H" to 93_600L)
            .forEach { (text, seconds) -> assertEquals(text, seconds * 1000, EventTimes.length(text)) }
        listOf("", "P", "1H", "-P1D").forEach { assertNull(it, EventTimes.length(it)) }
    }
}

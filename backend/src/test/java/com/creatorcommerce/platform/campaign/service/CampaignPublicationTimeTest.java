package com.creatorcommerce.platform.campaign.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.time.*;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.*;

class CampaignPublicationTimeTest {
    @Test
    @ResourceLock(Resources.TIME_ZONE)
    void indiaMidnightIndependentOfClockZoneAndHost() {
        var original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
            var day = LocalDate.of(2030, 1, 1);
            var midnight = Instant.parse("2030-01-01T18:30:00Z");
            var before = at(midnight.minusNanos(1));
            assertEquals(OffsetDateTime.parse("2030-01-01T18:29:59.999999Z"), before.forStartDate(day));
            var after = at(midnight);
            assertThrows(IllegalArgumentException.class, () -> after.forStartDate(day));
            assertEquals(midnight.atOffset(ZoneOffset.UTC), after.forStartDate(day.plusDays(1)));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    void discoveryDateChangesExactlyAtIndiaMidnight() {
        var midnight = Instant.parse("2030-01-01T18:30:00Z");
        assertEquals(LocalDate.of(2030, 1, 1), at(midnight.minusNanos(1)).businessDate());
        assertEquals(LocalDate.of(2030, 1, 2), at(midnight).businessDate());
        assertEquals(LocalDate.of(2030, 1, 2), at(midnight.plusNanos(1)).businessDate());
    }

    private CampaignPublicationTime at(Instant instant) {
        return new CampaignPublicationTime(Clock.fixed(instant, ZoneId.of("Pacific/Auckland")));
    }
}

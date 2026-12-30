package com.creatorcommerce.platform.campaign.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

@Component
public class CampaignPublicationTime {
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private final Clock clock;

    public CampaignPublicationTime() {
        this(Clock.systemUTC());
    }

    public CampaignPublicationTime(Clock clock) {
        this.clock = clock;
    }

    public LocalDate businessDate() {
        return LocalDate.ofInstant(clock.instant(), INDIA);
    }

    public record SubmissionTime(OffsetDateTime instant, LocalDate businessDate) {}

    public SubmissionTime submissionTime() {
        var instant = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return new SubmissionTime(instant.atOffset(ZoneOffset.UTC), LocalDate.ofInstant(instant, INDIA));
    }

    public OffsetDateTime forStartDate(LocalDate startDate) {
        var instant = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (startDate.isBefore(LocalDate.ofInstant(instant, INDIA))) {
            throw new IllegalArgumentException("Campaign start date is in the past");
        }
        return instant.atOffset(ZoneOffset.UTC);
    }
}

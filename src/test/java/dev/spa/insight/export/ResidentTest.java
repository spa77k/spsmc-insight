package dev.spa.insight.export;

import dev.spa.insight.milestone.Milestones;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResidentTest {

    @Test
    void residentSinceIsWhenTheLastGroupIsReached() {
        assertEquals(30L, ExportService.residentSince(Map.of(
                Milestones.FIRST_JOB, 10L,
                Milestones.FIRST_CLAIM, 30L,
                Milestones.FIRST_SHOP_CREATE, 40L,
                Milestones.FIRST_CONTRACT_ACCEPT, 20L)));
    }

    @Test
    void missingGroupIsNotResident() {
        assertEquals(-1L, ExportService.residentSince(Map.of(
                Milestones.FIRST_JOB, 10L,
                Milestones.FIRST_SHOP_TRADE, 20L)));
    }
}

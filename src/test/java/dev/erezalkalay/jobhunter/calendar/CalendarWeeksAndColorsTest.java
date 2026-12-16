package dev.erezalkalay.jobhunter.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The calendar's pure rules: which Sunday a week starts on, and which palette
 * key a company new to the calendar gets.
 */
class CalendarWeeksAndColorsTest {

    // 2026-12-06 is a Sunday, 2026-12-12 the Saturday after it.
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "2026-12-06, 2026-12-06",
            "2026-12-07, 2026-12-06",
            "2026-12-08, 2026-12-06",
            "2026-12-12, 2026-12-06",
            "2026-12-13, 2026-12-13",
            "2026-12-05, 2026-11-29",
            "2027-01-01, 2026-12-27",
    })
    void aWeekStartsOnTheSundayOnOrBeforeTheDay(LocalDate day, LocalDate sunday) {
        assertThat(CalendarService.weekStart(day)).isEqualTo(sunday);
    }

    @Test
    void thePaletteSkipsTheRetiredC3() {
        assertThat(CalendarService.PALETTE).hasSize(22).startsWith("c0", "c1", "c2", "c4").endsWith("c20", "c21", "c22").doesNotContain("c3");
    }

    @Test
    void theFirstKeyNobodyHoldsComesFirstWhateverOtherKeysAreHeld() {
        Map<Long, String> colors = Map.of(1L, "c0", 2L, "c-cato", 3L, "c3", 4L, "c2");

        assertThat(CalendarService.pickColor(colors, Set.of(1L, 2L, 3L, 4L), Map.of(), Set.of())).isEqualTo("c1");
    }

    @Test
    void aFullPaletteReusesOnlyAKeyWhoseHoldersAreAllInactiveAndAbsentFromTheWindowWeeks() {
        LocalDate lastWeek = LocalDate.parse("2026-12-06");
        LocalDate thisWeek = LocalDate.parse("2026-12-13");
        LocalDate nextWeek = LocalDate.parse("2026-12-20");
        Map<Long, String> colors = new HashMap<>();
        long id = 1;
        for (String key : CalendarService.PALETTE) {
            colors.put(id++, key);
        }
        // c0 (id 1): inactive, this week. c1 (id 2): inactive, next week. c2 (id 3): inactive, last week only,
        // but also held by an active company. c4 (id 4): inactive, last week only. Everything else: active.
        colors.put(100L, "c2");
        Set<Long> active = new HashSet<>(colors.keySet());
        active.removeAll(Set.of(1L, 2L, 3L, 4L));
        Map<Long, Set<LocalDate>> weeksOf = Map.of(1L, Set.of(thisWeek), 2L, Set.of(nextWeek), 3L, Set.of(lastWeek),
                4L, Set.of(lastWeek));
        Set<LocalDate> window = Set.of(thisWeek, nextWeek);

        assertThat(CalendarService.pickColor(colors, active, weeksOf, window)).isEqualTo("c4");

        // A newcomer that also shows last week can't take c4.
        assertThat(CalendarService.pickColor(colors, active, weeksOf, Set.of(lastWeek, thisWeek, nextWeek))).isNull();

        active.add(4L);
        assertThat(CalendarService.pickColor(colors, active, weeksOf, window)).isNull();
    }
}

package dev.erezalkalay.jobhunter.calendar.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * The interview calendar: the weeks shown (Sunday to Saturday, newest first)
 * and their dated stages, plus the status lines under This week.
 * Every date and time is in {@code timezone}.
 */
public record CalendarResponse(
        LocalDate today,
        String timezone,
        boolean companyColors,
        List<Week> weeks,
        List<Event> events,
        List<String> idle,
        List<String> advanced,
        List<String> advancedCancelled,
        List<String> waiting
) {

    /** key is "next", "current", "previous" or "weeks-ago-N"; start is the week's Sunday. */
    public record Week(String key, String title, LocalDate start) {
    }

    /**
     * One dated stage. start and end are "HH:mm" (end null when the stage has
     * none); interviewers, where and outcome are "" when there is nothing to
     * show. colorKey is the company's palette key, null while company colors
     * are off or no color was left.
     */
    public record Event(
            Long applicationId,
            Long stageId,
            String company,
            String jobTitle,
            String stage,
            LocalDate date,
            String start,
            String end,
            String interviewers,
            String where,
            String outcome,
            boolean archived,
            String colorKey
    ) {
    }
}

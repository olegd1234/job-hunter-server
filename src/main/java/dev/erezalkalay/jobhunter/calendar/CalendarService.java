package dev.erezalkalay.jobhunter.calendar;

import dev.erezalkalay.jobhunter.calendar.dto.CalendarResponse;
import dev.erezalkalay.jobhunter.common.exception.InvalidRequestException;
import dev.erezalkalay.jobhunter.settings.Settings;
import dev.erezalkalay.jobhunter.settings.SettingsService;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * The current user's interview calendar: the stages of their tickets in
 * Interview Process or Archived, Sunday to Saturday weeks in one timezone:
 * this week always, next week and each of the last four weeks only when they
 * have an appointment, plus the status lines shown under This week. Every query is scoped to the current user.
 *
 * <p>With company colors on, each company keeps the color it got the first
 * time it showed on the calendar. A company first shown takes the first
 * palette key nobody holds; when none is left, a key held only by companies
 * with no ticket in Interview Process (Archived ones) and no appointment in
 * This week, Next week or any week the new company shows in, so two companies
 * never share a color in a week, nor across This week and Next week. An
 * active company's key is never reused.
 */
@Service
@Transactional(readOnly = true)
public class CalendarService {

    private static final Pattern CANCELLED = Pattern.compile("cancel{1,2}ed", Pattern.CASE_INSENSITIVE);

    private static final Logger log = LoggerFactory.getLogger(CalendarService.class);

    /** Assignment order of new colors; c3 is retired (too close to the oranges) and never assigned. */
    static final List<String> PALETTE = List.of("c0", "c1", "c2", "c4", "c5", "c6", "c7", "c8", "c9", "c10", "c11",
            "c12", "c13", "c14", "c15", "c16", "c17", "c18", "c19", "c20", "c21", "c22", "c23");

    private static final String INTERVIEW_PROCESS = "INTERVIEW_PROCESS";
    private static final String ARCHIVED = "ARCHIVED";
    private static final int PAST_WEEKS = 4;
    /** Past meetings from which a company with an upcoming one counts as advanced. */
    private static final int ADVANCED_MEETINGS = 2;
    /** Meetings held from which an Archived (process cancelled) ticket counts as having advanced. */
    private static final int ADVANCED_CANCELLED_MEETINGS = 3;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final Comparator<String> BY_NAME =
            Comparator.comparing((String name) -> name.toLowerCase(Locale.ROOT)).thenComparing(Comparator.naturalOrder());

    private final CalendarRepository calendarRepository;
    private final CompanyColorRepository companyColorRepository;
    private final SettingsService settingsService;

    public CalendarService(
            CalendarRepository calendarRepository,
            CompanyColorRepository companyColorRepository,
            SettingsService settingsService
    ) {
        this.calendarRepository = calendarRepository;
        this.companyColorRepository = companyColorRepository;
        this.settingsService = settingsService;
    }

    /**
     * The calendar in {@code timezone} (an IANA name; null or blank means the
     * user's Settings timezone, an unknown one is a 400). May store colors for
     * companies shown for the first time, so it is a read-write transaction.
     */
    @Transactional
    public CalendarResponse forCurrentUser(String timezone) {
        Settings settings = settingsService.getForCurrentUser();
        Long userId = settings.getUser().getId();
        ZoneId zone = resolveZone(timezone, settings.getTimezone());
        Instant now = Instant.now();
        LocalDate today = LocalDate.ofInstant(now, zone);
        LocalDate thisWeek = weekStart(today);
        LocalDate firstShown = thisWeek.minusWeeks(PAST_WEEKS);
        LocalDate lastShown = thisWeek.plusWeeks(2).minusDays(1);

        List<CalendarStageRow> stages = calendarRepository.findStagesForUser(userId, List.of(INTERVIEW_PROCESS, ARCHIVED));
        List<CalendarApplicationRow> interviewing = calendarRepository.findApplicationsForUser(userId, INTERVIEW_PROCESS);

        List<CalendarStageRow> shown = stages.stream()
                .filter(stage -> stage.scheduledAt() != null)
                .filter(stage -> {
                    LocalDate date = LocalDate.ofInstant(stage.scheduledAt(), zone);
                    return !date.isBefore(firstShown) && !date.isAfter(lastShown);
                })
                .toList();
        Map<Long, String> colors = settings.isCalendarCompanyColors()
                ? companyColors(userId, shown, interviewing, zone, thisWeek)
                : Map.of();
        List<CalendarResponse.Event> events = shown.stream()
                .map(stage -> toEvent(stage, zone, colors.get(stage.companyId())))
                .toList();

        // Undated stages still to be scheduled: none with an outcome, none of an Archived ticket.
        List<String> waiting = new ArrayList<>();
        Set<String> waitingCompanies = new HashSet<>();
        for (CalendarStageRow stage : stages) {
            if (stage.scheduledAt() != null || StringUtils.hasLength(stage.outcome()) || ARCHIVED.equals(stage.statusCode())) {
                continue;
            }
            waiting.add(stage.company() + " – " + stage.stageName()
                    + (StringUtils.hasLength(stage.notes()) ? " (" + stage.notes().strip() + ")" : ""));
            waitingCompanies.add(stage.company());
        }

        // Per Interview Process ticket: past meetings that took place, and anything after now.
        Map<Long, Integer> pastMeetings = new HashMap<>();
        Set<Long> dated = new HashSet<>();
        Set<Long> upcoming = new HashSet<>();
        Map<Long, Integer> futureMeetings = new HashMap<>();
        Map<Long, String> archivedCompanies = new HashMap<>();
        for (CalendarStageRow stage : stages) {
            if (ARCHIVED.equals(stage.statusCode())) {
                archivedCompanies.put(stage.applicationId(), stage.company());
            }
            if (stage.scheduledAt() != null) {
                dated.add(stage.applicationId());
                // A cancelled meeting is no meeting: it doesn't keep the ticket off the "nothing scheduled" line.
                if (isCancelled(stage.outcome())) {
                    continue;
                }
                if (stage.scheduledAt().isAfter(now)) {
                    upcoming.add(stage.applicationId());
                    futureMeetings.merge(stage.applicationId(), 1, Integer::sum);
                } else {
                    pastMeetings.merge(stage.applicationId(), 1, Integer::sum);
                }
            }
        }
        Map<String, Integer> idleCompanies = new TreeMap<>(BY_NAME);
        Map<String, Integer> scheduledPast = new TreeMap<>(BY_NAME);
        Map<String, Integer> scheduledFuture = new HashMap<>();
        for (CalendarApplicationRow application : interviewing) {
            if (upcoming.contains(application.applicationId())) {
                scheduledPast.merge(application.company(), pastMeetings.getOrDefault(application.applicationId(), 0), Integer::sum);
                scheduledFuture.merge(application.company(), futureMeetings.get(application.applicationId()), Integer::sum);
            }
            boolean neverDatedButWaiting = !dated.contains(application.applicationId()) && waitingCompanies.contains(application.company());
            if (!upcoming.contains(application.applicationId()) && !neverDatedButWaiting) {
                idleCompanies.merge(application.company(), pastMeetings.getOrDefault(application.applicationId(), 0), Integer::sum);
            }
        }
        // Both lines: most meetings first, then by name (the maps' order; the sorts are stable).
        List<String> idle = idleCompanies.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(entry -> entry.getKey() + " (" + entry.getValue() + ")")
                .toList();
        // Companies with an upcoming meeting and at least ADVANCED_MEETINGS past ones, as "Company (past+future)".
        List<String> advanced = scheduledPast.entrySet().stream()
                .filter(entry -> entry.getValue() >= ADVANCED_MEETINGS)
                .sorted(Comparator.comparingInt((Map.Entry<String, Integer> entry) ->
                        entry.getValue() + scheduledFuture.get(entry.getKey())).reversed())
                .map(entry -> entry.getKey() + " (" + entry.getValue() + "+" + scheduledFuture.get(entry.getKey()) + ")")
                .toList();
        // Archived (process cancelled) companies after at least ADVANCED_CANCELLED_MEETINGS meetings that took place.
        Map<String, Integer> cancelledCompanies = new TreeMap<>(BY_NAME);
        archivedCompanies.forEach((applicationId, company) ->
                cancelledCompanies.merge(company, pastMeetings.getOrDefault(applicationId, 0), Integer::sum));
        List<String> advancedCancelled = cancelledCompanies.entrySet().stream()
                .filter(entry -> entry.getValue() >= ADVANCED_CANCELLED_MEETINGS)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(entry -> entry.getKey() + " (" + entry.getValue() + ")")
                .toList();

        // This week always shows; next week and each past week only when they have an appointment.
        Set<LocalDate> busyWeeks = new HashSet<>();
        for (CalendarResponse.Event event : events) {
            busyWeeks.add(weekStart(event.date()));
        }
        List<CalendarResponse.Week> weeks = new ArrayList<>();
        if (busyWeeks.contains(thisWeek.plusWeeks(1))) {
            weeks.add(new CalendarResponse.Week("next", "Next week", thisWeek.plusWeeks(1)));
        }
        weeks.add(new CalendarResponse.Week("current", "This week", thisWeek));
        for (int ago = 1; ago <= PAST_WEEKS; ago++) {
            LocalDate start = thisWeek.minusWeeks(ago);
            if (busyWeeks.contains(start)) {
                weeks.add(ago == 1
                        ? new CalendarResponse.Week("previous", "Last week", start)
                        : new CalendarResponse.Week("weeks-ago-" + ago, ago + " weeks ago", start));
            }
        }
        return new CalendarResponse(today, zone.getId(), settings.isCalendarCompanyColors(), weeks, events,
                idle, advanced, advancedCancelled, waiting);
    }

    /** The Sunday on or before {@code day}: weeks run Sunday to Saturday. */
    static LocalDate weekStart(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY));
    }

    /**
     * Every color the user's companies hold, by company id, after giving one
     * to each company shown without one (alphabetically). Existing colors are
     * never changed; a concurrent request that stored a color first wins.
     */
    private Map<Long, String> companyColors(Long userId, List<CalendarStageRow> shown, List<CalendarApplicationRow> interviewing,
            ZoneId zone, LocalDate thisWeek) {
        Map<Long, String> colors = loadColors(userId);
        Set<Long> active = interviewing.stream().map(CalendarApplicationRow::companyId).collect(Collectors.toSet());
        Map<Long, String> onScreen = new LinkedHashMap<>();
        Map<Long, Set<LocalDate>> weeksOf = new HashMap<>();
        for (CalendarStageRow stage : shown) {
            onScreen.put(stage.companyId(), stage.company());
            weeksOf.computeIfAbsent(stage.companyId(), id -> new HashSet<>())
                    .add(weekStart(LocalDate.ofInstant(stage.scheduledAt(), zone)));
        }
        List<Long> newcomers = onScreen.keySet().stream()
                .filter(companyId -> !colors.containsKey(companyId))
                .sorted(Comparator.comparing((Long companyId) -> onScreen.get(companyId), BY_NAME)
                        .thenComparing(Comparator.naturalOrder()))
                .toList();
        if (newcomers.isEmpty()) {
            return colors;
        }
        for (Long companyId : newcomers) {
            Set<LocalDate> window = new HashSet<>(weeksOf.get(companyId));
            window.add(thisWeek);
            window.add(thisWeek.plusWeeks(1));
            String colorKey = pickColor(colors, active, weeksOf, window);
            if (colorKey == null) {
                log.warn("No calendar color left for company {} of user {}: every palette color is held by a company "
                        + "in Interview Process or with an appointment in the weeks {}", companyId, userId, window);
                continue;
            }
            companyColorRepository.insertIfAbsent(userId, companyId, colorKey);
            colors.put(companyId, colorKey);
        }
        return loadColors(userId);
    }

    /**
     * The first palette key no company holds; otherwise the first one whose
     * holders are all inactive and have no appointment in any of the
     * {@code window} weeks ({@code weeksOf}: the weeks each company has
     * appointments in); otherwise null.
     */
    static String pickColor(Map<Long, String> colors, Set<Long> active, Map<Long, Set<LocalDate>> weeksOf, Set<LocalDate> window) {
        Collection<String> held = colors.values();
        for (String key : PALETTE) {
            if (!held.contains(key)) {
                return key;
            }
        }
        Set<String> inUse = colors.entrySet().stream()
                .filter(entry -> active.contains(entry.getKey())
                        || weeksOf.getOrDefault(entry.getKey(), Set.of()).stream().anyMatch(window::contains))
                .map(Map.Entry::getValue)
                .collect(Collectors.toSet());
        for (String key : PALETTE) {
            if (!inUse.contains(key)) {
                return key;
            }
        }
        return null;
    }

    private Map<Long, String> loadColors(Long userId) {
        Map<Long, String> colors = new HashMap<>();
        companyColorRepository.findAllByUserId(userId).forEach(color -> colors.put(color.getCompanyId(), color.getColorKey()));
        return colors;
    }

    private static CalendarResponse.Event toEvent(CalendarStageRow stage, ZoneId zone, String colorKey) {
        String name = stage.stageName();
        String notes = stage.notes() == null ? "" : stage.notes().strip();
        // "Zoom" for a Zoom stage; for an On-Site one, short notes name the place.
        String where = name.contains("Zoom") ? "Zoom"
                : name.contains("On-Site") && !notes.isEmpty() && notes.codePointCount(0, notes.length()) < 60 ? notes : "";
        return new CalendarResponse.Event(
                stage.applicationId(),
                stage.stageId(),
                stage.company(),
                stage.jobTitle(),
                name.replace(", Zoom", ""),
                LocalDate.ofInstant(stage.scheduledAt(), zone),
                TIME.format(stage.scheduledAt().atZone(zone)),
                stage.scheduledEndAt() == null ? null : TIME.format(stage.scheduledEndAt().atZone(zone)),
                stage.interviewerNames() == null ? "" : stage.interviewerNames(),
                where,
                stage.outcome() == null ? "" : stage.outcome(),
                ARCHIVED.equals(stage.statusCode()),
                colorKey
        );
    }

    private static ZoneId resolveZone(String requested, String fromSettings) {
        if (!StringUtils.hasText(requested)) {
            return ZoneId.of(fromSettings);
        }
        try {
            return ZoneId.of(requested);
        } catch (DateTimeException e) {
            throw new InvalidRequestException("Unknown timezone: " + requested + " (use an IANA name such as Europe/Berlin)");
        }
    }

    /** An outcome saying "cancelled" (either spelling, any case), as the web draws it dashed. */
    static boolean isCancelled(String outcome) {
        return outcome != null && CANCELLED.matcher(outcome).find();
    }

}

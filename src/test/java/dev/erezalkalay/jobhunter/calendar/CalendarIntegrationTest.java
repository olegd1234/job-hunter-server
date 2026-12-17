package dev.erezalkalay.jobhunter.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import dev.erezalkalay.jobhunter.IntegrationTestBase;
import dev.erezalkalay.jobhunter.support.TestApiClient;
import dev.erezalkalay.jobhunter.support.TestDataSupport;
import java.net.http.HttpResponse;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * GET /api/calendar end to end. Every test runs as a fresh user, because the
 * calendar (and its company colors) covers everything the user owns.
 */
class CalendarIntegrationTest extends IntegrationTestBase {

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final String PASSWORD = "calendar-password-123";
    private static final ZoneId JERUSALEM = ZoneId.of("Asia/Jerusalem");

    @LocalServerPort
    private int port;

    @Autowired
    private TestDataSupport testData;

    private String email;
    private TestApiClient client;

    @BeforeEach
    void setUp() throws Exception {
        email = "calendar-" + System.nanoTime() + "-" + SEQ.incrementAndGet() + "@jobhunter.local";
        client = login(email);
    }

    @Test
    void requiresAuthentication() throws Exception {
        assertThat(new TestApiClient(port).get("/api/calendar").statusCode()).isEqualTo(401);
    }

    @Test
    void returnsTheContractShapeWithWeeksStartingOnSundays() throws Exception {
        int app = addInterview("Shape Co", "Backend Engineer");
        LocalDate wednesday = thisSunday().plusDays(3);
        addStage(app, "Technical Interview", at(wednesday, 14, 0), at(wednesday, 15, 0), "Dana", null, null);

        String body = calendar("?timezone=Asia/Jerusalem");

        assertThat(JsonPath.<Map<String, Object>>read(body, "$").keySet())
                .containsExactly("today", "timezone", "companyColors", "weeks", "events", "idle", "advanced", "advancedCancelled", "waiting");
        LocalDate today = LocalDate.parse(JsonPath.read(body, "$.today"));
        assertThat(today).isEqualTo(LocalDate.now(JERUSALEM));
        assertThat(JsonPath.<String>read(body, "$.timezone")).isEqualTo("Asia/Jerusalem");
        assertThat(JsonPath.<Boolean>read(body, "$.companyColors")).isFalse();
        assertThat(JsonPath.<List<String>>read(body, "$.weeks[*].key")).containsExactly("current");
        assertThat(JsonPath.<List<String>>read(body, "$.weeks[*].title")).containsExactly("This week");
        LocalDate current = LocalDate.parse(JsonPath.read(body, "$.weeks[0].start"));
        assertThat(current.getDayOfWeek()).isEqualTo(DayOfWeek.SUNDAY);
        assertThat(current).isBeforeOrEqualTo(today).isAfter(today.minusDays(7));

        Map<String, Object> event = events(body).get(0);
        assertThat(event.keySet()).containsExactly("applicationId", "stageId", "company", "jobTitle", "stage", "date", "start", "end",
                "interviewers", "where", "outcome", "archived", "colorKey");
        assertThat(event).containsEntry("applicationId", app).containsEntry("company", "Shape Co")
                .containsEntry("jobTitle", "Backend Engineer").containsEntry("stage", "Technical Interview")
                .containsEntry("date", wednesday.toString()).containsEntry("start", "14:00").containsEntry("end", "15:00")
                .containsEntry("interviewers", "Dana").containsEntry("where", "").containsEntry("outcome", "")
                .containsEntry("archived", false).containsEntry("colorKey", null);
        assertThat(event.get("stageId")).isInstanceOf(Integer.class);
    }

    @Test
    void showsFourWeeksAgoSundayThroughNextWeeksSaturdaySortedByDateAndStart() throws Exception {
        int app = addInterview("Edge Co", "Engineer");
        LocalDate previousSunday = thisSunday().minusWeeks(4);
        LocalDate nextSaturday = thisSunday().plusDays(13);
        addStage(app, "Too late", at(nextSaturday.plusDays(1), 0, 0), null, null, null, null);
        addStage(app, "Last minute", at(nextSaturday, 23, 59), null, null, null, null);
        addStage(app, "Afternoon", at(thisSunday(), 15, 0), null, null, null, null);
        addStage(app, "First minute", at(previousSunday, 0, 0), null, null, null, null);
        addStage(app, "Too early", at(previousSunday.minusDays(1), 23, 59), null, null, null, null);
        addStage(app, "Morning", at(thisSunday(), 9, 30), null, null, null, null);

        List<Map<String, Object>> events = events(calendar("?timezone=Asia/Jerusalem"));

        assertThat(events).extracting(e -> e.get("stage"))
                .containsExactly("First minute", "Morning", "Afternoon", "Last minute");
        assertThat(events).extracting(e -> e.get("date") + " " + e.get("start")).containsExactly(
                previousSunday + " 00:00", thisSunday() + " 09:30", thisSunday() + " 15:00", nextSaturday + " 23:59");
    }

    @Test
    void showsThisWeekAlwaysAndNextAndPastWeeksOnlyWithAppointments() throws Exception {
        int app = addInterview("Weeks Co", "Engineer");
        LocalDate sunday = thisSunday();

        String empty = calendar("?timezone=Asia/Jerusalem");
        assertThat(JsonPath.<List<String>>read(empty, "$.weeks[*].key")).containsExactly("current");

        addStage(app, "Next", at(sunday.plusDays(8), 10, 0), null, null, null, null);
        addStage(app, "Three ago", at(sunday.minusWeeks(3).plusDays(2), 10, 0), null, null, null, null);
        addStage(app, "Four ago", at(sunday.minusWeeks(4), 10, 0), null, null, null, null);
        addStage(app, "Five ago", at(sunday.minusWeeks(5).plusDays(2), 10, 0), null, null, null, null);

        String body = calendar("?timezone=Asia/Jerusalem");
        assertThat(JsonPath.<List<String>>read(body, "$.weeks[*].key"))
                .containsExactly("next", "current", "weeks-ago-3", "weeks-ago-4");
        assertThat(JsonPath.<List<String>>read(body, "$.weeks[*].title"))
                .containsExactly("Next week", "This week", "3 weeks ago", "4 weeks ago");
        assertThat(JsonPath.<List<String>>read(body, "$.weeks[*].start")).containsExactly(sunday.plusWeeks(1).toString(),
                sunday.toString(), sunday.minusWeeks(3).toString(), sunday.minusWeeks(4).toString());
        assertThat(events(body)).extracting(e -> e.get("stage")).containsExactly("Four ago", "Three ago", "Next");

        addStage(app, "Last", at(sunday.minusDays(3), 10, 0), null, null, null, null);
        assertThat(JsonPath.<List<String>>read(calendar("?timezone=Asia/Jerusalem"), "$.weeks[*].title"))
                .containsExactly("Next week", "This week", "Last week", "3 weeks ago", "4 weeks ago");
    }

    @Test
    void timesAreInTheRequestedTimezoneOrElseTheSettingsOne() throws Exception {
        int app = addInterview("Zone Co", "Engineer");
        LocalDate utcWednesday = LocalDate.now(ZoneOffset.UTC).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)).plusDays(3);
        Instant start = utcWednesday.atTime(23, 30).toInstant(ZoneOffset.UTC);
        addStage(app, "Late call", start, start.plus(45, ChronoUnit.MINUTES), null, null, null);
        assertThat(client.putJson("/api/settings", """
                {"theme":"SYSTEM","timezone":"Asia/Tokyo","visibleBoardStatuses":["NEW"],"minimumFitScore":70}
                """).statusCode()).isEqualTo(200);

        String fromSettings = calendar("");
        ZonedDateTime tokyo = start.atZone(ZoneId.of("Asia/Tokyo"));
        assertThat(JsonPath.<String>read(fromSettings, "$.timezone")).isEqualTo("Asia/Tokyo");
        assertThat(JsonPath.<String>read(fromSettings, "$.today")).isEqualTo(LocalDate.now(ZoneId.of("Asia/Tokyo")).toString());
        assertThat(events(fromSettings).get(0)).containsEntry("date", tokyo.toLocalDate().toString())
                .containsEntry("start", "08:30").containsEntry("end", "09:15");

        String requested = calendar("?timezone=America/New_York");
        ZonedDateTime newYork = start.atZone(ZoneId.of("America/New_York"));
        assertThat(JsonPath.<String>read(requested, "$.timezone")).isEqualTo("America/New_York");
        assertThat(events(requested).get(0)).containsEntry("date", newYork.toLocalDate().toString())
                .containsEntry("start", newYork.toLocalTime().toString()).containsEntry("end", newYork.plusMinutes(45).toLocalTime().toString());

        HttpResponse<String> invalid = client.get("/api/calendar?timezone=Mars/Olympus");
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(JsonPath.<String>read(invalid.body(), "$.message")).contains("Unknown timezone: Mars/Olympus");
    }

    @Test
    void onlyInterviewProcessAndArchivedTicketsAreShown() throws Exception {
        LocalDate monday = thisSunday().plusDays(1);
        int hour = 8;
        for (String status : List.of("NEW", "CV_SENT", "INTERVIEW_PROCESS", "OFFER", "REJECTED", "ARCHIVED", "LOW_MATCH")) {
            int app = addJob(status + " Co", "Engineer");
            addStage(app, status + " stage", at(monday, hour++, 0), null, null, null, null);
            setStatus(app, status);
        }

        List<Map<String, Object>> events = events(calendar("?timezone=Asia/Jerusalem"));

        assertThat(events).extracting(e -> e.get("company") + " " + e.get("archived"))
                .containsExactly("INTERVIEW_PROCESS Co false", "ARCHIVED Co true");
    }

    @Test
    void stageNameAndWhereFollowTheZoomAndOnSiteRules() throws Exception {
        int app = addInterview("Where Co", "Engineer");
        LocalDate tuesday = thisSunday().plusDays(2);
        addStage(app, "Technical Interview, Zoom", at(tuesday, 9, 0), null, null, "Bring code", null);
        addStage(app, "Zoom intro", at(tuesday, 10, 0), null, null, null, null);
        addStage(app, "On-Site Interview", at(tuesday, 11, 0), null, "Dana, Eli", "  Tel Aviv office  ", "Passed");
        addStage(app, "On-Site Final", at(tuesday, 12, 0), null, null, "x".repeat(60), null);
        addStage(app, "On-Site Panel", at(tuesday, 13, 0), null, null, "y".repeat(59), null);
        addStage(app, "On-Site Lunch", at(tuesday, 14, 0), null, null, "   ", null);
        addStage(app, "HR call", at(tuesday, 15, 0), null, null, "Short note", null);

        List<Map<String, Object>> events = events(calendar("?timezone=Asia/Jerusalem"));

        assertThat(events).extracting(e -> e.get("stage") + "|" + e.get("where")).containsExactly(
                "Technical Interview|Zoom", "Zoom intro|Zoom", "On-Site Interview|Tel Aviv office", "On-Site Final|",
                "On-Site Panel|" + "y".repeat(59), "On-Site Lunch|", "HR call|");
        assertThat(events.get(2)).containsEntry("interviewers", "Dana, Eli").containsEntry("outcome", "Passed");
        assertThat(events.get(0)).containsEntry("interviewers", "").containsEntry("end", null);
    }

    @Test
    void statusLinesListIdleCompaniesWithTheirPastMeetingsAndWaitingCompanies() throws Exception {
        Instant lastMonth = Instant.now().minus(30, ChronoUnit.DAYS);
        int idle = addInterview("Idle Co", "Engineer");
        addStage(idle, "Old interview", lastMonth, null, null, null, null);
        int idleToo = addInterview("another Idle Co", "Engineer");
        addStage(idleToo, "Earlier", Instant.now().minus(1, ChronoUnit.HOURS), null, null, null, null);
        int busy = addInterview("Busy Co", "Engineer");
        addStage(busy, "Next interview", Instant.now().plus(2, ChronoUnit.DAYS), null, null, null, null);
        addStage(busy, "Undated with outcome", null, null, null, "notes", "Cancelled");
        // Its only upcoming meeting is cancelled (either spelling, any case), so it counts as nothing scheduled.
        int cancelled = addInterview("Cancelled Co", "Engineer");
        addStage(cancelled, "Past call", lastMonth, null, null, null, "Passed");
        addStage(cancelled, "Past call they cancelled", lastMonth, null, null, null, "Cancelled");
        addStage(cancelled, "Next interview", Instant.now().plus(2, ChronoUnit.DAYS), null, null, null, "CANCELED by them");
        addInterview("Never Co", "Engineer");
        int twice = addInterview("Zulu Idle Co", "Engineer");
        addStage(twice, "First", lastMonth, null, null, null, null);
        addStage(twice, "Second", lastMonth, null, null, null, null);
        int neverWithStage = addInterview("Zeta Never Co", "Engineer");
        addStage(neverWithStage, "Phone screen", null, null, null, null, "Skipped");
        int waiting = addInterview("Waiting Co", "Engineer");
        addStage(waiting, "Phone screen", null, null, null, "  after the holidays ", null);
        addStage(waiting, "Home assignment", null, null, null, null, null);
        // An upcoming meeting after at least two that took place (a cancelled one doesn't count): advanced.
        int advanced = addInterview("Advanced Co", "Engineer");
        addStage(advanced, "Call", lastMonth, null, null, null, null);
        addStage(advanced, "Technical", lastMonth, null, null, null, "Passed");
        addStage(advanced, "Cancelled call", lastMonth, null, null, null, "Cancelled");
        addStage(advanced, "Home assignment review", Instant.now().minus(1, ChronoUnit.DAYS), null, null, null, null);
        addStage(advanced, "Final", Instant.now().plus(3, ChronoUnit.DAYS), null, null, null, null);
        addStage(advanced, "Offer talk", Instant.now().plus(5, ChronoUnit.DAYS), null, null, null, null);
        addStage(advanced, "Cancelled future call", Instant.now().plus(4, ChronoUnit.DAYS), null, null, null, "Cancelled");
        // Exactly two past meetings: advanced too.
        int early = addInterview("Ab Early Co", "Engineer");
        addStage(early, "Call", lastMonth, null, null, null, null);
        addStage(early, "Technical", lastMonth, null, null, null, null);
        addStage(early, "Next", Instant.now().plus(3, ChronoUnit.DAYS), null, null, null, null);
        int archived = addJob("Archived Co", "Engineer");
        addStage(archived, "Never happened", null, null, null, "note", null);
        // Process cancelled after three meetings that took place (a cancelled one doesn't count): listed.
        int farCancelled = addJob("Far Cancelled Co", "Engineer");
        addStage(farCancelled, "Call", lastMonth, null, null, null, null);
        addStage(farCancelled, "Technical", lastMonth, null, null, null, "Passed");
        addStage(farCancelled, "Cancelled call", lastMonth, null, null, null, "Cancelled");
        addStage(farCancelled, "Final", Instant.now().minus(2, ChronoUnit.DAYS), null, null, null, null);
        setStatus(farCancelled, "ARCHIVED");
        // Only two: not listed.
        int nearCancelled = addJob("Near Cancelled Co", "Engineer");
        addStage(nearCancelled, "Call", lastMonth, null, null, null, null);
        addStage(nearCancelled, "Technical", lastMonth, null, null, null, null);
        setStatus(nearCancelled, "ARCHIVED");
        setStatus(archived, "ARCHIVED");

        String body = calendar("?timezone=Asia/Jerusalem");

        // Each with its past meetings that were not cancelled, most first, then by name. Waiting Co never had a date either, but is already listed as waiting.
        assertThat(JsonPath.<List<String>>read(body, "$.idle"))
                .containsExactly("Zulu Idle Co (2)", "another Idle Co (1)", "Cancelled Co (1)", "Idle Co (1)", "Never Co (0)", "Zeta Never Co (0)");
        assertThat(JsonPath.<List<String>>read(body, "$.advancedCancelled")).containsExactly("Far Cancelled Co (3)");
        assertThat(JsonPath.<List<String>>read(body, "$.advanced")).containsExactly("Advanced Co (3+2)", "Ab Early Co (2+1)");
        assertThat(JsonPath.<List<String>>read(body, "$.waiting"))
                .containsExactly("Waiting Co – Phone screen (after the holidays)", "Waiting Co – Home assignment");
    }

    @Test
    void withColorsOffEveryColorKeyIsNullAndNothingIsStored() throws Exception {
        int app = addInterview("Plain Co", "Engineer");
        addStage(app, "Interview", at(thisSunday().plusDays(1), 10, 0), null, null, null, null);

        String body = calendar("?timezone=Asia/Jerusalem");

        assertThat(JsonPath.<Boolean>read(body, "$.companyColors")).isFalse();
        assertThat(events(body)).extracting(e -> e.get("colorKey")).containsOnlyNulls().hasSize(1);
        assertThat(colorRows()).isEmpty();
    }

    @Test
    void newCompaniesTakeTheFirstFreePaletteKeysAlphabeticallyAndExistingColorsAreKept() throws Exception {
        enableColors(true);
        LocalDate monday = thisSunday().plusDays(1);
        int bravo = addInterview("Bravo", "Engineer");
        int alpha = addInterview("alpha", "Engineer");
        int charlie = addInterview("Charlie", "Engineer");
        int cato = addInterview("Catonetworks", "Engineer");
        for (int app : new int[] {bravo, alpha, charlie, cato}) {
            addStage(app, "Interview", at(monday, 10, 0), null, null, null, null);
        }
        int offScreen = addInterview("Off Screen Co", "Engineer");
        addStage(offScreen, "Long ago", Instant.now().minus(60, ChronoUnit.DAYS), null, null, null, null);
        insertColor(charlie, "c0");
        insertColor(cato, "c-cato");

        String body = calendar("?timezone=Asia/Jerusalem");

        assertThat(JsonPath.<Boolean>read(body, "$.companyColors")).isTrue();
        assertThat(colorsByCompany(body)).containsExactlyInAnyOrderEntriesOf(
                Map.of("alpha", "c1", "Bravo", "c2", "Charlie", "c0", "Catonetworks", "c-cato"));
        // Only companies shown get a color.
        assertThat(colorRows()).containsExactlyInAnyOrder("alpha=c1", "Bravo=c2", "Catonetworks=c-cato", "Charlie=c0");

        // A later refresh keeps every stored color; a company new to the calendar takes the next free key.
        int delta = addInterview("Delta", "Engineer");
        addStage(delta, "Interview", at(monday, 11, 0), null, null, null, null);
        assertThat(colorsByCompany(calendar("?timezone=Asia/Jerusalem"))).containsExactlyInAnyOrderEntriesOf(
                Map.of("alpha", "c1", "Bravo", "c2", "Charlie", "c0", "Catonetworks", "c-cato", "Delta", "c4"));
    }

    @Test
    void whenThePaletteIsFullOnlyAnOffScreenArchivedCompanysKeyIsReused() throws Exception {
        enableColors(true);
        LocalDate monday = thisSunday().plusDays(1);
        List<String> palette = CalendarService.PALETTE;
        List<Integer> holders = new ArrayList<>();
        for (int i = 0; i < palette.size(); i++) {
            int app = addInterview("Holder " + palette.get(i), "Engineer");
            holders.add(app);
            insertColor(app, palette.get(i));
        }
        // c0: archived-only but shown this week. c5: an archived ticket, but the company also has an active one.
        // c6: archived-only and off screen, so the only reusable key. Every other key: active companies (no stages at all).
        addStage(holders.get(0), "Shown", at(monday, 9, 0), null, null, null, null);
        setStatus(holders.get(0), "ARCHIVED");
        setStatus(holders.get(4), "ARCHIVED");
        addJobAt(holders.get(4), "Second Role");
        addStage(holders.get(5), "Long ago", Instant.now().minus(60, ChronoUnit.DAYS), null, null, null, null);
        setStatus(holders.get(5), "ARCHIVED");
        int newcomer = addInterview("New Co", "Engineer");
        addStage(newcomer, "Interview", at(monday, 10, 0), null, null, null, null);
        int latecomer = addInterview("Newer Co", "Engineer");
        addStage(latecomer, "Interview", at(monday, 11, 0), null, null, null, null);

        String body = calendar("?timezone=Asia/Jerusalem");

        Map<String, String> shown = colorsByCompany(body);
        assertThat(shown).containsEntry("Holder c0", "c0").containsEntry("New Co", "c6");
        // Nothing left that no active or on-screen company holds: no color rather than a shared one.
        assertThat(shown).containsEntry("Newer Co", null);
        assertThat(colorRows()).contains("Holder c5=c5", "Holder c6=c6", "New Co=c6").noneMatch(row -> row.startsWith("Newer Co="));
    }

    @Test
    void turningColorsOffHidesThemWithoutAssigningOrDeletingAny() throws Exception {
        enableColors(true);
        LocalDate monday = thisSunday().plusDays(1);
        int first = addInterview("First Co", "Engineer");
        addStage(first, "Interview", at(monday, 10, 0), null, null, null, null);
        calendar("?timezone=Asia/Jerusalem");
        enableColors(false);
        int second = addInterview("Second Co", "Engineer");
        addStage(second, "Interview", at(monday, 11, 0), null, null, null, null);

        String body = calendar("?timezone=Asia/Jerusalem");

        assertThat(JsonPath.<Boolean>read(body, "$.companyColors")).isFalse();
        assertThat(events(body)).extracting(e -> e.get("colorKey")).containsOnlyNulls().hasSize(2);
        assertThat(colorRows()).containsExactly("First Co=c0");
    }

    @Test
    void concurrentRequestsAssignEachCompanyOneColor() throws Exception {
        enableColors(true);
        LocalDate monday = thisSunday().plusDays(1);
        for (String company : List.of("Para A", "Para B", "Para C")) {
            addStage(addInterview(company, "Engineer"), "Interview", at(monday, 10, 0), null, null, null, null);
        }
        TestApiClient second = new TestApiClient(port);
        assertThat(second.login(email, PASSWORD).statusCode()).isEqualTo(200);

        CompletableFuture<HttpResponse<String>> one = CompletableFuture.supplyAsync(() -> get(client));
        CompletableFuture<HttpResponse<String>> two = CompletableFuture.supplyAsync(() -> get(second));

        assertThat(one.get().statusCode()).isEqualTo(200);
        assertThat(two.get().statusCode()).isEqualTo(200);
        assertThat(colorRows()).containsExactlyInAnyOrder("Para A=c0", "Para B=c1", "Para C=c2");
        assertThat(colorsByCompany(one.get().body())).isEqualTo(colorsByCompany(two.get().body()));
    }

    @Test
    void anotherUsersTicketsAndColorsNeverAppear() throws Exception {
        enableColors(true);
        LocalDate monday = thisSunday().plusDays(1);
        int mine = addInterview("Shared Name Co", "Engineer");
        addStage(mine, "My interview", at(monday, 10, 0), null, null, null, null);
        addInterview("My Never Co", "Engineer");

        TestApiClient mineClient = client;
        String otherEmail = "calendar-other-" + System.nanoTime() + "-" + SEQ.incrementAndGet() + "@jobhunter.local";
        client = login(otherEmail);
        enableColors(true);
        int theirs = addInterview("Shared Name Co", "Engineer");
        addStage(theirs, "Their interview", at(monday, 12, 0), null, null, null, null);
        int theirOther = addInterview("Their Co", "Engineer");
        addStage(theirOther, "Their other interview", at(monday, 13, 0), null, null, null, null);
        addStage(theirOther, "Their waiting", null, null, null, null, null);
        addInterview("Their Never Co", "Engineer");
        String theirBody = calendar("?timezone=Asia/Jerusalem");

        client = mineClient;
        String myBody = calendar("?timezone=Asia/Jerusalem");

        assertThat(events(myBody)).extracting(e -> e.get("stage")).containsExactly("My interview");
        assertThat(JsonPath.<List<String>>read(myBody, "$.idle")).contains("My Never Co (0)").noneMatch(company -> company.startsWith("Their"));
        assertThat(JsonPath.<List<String>>read(myBody, "$.waiting")).isEmpty();
        // Each user's palette starts from c0, whatever the other holds.
        assertThat(colorsByCompany(myBody)).containsExactlyEntriesOf(Map.of("Shared Name Co", "c0"));
        assertThat(colorsByCompany(theirBody)).containsExactlyInAnyOrderEntriesOf(Map.of("Shared Name Co", "c0", "Their Co", "c1"));
        assertThat(events(theirBody)).extracting(e -> e.get("stage")).doesNotContain("My interview");
    }

    // --- helpers -------------------------------------------------------------

    private TestApiClient login(String userEmail) throws Exception {
        testData.createUserIfMissing(userEmail, PASSWORD);
        TestApiClient api = new TestApiClient(port);
        assertThat(api.login(userEmail, PASSWORD).statusCode()).isEqualTo(200);
        return api;
    }

    private static LocalDate thisSunday() {
        return LocalDate.now(JERUSALEM).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY));
    }

    private static Instant at(LocalDate date, int hour, int minute) {
        return date.atTime(LocalTime.of(hour, minute)).atZone(JERUSALEM).toInstant();
    }

    private int addJob(String company, String title) throws Exception {
        HttpResponse<String> response = client.postJson("/api/board/jobs",
                "{\"title\":" + TestApiClient.jsonString(title) + ",\"companyName\":" + TestApiClient.jsonString(company) + "}");
        assertThat(response.statusCode()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.id");
    }

    private int addInterview(String company, String title) throws Exception {
        int app = addJob(company, title);
        setStatus(app, "INTERVIEW_PROCESS");
        return app;
    }

    /** A second Interview Process ticket at the company of {@code applicationId}. */
    private void addJobAt(int applicationId, String title) throws Exception {
        String company = testData.strings("SELECT c.name FROM applications a JOIN jobs j ON j.id = a.job_id "
                + "JOIN companies c ON c.id = j.company_id WHERE a.id = ?", applicationId).get(0);
        addInterview(company, title);
    }

    private void setStatus(int applicationId, String status) throws Exception {
        assertThat(client.patchJson("/api/applications/" + applicationId + "/status", "{\"statusCode\":\"" + status + "\"}")
                .statusCode()).isEqualTo(200);
    }

    private void addStage(int applicationId, String name, Instant start, Instant end, String interviewers, String notes, String outcome)
            throws Exception {
        String json = "{\"name\":" + TestApiClient.jsonString(name)
                + ",\"scheduledAt\":" + (start == null ? "null" : "\"" + start + "\"")
                + ",\"scheduledEndAt\":" + (end == null ? "null" : "\"" + end + "\"")
                + ",\"interviewerNames\":" + TestApiClient.jsonString(interviewers)
                + ",\"notes\":" + TestApiClient.jsonString(notes)
                + ",\"outcome\":" + TestApiClient.jsonString(outcome) + "}";
        assertThat(client.postJson("/api/applications/" + applicationId + "/stages", json).statusCode()).isEqualTo(201);
    }

    private void enableColors(boolean on) throws Exception {
        assertThat(client.putJson("/api/settings", "{\"theme\":\"SYSTEM\",\"timezone\":\"UTC\",\"visibleBoardStatuses\":[\"NEW\"],"
                + "\"minimumFitScore\":70,\"calendarCompanyColors\":" + on + "}").statusCode()).isEqualTo(200);
    }

    private void insertColor(int applicationId, String colorKey) {
        testData.update("INSERT INTO company_colors (user_id, company_id, color_key) SELECT j.user_id, j.company_id, ? "
                + "FROM applications a JOIN jobs j ON j.id = a.job_id WHERE a.id = ?", colorKey, applicationId);
    }

    /** "company=key" for every color the current test user's companies hold. */
    private List<String> colorRows() {
        return testData.strings("SELECT c.name || '=' || cc.color_key FROM company_colors cc JOIN companies c ON c.id = cc.company_id "
                + "WHERE cc.user_id = ? ORDER BY c.name", testData.userId(email));
    }

    private String calendar(String query) throws Exception {
        HttpResponse<String> response = client.get("/api/calendar" + query);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response.body();
    }

    private static HttpResponse<String> get(TestApiClient api) {
        try {
            return api.get("/api/calendar?timezone=Asia/Jerusalem");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Map<String, Object>> events(String body) {
        return JsonPath.read(body, "$.events");
    }

    private static Map<String, String> colorsByCompany(String body) {
        Map<String, String> colors = new HashMap<>();
        events(body).forEach(event -> colors.put((String) event.get("company"), (String) event.get("colorKey")));
        return colors;
    }
}

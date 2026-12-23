package dev.erezalkalay.jobhunter.jobdata;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.erezalkalay.jobhunter.application.Application;
import dev.erezalkalay.jobhunter.application.UserStatusLabel;
import dev.erezalkalay.jobhunter.excludedcompany.ExcludedCompany;
import dev.erezalkalay.jobhunter.job.Job;
import dev.erezalkalay.jobhunter.searchprompt.SearchPrompt;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Job/Board data export, format version 3: a logical, self-contained tree of
 * one user's jobs. It deliberately contains no database ids and no user
 * identity — relationships are expressed by nesting (a job holds its
 * application, the application its stages and status history), and each job
 * carries a file-local {@code ref}. The same records are the export output
 * and the (strictly validated) import input. Size limits mirror the current
 * columns and request limits, so a valid file can always be restored.
 *
 * <p>Version 2 replaced version 1's single {@code location} of a job with the
 * independent {@code country} and {@code city}. Version 1 files are still
 * accepted (see {@link ExportedJob#location()}): their location becomes the
 * city, as is, and country stays empty, exactly like the V6 database migration.
 */
public record JobDataV2(
        @NotNull String format,
        @NotNull Integer formatVersion,
        @NotNull Instant exportedAt,
        @NotNull @Size(max = MAX_JOBS) List<@NotNull @Valid ExportedJob> jobs,
        @Valid ExportedSettings settings,
        @Size(max = MAX_LIST_ITEMS) List<@NotNull @Valid ExportedStatusLabel> statusLabels,
        @Size(max = MAX_JOBS) List<@NotNull @Valid ExportedCompanyColor> companyColors,
        @Size(max = MAX_EXCLUDED_COMPANIES) List<@NotNull @Size(max = ExcludedCompany.NAME_MAX_LENGTH) String> excludedCompanies,
        @Size(max = SearchPrompt.PROMPT_MAX_LENGTH) String searchPrompt
) {

    public static final String FORMAT = "job-hunter-jobs";
    public static final int VERSION = 3;
    public static final int LEGACY_VERSION_2 = 2;
    /** The previous format version, still importable (see {@link ExportedJob#location()}). */
    public static final int LEGACY_VERSION_1 = 1;

    static final int MAX_JOBS = 10_000;
    static final int MAX_STAGES = 500;
    static final int MAX_HISTORY = 2_000;
    static final int MAX_LIST_ITEMS = 500;
    static final int MAX_EXCLUDED_COMPANIES = 10_000;
    static final int NOTES = Application.NOTES_MAX_LENGTH;

    /**
     * A job and the current user's tracking of it. {@code ref} is unique within the file only.
     *
     * <p>{@code location} is input-only, for version 1 files (where it is the
     * job's single location, restored as the city): it is never written (always
     * null on export, and null values of it are omitted), and the import refuses
     * it in a version 2 file, as it refuses {@code country}/{@code city} in a
     * version 1 file.
     */
    public record ExportedJob(
            @NotNull @Pattern(regexp = "[A-Za-z0-9._-]{1,64}") String ref,
            @NotBlank @Size(max = 255) String title,
            @Valid ExportedCompany company,
            @Size(max = Job.DESCRIPTION_MAX_LENGTH) String description,
            @NotNull Boolean descriptionDiscarded,
            @Size(max = 255) String country,
            @Size(max = 255) String city,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Size(max = 255) String location,
            @Size(max = 100) String workModel,
            @Size(max = 1000) String url,
            @PositiveOrZero Integer salaryMin,
            @PositiveOrZero Integer salaryMax,
            @Size(max = 10) String currency,
            @Size(max = Job.SOURCE_MAX_LENGTH) String source,
            @Size(max = 255) String externalId,
            @NotNull Instant discoveredAt,
            @NotNull Instant createdAt,
            @NotNull Instant updatedAt,
            @NotNull @Valid ExportedApplication application,
            @Valid ExportedAiMatch aiMatch
    ) {
    }

    public record ExportedCompany(
            @NotBlank @Size(max = 255) String name,
            @Size(max = 500) String website,
            @Size(max = NOTES) String notes
    ) {
    }

    /** The Board ticket: status, order, star, notes and its full history. */
    public record ExportedApplication(
            @NotBlank @Size(max = 50) String status,
            @NotNull Integer boardPosition,
            @NotNull Boolean starred,
            @Size(max = NOTES) String notes,
            Instant appliedAt,
            @NotNull Instant createdAt,
            @NotNull Instant updatedAt,
            @NotNull @Size(max = MAX_HISTORY) List<@NotNull @Valid ExportedStatusChange> statusHistory,
            @NotNull @Size(max = MAX_STAGES) List<@NotNull @Valid ExportedStage> stages
    ) {
    }

    public record ExportedStatusChange(
            @NotBlank @Size(max = 50) String status,
            @NotNull Instant enteredAt,
            @Size(max = NOTES) String notes
    ) {
    }

    public record ExportedStage(
            @NotBlank @Size(max = 255) String name,
            Instant scheduledAt,
            Instant scheduledEndAt,
            @Size(max = 500) String interviewerNames,
            @Size(max = NOTES) String notes,
            @Size(max = 255) String outcome,
            @NotNull Instant createdAt,
            @NotNull Instant updatedAt
    ) {
    }

    /**
     * The user's AI evaluation of the job. No CV reference and no reuse
     * fingerprint: both identify rows of this database (the CV is not
     * exported), so a restored match is shown but never reused as a cache hit.
     */
    public record ExportedAiMatch(
            @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal fitScore,
            @NotNull @Size(max = MAX_LIST_ITEMS) List<@NotNull @Size(max = 1000) String> matchingSkills,
            @NotNull @Size(max = MAX_LIST_ITEMS) List<@NotNull @Size(max = 1000) String> missingSkills,
            @NotNull @Size(max = MAX_LIST_ITEMS) List<@NotNull @Size(max = 1000) String> concerns,
            @NotBlank @Size(max = 30) String provider,
            @Size(max = 100) String model,
            Instant evaluatedAt,
            @NotNull Instant createdAt
    ) {
    }

    public record ExportedSettings(
            @NotBlank @Pattern(regexp = "SYSTEM|LIGHT|DARK", message = "must be one of SYSTEM, LIGHT, DARK") String theme,
            @NotBlank @Size(max = 100) String timezone,
            @NotEmpty @Size(max = MAX_LIST_ITEMS) List<@NotBlank @Size(max = 50) String> visibleBoardStatuses,
            @NotNull @Min(0) @Max(100) Integer minimumFitScore,
            @Size(max = 20) String aiProvider,
            @Size(max = 100) String aiModel,
            @NotNull Boolean calendarCompanyColors
    ) {
    }

    public record ExportedStatusLabel(
            @NotBlank @Size(max = 50) String status,
            @NotBlank @Size(max = UserStatusLabel.LABEL_MAX_LENGTH) String label
    ) {
    }

    public record ExportedCompanyColor(
            @NotBlank @Size(max = 255) String companyName,
            @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,30}") String colorKey
    ) {
    }
}

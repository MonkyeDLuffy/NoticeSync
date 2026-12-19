package app.noticesync.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** How a personal notice entered the inbox. */
enum class PersonalNoticeSource(val label: String) {
    PDF("PDF"),
    TEXT("Pasted text"),
    MANUAL("Created"),
    WHATSAPP("WhatsApp"),
    GROUP("Group"),
}

/** The user's saved class identity used to judge notice relevance. */
data class AudienceProfile(
    val courseBranch: String,
    val batchYear: Int,
    val section: String,
    val groupType: GroupType = GroupType.NONE,
    val groupValue: String? = null,
) {
    companion object {
        fun from(profile: Profile): AudienceProfile = AudienceProfile(
            courseBranch = profile.courseBranch,
            batchYear = profile.batchYear,
            section = profile.section,
            groupType = profile.groupType,
            groupValue = AcademicGroup.normalizeValue(profile.groupType, profile.groupValue),
        )
    }
}

/** Relevance of an imported/created notice to the signed-in user's class profile. */
enum class NoticeRelevance(val label: String) {
    FOR_YOU("For you"),
    NOT_YOURS("Not yours"),
    NEEDS_REVIEW("Needs review");

    companion object {
        fun fromStorage(value: String): NoticeRelevance =
            entries.firstOrNull { it.name == value } ?: NEEDS_REVIEW
    }
}

/** The user's confirmed per-notice relevance decision (account-scoped, persists after relaunch). */
enum class ReviewDecision(val label: String) {
    NONE("Unreviewed"),
    FOR_ME("For me"),
    NOT_FOR_ME("Not for me");

    companion object {
        fun fromStorage(value: String): ReviewDecision =
            entries.firstOrNull { it.name == value } ?: NONE
    }
}

@Entity(
    tableName = "personal_notices",
    indices = [
        Index(value = ["userId"]),
        Index(value = ["userId", "updatedAt"]),
    ],
)
data class PersonalNoticeEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val title: String,
    val body: String,
    /** Cleaned original extracted text, kept locally for imported notices. Null for manual notices. */
    val originalText: String?,
    val intendedAudience: String,
    val deadlineIso: String?,
    val relevance: String,
    /** The user's confirmed review decision: NONE, FOR_ME, or NOT_FOR_ME. Default NONE. */
    val reviewDecision: String,
    val source: String,
    val sourceName: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** Newline-separated import review notes; empty when none. */
    val reviewFlags: String = "",
    /** Comma-separated admin-set reminder offsets in minutes; empty when none. */
    val adminReminderOffsets: String = "",
)

/** UI-facing personal notice. Never sent to the Worker. */
data class PersonalNotice(
    val id: String,
    val userId: String,
    val title: String,
    val body: String,
    /** Cleaned original extracted text, kept locally for imported notices. Null for manual notices. */
    val originalText: String?,
    val intendedAudience: String,
    val deadlineIso: String?,
    val relevance: NoticeRelevance,
    /** The user's confirmed per-notice review decision. */
    val reviewDecision: ReviewDecision,
    val source: PersonalNoticeSource,
    val sourceName: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** Import review notes shown in detail/review until resolved or edited. */
    val reviewFlags: List<String> = emptyList(),
    /** Admin-set countdown offsets in minutes from the source group notice. */
    val adminReminderOffsets: List<Long> = emptyList(),
)

fun encodeReviewFlags(flags: List<String>): String = flags
    .map { it.replace(Regex("""\s+"""), " ").trim() }
    .filter { it.isNotBlank() }
    .distinct()
    .joinToString("\n")

fun decodeReviewFlags(raw: String): List<String> = raw
    .lines()
    .map { it.trim() }
    .filter { it.isNotBlank() }

/**
 * Relevance to write during a profile-change recalculation. Returns null when
 * the notice has a saved manual review decision, which must never be flipped
 * by background recalculation.
 */
fun recalculatedRelevanceForProfile(
    decision: ReviewDecision,
    intendedAudience: String,
    profile: AudienceProfile,
): NoticeRelevance? {
    if (decision != ReviewDecision.NONE) return null
    return AudienceMatcher.evaluate(intendedAudience, profile).relevance
}

fun PersonalNoticeEntity.toModel(): PersonalNotice = PersonalNotice(
    id = id,
    userId = userId,
    title = title,
    body = body,
    originalText = originalText,
    intendedAudience = intendedAudience,
    deadlineIso = deadlineIso,
    relevance = NoticeRelevance.fromStorage(relevance),
    reviewDecision = ReviewDecision.fromStorage(reviewDecision),
    source = PersonalNoticeSource.entries.firstOrNull { it.name == source }
        ?: PersonalNoticeSource.MANUAL,
    sourceName = sourceName,
    createdAt = createdAt,
    updatedAt = updatedAt,
    reviewFlags = decodeReviewFlags(reviewFlags),
    adminReminderOffsets = decodeReminderOffsetMinutes(adminReminderOffsets),
)

fun PersonalNotice.toEntity(): PersonalNoticeEntity = PersonalNoticeEntity(
    id = id,
    userId = userId,
    title = title,
    body = body,
    originalText = originalText,
    intendedAudience = intendedAudience,
    deadlineIso = deadlineIso,
    relevance = relevance.name,
    reviewDecision = reviewDecision.name,
    source = source.name,
    sourceName = sourceName,
    createdAt = createdAt,
    updatedAt = updatedAt,
    reviewFlags = encodeReviewFlags(reviewFlags),
    adminReminderOffsets = encodeReminderOffsetMinutes(adminReminderOffsets),
)

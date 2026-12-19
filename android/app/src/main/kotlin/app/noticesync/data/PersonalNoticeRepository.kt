package app.noticesync.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Local-only storage for the personal inbox. Every query is scoped by the
 * signed-in user id; nothing here calls the Worker or shared notices.
 */
class PersonalNoticeRepository(private val dao: PersonalNoticeDao) {

    fun observe(userId: String): Flow<List<PersonalNotice>> =
        dao.observeForUser(userId).map { entities -> entities.map { it.toModel() } }

    suspend fun contains(userId: String, noticeId: String): Boolean =
        dao.getById(noticeId, userId) != null

    suspend fun save(notice: PersonalNotice) {
        dao.upsert(notice.toEntity())
    }

    suspend fun delete(notice: PersonalNotice) {
        dao.delete(notice.id, notice.userId)
    }

    suspend fun restore(notice: PersonalNotice) {
        dao.upsert(notice.toEntity())
    }

    /**
     * Saves the user's confirmed per-notice review decision (FOR_ME / NOT_FOR_ME /
     * NONE). This decision is account-scoped and persists after relaunch.
     */
    suspend fun setReviewDecision(userId: String, noticeId: String, decision: ReviewDecision) {
        dao.updateReviewDecision(noticeId, userId, decision.name)
    }

    /** Re-evaluates every local notice after the class profile changes. Notices the
     * user has already reviewed (FOR_ME / NOT_FOR_ME) are left as-is so a saved
     * decision is never flipped by background recalculation. */
    suspend fun recalculateForProfile(userId: String, profile: AudienceProfile) {
        dao.getForUser(userId).forEach { entity ->
            val decision = ReviewDecision.fromStorage(entity.reviewDecision)
            val relevance = recalculatedRelevanceForProfile(
                decision,
                entity.intendedAudience,
                profile,
            ) ?: return@forEach
            if (relevance.name != entity.relevance) {
                dao.updateRelevance(entity.id, userId, relevance.name)
            }
        }
    }
}

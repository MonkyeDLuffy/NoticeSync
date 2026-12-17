package app.noticesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonalNoticeDao {

    @Query(
        "SELECT * FROM personal_notices WHERE userId = :userId " +
            "ORDER BY updatedAt DESC",
    )
    fun observeForUser(userId: String): Flow<List<PersonalNoticeEntity>>

    @Query("SELECT * FROM personal_notices WHERE userId = :userId ORDER BY updatedAt DESC")
    suspend fun getForUser(userId: String): List<PersonalNoticeEntity>

    @Query("SELECT * FROM personal_notices WHERE id = :id AND userId = :userId LIMIT 1")
    suspend fun getById(id: String, userId: String): PersonalNoticeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(notice: PersonalNoticeEntity)

    @Query("DELETE FROM personal_notices WHERE id = :id AND userId = :userId")
    suspend fun delete(id: String, userId: String)

    @Query(
        "UPDATE personal_notices SET relevance = :relevance " +
            "WHERE id = :id AND userId = :userId",
    )
    suspend fun updateRelevance(id: String, userId: String, relevance: String)

    @Query(
        "UPDATE personal_notices SET reviewDecision = :reviewDecision " +
            "WHERE id = :id AND userId = :userId",
    )
    suspend fun updateReviewDecision(id: String, userId: String, reviewDecision: String)
}

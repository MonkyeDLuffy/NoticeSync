package app.noticesync.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Records which server-delivered group notices have already been synced into
 * this account's local Room inbox. Kept even if the user later deletes the
 * notice locally so inbox sync is idempotent and never resurrects it.
 */
@Entity(
    tableName = "group_inbox_state",
    primaryKeys = ["userId", "serverNoticeId"],
    indices = [Index(value = ["userId"])],
)
data class GroupInboxStateEntity(
    val userId: String,
    val serverNoticeId: String,
    val syncedAt: Long,
)

@Dao
interface GroupInboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(state: GroupInboxStateEntity): Long

    @Query(
        "SELECT COUNT(*) FROM group_inbox_state WHERE userId = :userId AND serverNoticeId = :serverNoticeId",
    )
    suspend fun countSynced(userId: String, serverNoticeId: String): Int
}

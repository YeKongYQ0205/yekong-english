package io.github.wordbar.data.user

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** 所有待恢复的表随事务一同提交后，其他连接才能读到此令牌。 */
@Entity(tableName = "restore_receipt")
data class RestoreReceipt(val token: String, @PrimaryKey val slot: Int = 1)

// 用同一事务写入的凭据判断恢复是否已提交，进程中断后据此协调设置和用户数据。
@Dao
interface RestoreDao {
    @Query("SELECT token FROM restore_receipt WHERE slot = 1")
    suspend fun committedToken(): String?

    // 槽位 2 指向覆盖恢复前的副本。只合并设置时使用槽位 1，不改变这个指针。
    @Query("SELECT token FROM restore_receipt WHERE slot = 2")
    suspend fun rollbackSlot(): String?

    @Query("INSERT OR REPLACE INTO restore_receipt (slot, token) VALUES (2, :name)")
    suspend fun selectRollbackSlot(name: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun record(receipt: RestoreReceipt)
}

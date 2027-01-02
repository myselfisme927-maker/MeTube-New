package id.ryuuan.metube

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import org.json.JSONArray

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val playlist: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val url: String,
    val title: String,
    val watchedAt: Long = System.currentTimeMillis()
)

@Dao
interface MeTubeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertBookmark(item: BookmarkEntity)

    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun getAllBookmarks(): List<BookmarkEntity>

    @Query("SELECT DISTINCT playlist FROM bookmarks ORDER BY playlist ASC")
    fun getPlaylists(): List<String>

    @Query("SELECT * FROM bookmarks WHERE playlist = :playlist ORDER BY createdAt DESC")
    fun getBookmarksByPlaylist(playlist: String): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE title LIKE '%' || :query || '%' OR playlist LIKE '%' || :query || '%' ORDER BY createdAt DESC")
    fun searchBookmarks(query: String): List<BookmarkEntity>

    @Query("DELETE FROM bookmarks WHERE playlist = :playlist")
    fun deletePlaylist(playlist: String)

    @Query("DELETE FROM bookmarks")
    fun clearBookmarks()

    @Query("SELECT COUNT(*) FROM bookmarks")
    fun countBookmarks(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertHistory(item: HistoryEntity)

    @Query("SELECT * FROM history ORDER BY watchedAt DESC LIMIT :limit")
    fun getRecentHistory(limit: Int = 500): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE title LIKE '%' || :query || '%' ORDER BY watchedAt DESC LIMIT 200")
    fun searchHistory(query: String): List<HistoryEntity>

    @Query("DELETE FROM history")
    fun clearHistory()

    @Query("SELECT COUNT(*) FROM history")
    fun countHistory(): Int
}

@Database(
    entities = [BookmarkEntity::class, HistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class MeTubeDatabase : RoomDatabase() {
    abstract fun dao(): MeTubeDao

    companion object {
        @Volatile
        private var INSTANCE: MeTubeDatabase? = null

        fun getInstance(context: Context): MeTubeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MeTubeDatabase::class.java,
                    "metube_local.db"
                ).build().also { INSTANCE = it }
            }
        }

        // Migrasi otomatis satu kali dari SharedPreferences lama ke SQLite Room
        fun migrateFromLegacyPrefsIfNeeded(context: Context) {
            val prefs = context.getSharedPreferences("metube_prefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("room_migrated_v3", false)) return
            val dao = getInstance(context).dao()
            try {
                val bmRaw = context.getSharedPreferences("metube_bookmarks", Context.MODE_PRIVATE)
                    .getString("items", "[]") ?: "[]"
                val bmArr = JSONArray(bmRaw)
                for (i in 0 until bmArr.length()) {
                    val o = bmArr.optJSONObject(i) ?: continue
                    val url = o.optString("url")
                    if (url.isBlank()) continue
                    dao.insertBookmark(
                        BookmarkEntity(
                            title = o.optString("title", "Video").take(80),
                            url = url,
                            playlist = o.optString("category", "Lainnya").ifBlank { "Lainnya" }
                        )
                    )
                }

                val hRaw = context.getSharedPreferences("metube_history", Context.MODE_PRIVATE)
                    .getString("items", "[]") ?: "[]"
                val hArr = JSONArray(hRaw)
                val now = System.currentTimeMillis()
                for (i in 0 until hArr.length()) {
                    val o = hArr.optJSONObject(i) ?: continue
                    val url = o.optString("url")
                    if (url.isBlank()) continue
                    dao.upsertHistory(
                        HistoryEntity(
                            url = url,
                            title = o.optString("title", "Video").take(80),
                            watchedAt = now - (i * 1000L)
                        )
                    )
                }
            } catch (_: Exception) {
            }
            prefs.edit().putBoolean("room_migrated_v3", true).apply()
        }
    }
}

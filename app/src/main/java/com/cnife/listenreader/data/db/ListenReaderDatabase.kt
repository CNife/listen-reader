package com.cnife.listenreader.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.cnife.listenreader.core.TextTitles

@Database(
    entities = [
        ResourceEntity::class,
        SegmentEntity::class,
        AudioTrackEntity::class,
        AudioClipEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class ListenReaderDatabase : RoomDatabase() {

    abstract fun libraryDao(): LibraryDao

    companion object {
        private const val NAME = "listen-reader.db"

        internal val migrateTitles = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val query = """
                    SELECT r.id, s.text FROM resources r
                    JOIN segments s ON s.resourceId = r.id AND s.segmentIndex = 0
                    WHERE r.sourceKind = 'TEXT' AND r.title = '粘贴文本'
                """
                db.query(query).use { rows ->
                    while (rows.moveToNext()) {
                        val title = TextTitles.firstSentence(rows.getString(1))
                        if (title.isNotEmpty()) {
                            db.execSQL("UPDATE resources SET title = ? WHERE id = ?", arrayOf(title, rows.getString(0)))
                        }
                    }
                }
            }
        }

        fun build(context: Context): ListenReaderDatabase =
            Room.databaseBuilder(context.applicationContext, ListenReaderDatabase::class.java, NAME)
                .addMigrations(migrateTitles)
                .build()
    }
}

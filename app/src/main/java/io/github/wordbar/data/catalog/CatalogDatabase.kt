package io.github.wordbar.data.catalog

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

// 只读预装词库独立于用户库。版本与构建脚本同步，升级时重新复制带标注的资产。
@Database(
    entities = [DictBookEntity::class, CatalogWordEntity::class],
    version = 6,
    exportSchema = true,
)
abstract class CatalogDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao

    companion object {
        // 沿用七本词书的文件名，避免升级时复用旧安装留下的同版本小词库。
        private const val DB_NAME = "word_catalog_full.db"
        private const val ASSET_PATH = "databases/word_catalog.db"

        fun create(context: Context): CatalogDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                CatalogDatabase::class.java,
                DB_NAME,
            )
                .createFromAsset(ASSET_PATH)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }
}

package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity

@Database(
    entities = [FolderEntity::class, PdfBookEntity::class],
    version = 2,
    exportSchema = false
)
abstract class FlipShelfDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun pdfBookDao(): PdfBookDao

    companion object {
        @Volatile
        private var INSTANCE: FlipShelfDatabase? = null

        fun getInstance(context: Context): FlipShelfDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FlipShelfDatabase::class.java,
                    "flipshelf.db"
                ).fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

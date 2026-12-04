package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ExchangeEntity::class,
        MarketEntity::class,
        CandleEntity::class,
        SignalEntity::class,
        SignalStatusUpdateEntity::class,
        NotificationHistoryEntity::class,
        WatchlistEntity::class,
        BacktestRunEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class TradePulseDatabase : RoomDatabase() {
    abstract fun exchangeDao(): ExchangeDao
    abstract fun marketDao(): MarketDao
    abstract fun candleDao(): CandleDao
    abstract fun signalDao(): SignalDao
    abstract fun notificationHistoryDao(): NotificationHistoryDao
    abstract fun watchlistDao(): WatchlistDao
    abstract fun backtestRunDao(): BacktestRunDao

    companion object {
        /** V5: adds the market context note column to signals. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE signals ADD COLUMN contextNote TEXT")
            }
        }

        @Volatile
        private var INSTANCE: TradePulseDatabase? = null

        fun getInstance(context: Context): TradePulseDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TradePulseDatabase::class.java,
                    "trade_pulse_ai.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build().also { INSTANCE = it }
            }
        }
    }
}

package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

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
    version = 1,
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
        @Volatile
        private var INSTANCE: TradePulseDatabase? = null

        fun getInstance(context: Context): TradePulseDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TradePulseDatabase::class.java,
                    "trade_pulse_ai.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

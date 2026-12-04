package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ExchangeDao {
    @Query("SELECT * FROM exchanges ORDER BY id ASC")
    fun observeAll(): Flow<List<ExchangeEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ExchangeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ExchangeEntity)
}

@Dao
interface MarketDao {
    @Query("SELECT * FROM markets ORDER BY quoteVolume24h DESC")
    fun observeAll(): Flow<List<MarketEntity>>

    @Query("SELECT * FROM markets WHERE exchangeId = :exchangeId AND quoteVolume24h >= :minQuoteVolume ORDER BY quoteVolume24h DESC")
    suspend fun getLiquidMarkets(exchangeId: String, minQuoteVolume: Double): List<MarketEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<MarketEntity>)
}

@Dao
interface CandleDao {
    @Query(
        "SELECT * FROM market_candles " +
            "WHERE exchangeId = :exchangeId AND symbol = :symbol AND timeframe = :timeframe " +
            "ORDER BY openTimeMs ASC"
    )
    suspend fun getCandles(exchangeId: String, symbol: String, timeframe: String): List<CandleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(candles: List<CandleEntity>)

    @Query(
        "DELETE FROM market_candles " +
            "WHERE exchangeId = :exchangeId AND symbol = :symbol AND timeframe = :timeframe " +
            "AND openTimeMs < :olderThanMs"
    )
    suspend fun pruneOldCandles(exchangeId: String, symbol: String, timeframe: String, olderThanMs: Long)
}

@Dao
interface SignalDao {
    @Query("SELECT * FROM signals ORDER BY createdAtMs DESC")
    fun observeAllSignals(): Flow<List<SignalEntity>>

    @Query("SELECT * FROM signals WHERE id = :id LIMIT 1")
    fun observeSignalById(id: String): Flow<SignalEntity?>

    @Query("SELECT * FROM signals WHERE id = :id LIMIT 1")
    suspend fun getSignalById(id: String): SignalEntity?

    @Query("SELECT * FROM signals WHERE status IN ('ACTIVE', 'TP1_HIT', 'TP2_HIT') ORDER BY createdAtMs DESC")
    suspend fun getOpenSignals(): List<SignalEntity>

    @Query(
        "SELECT COUNT(*) FROM signals " +
            "WHERE exchangeId = :exchangeId AND symbol = :symbol AND timeframe = :timeframe " +
            "AND direction = :direction AND (status IN ('ACTIVE', 'TP1_HIT', 'TP2_HIT') OR createdAtMs >= :sinceMs)"
    )
    suspend fun countRecentOrOpenDuplicate(
        exchangeId: String,
        symbol: String,
        timeframe: String,
        direction: String,
        sinceMs: Long
    ): Int

    /** V5: duplicates matched across ALL exchanges (one move = one signal). */
    @Query(
        "SELECT COUNT(*) FROM signals " +
            "WHERE UPPER(symbol) = UPPER(:symbol) AND timeframe = :timeframe " +
            "AND direction = :direction AND (status IN ('ACTIVE', 'TP1_HIT', 'TP2_HIT') OR createdAtMs >= :sinceMs)"
    )
    suspend fun countRecentOrOpenDuplicateAnyExchange(
        symbol: String,
        timeframe: String,
        direction: String,
        sinceMs: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertImmutable(signal: SignalEntity): Long

    @Query(
        "UPDATE signals SET status = :status, realizedRMultiple = :realizedR, updatedAtMs = :updatedAtMs " +
            "WHERE id = :signalId AND status NOT IN ('TP3_HIT', 'STOP_LOSS_HIT', 'EXPIRED')"
    )
    suspend fun updateSignalStatus(
        signalId: String,
        status: String,
        realizedR: Double?,
        updatedAtMs: Long
    )

    @Query(
        "UPDATE signals SET explanationSummary = :summary, explanationJson = :json " +
            "WHERE id = :signalId"
    )
    suspend fun updateSignalExplanation(signalId: String, summary: String, json: String)

    @Query("SELECT * FROM signal_status_updates WHERE signalId = :signalId ORDER BY timestampMs DESC")
    fun observeStatusUpdates(signalId: String): Flow<List<SignalStatusUpdateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStatusUpdate(update: SignalStatusUpdateEntity)
}

@Dao
interface NotificationHistoryDao {
    @Query("SELECT * FROM notification_history ORDER BY sentAtMs DESC LIMIT 50")
    fun observeRecent(): Flow<List<NotificationHistoryEntity>>

    @Query("SELECT COUNT(*) FROM notification_history WHERE dedupKey = :dedupKey AND success = 1")
    suspend fun hasSuccessfulDelivery(dedupKey: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: NotificationHistoryEntity)
}

@Dao
interface WatchlistDao {
    @Query("SELECT * FROM watchlist_items ORDER BY addedAtMs DESC")
    fun observeAll(): Flow<List<WatchlistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(item: WatchlistEntity)

    @Query("DELETE FROM watchlist_items WHERE exchangeId = :exchangeId AND symbol = :symbol")
    suspend fun remove(exchangeId: String, symbol: String)
}

@Dao
interface BacktestRunDao {
    @Query("SELECT * FROM backtest_runs ORDER BY executedAtMs DESC LIMIT 20")
    fun observeRecent(): Flow<List<BacktestRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(run: BacktestRunEntity)
}

package com.example.data.local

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
import com.example.domain.ApprovedTicket
import com.example.domain.Commodity
import com.example.domain.NotaMode
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "commodities")
data class CommodityEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sackThresholdKg: Double,
    val autoSackTareKg: Double,
    val sortOrder: Int
) {
    fun toDomain() = Commodity(
        id = id,
        name = name,
        sackThresholdKg = sackThresholdKg,
        autoSackTareKg = autoSackTareKg,
        sortOrder = sortOrder
    )

    companion object {
        fun fromDomain(c: Commodity) = CommodityEntity(
            id = c.id,
            name = c.name,
            sackThresholdKg = c.sackThresholdKg,
            autoSackTareKg = c.autoSackTareKg,
            sortOrder = c.sortOrder
        )
    }
}

@Entity(tableName = "approved_tickets")
data class ApprovedTicketEntity(
    @PrimaryKey val id: String,
    val adminUid: String,
    val depositorName: String,
    val commodityId: String,
    val commodityName: String,
    val sackThresholdKg: Double,
    val mode: String,
    val weightsCsv: String,
    val totalBrutoKg: Double,
    val totalSacks: Int,
    val sackTareKg: Double,
    val moistureDeductionKg: Double,
    val impurityDeductionKg: Double,
    val nettoKg: Double,
    val adminNote: String,
    val weigherName: String,
    val approvedAtMillis: Long,
    val sheetsSynced: Boolean
) {
    fun toDomain(): ApprovedTicket {
        val parsedWeights = if (weightsCsv.isBlank()) {
            emptyList()
        } else {
            weightsCsv.split(",").mapNotNull { it.trim().toDoubleOrNull() }
        }
        return ApprovedTicket(
            id = id,
            adminUid = adminUid,
            depositorName = depositorName,
            commodityId = commodityId,
            commodityName = commodityName,
            sackThresholdKg = sackThresholdKg,
            mode = NotaMode.fromRaw(mode),
            weights = parsedWeights,
            totalBrutoKg = totalBrutoKg,
            totalSacks = totalSacks,
            sackTareKg = sackTareKg,
            moistureDeductionKg = moistureDeductionKg,
            impurityDeductionKg = impurityDeductionKg,
            nettoKg = nettoKg,
            adminNote = adminNote,
            weigherName = weigherName,
            approvedAtMillis = approvedAtMillis,
            sheetsSynced = sheetsSynced
        )
    }

    companion object {
        fun fromDomain(t: ApprovedTicket) = ApprovedTicketEntity(
            id = t.id,
            adminUid = t.adminUid,
            depositorName = t.depositorName,
            commodityId = t.commodityId,
            commodityName = t.commodityName,
            sackThresholdKg = t.sackThresholdKg,
            mode = t.mode.name,
            weightsCsv = t.weights.joinToString(","),
            totalBrutoKg = t.totalBrutoKg,
            totalSacks = t.totalSacks,
            sackTareKg = t.sackTareKg,
            moistureDeductionKg = t.moistureDeductionKg,
            impurityDeductionKg = t.impurityDeductionKg,
            nettoKg = t.nettoKg,
            adminNote = t.adminNote,
            weigherName = t.weigherName,
            approvedAtMillis = t.approvedAtMillis,
            sheetsSynced = t.sheetsSynced
        )
    }
}

@Entity(tableName = "draft_tickets")
data class DraftTicketEntity(
    @PrimaryKey val draftKey: String, // e.g., "NOTA_30" or "NOTA_300"
    val editingPendingId: String,
    val depositorName: String,
    val commodityId: String,
    val weightsCsv: String,
    val updatedAtMillis: Long
)

@Dao
interface CommodityDao {
    @Query("SELECT * FROM commodities ORDER BY sortOrder ASC, name ASC")
    fun observeAll(): Flow<List<CommodityEntity>>

    @Query("SELECT * FROM commodities ORDER BY sortOrder ASC, name ASC")
    suspend fun getAllOnce(): List<CommodityEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CommodityEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: CommodityEntity)

    @Query("DELETE FROM commodities WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM commodities")
    suspend fun deleteAll()
}

@Dao
interface ApprovedTicketDao {
    @Query("SELECT * FROM approved_tickets WHERE adminUid = :adminUid ORDER BY approvedAtMillis DESC")
    fun observeForAdmin(adminUid: String): Flow<List<ApprovedTicketEntity>>

    @Query("SELECT * FROM approved_tickets WHERE adminUid = :adminUid ORDER BY approvedAtMillis DESC")
    suspend fun getAllForAdmin(adminUid: String): List<ApprovedTicketEntity>

    @Query("SELECT * FROM approved_tickets WHERE adminUid = :adminUid AND sheetsSynced = 0 ORDER BY approvedAtMillis ASC")
    suspend fun getUnsyncedForAdmin(adminUid: String): List<ApprovedTicketEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(ticket: ApprovedTicketEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tickets: List<ApprovedTicketEntity>)

    @Query("UPDATE approved_tickets SET sheetsSynced = 1 WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<String>)

    @Query("DELETE FROM approved_tickets WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM approved_tickets")
    suspend fun deleteAll()
}

@Dao
interface DraftTicketDao {
    @Query("SELECT * FROM draft_tickets WHERE draftKey = :key LIMIT 1")
    suspend fun getDraft(key: String): DraftTicketEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveDraft(draft: DraftTicketEntity)

    @Query("DELETE FROM draft_tickets WHERE draftKey = :key")
    suspend fun clearDraft(key: String)

    @Query("DELETE FROM draft_tickets")
    suspend fun deleteAll()
}

@Database(
    entities = [CommodityEntity::class, ApprovedTicketEntity::class, DraftTicketEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun commodityDao(): CommodityDao
    abstract fun approvedTicketDao(): ApprovedTicketDao
    abstract fun draftTicketDao(): DraftTicketDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "timbang_gudang.db"
                ).fallbackToDestructiveMigration(true).build().also { instance = it }
            }
        }
    }
}

package app.tessera.launcher.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ScreenDao {
    @Query("SELECT * FROM screens ORDER BY position")
    fun observeAll(): Flow<List<ScreenEntity>>

    @Query("SELECT * FROM screens ORDER BY position")
    suspend fun getAll(): List<ScreenEntity>

    @Query("SELECT * FROM screens WHERE id = :id")
    suspend fun get(id: Long): ScreenEntity?

    @Insert
    suspend fun insert(screen: ScreenEntity): Long

    @Update
    suspend fun update(screen: ScreenEntity)

    @Update
    suspend fun updateAll(screens: List<ScreenEntity>)

    @Delete
    suspend fun delete(screen: ScreenEntity)

    @Query("DELETE FROM screens")
    suspend fun clear()
}

@Dao
interface HomeItemDao {
    @Query("SELECT * FROM home_items")
    fun observeAll(): Flow<List<HomeItemEntity>>

    @Query("SELECT * FROM home_items")
    suspend fun getAll(): List<HomeItemEntity>

    @Query("SELECT COUNT(*) FROM home_items WHERE type = 'APP' AND userSerial = :userSerial AND componentKey LIKE :pkg || '/%'")
    suspend fun countPackage(pkg: String, userSerial: Long): Int

    @Query("SELECT * FROM home_items WHERE container = :container")
    fun observeContainer(container: Long): Flow<List<HomeItemEntity>>

    @Query("SELECT * FROM home_items WHERE container = :container")
    suspend fun getContainer(container: Long): List<HomeItemEntity>

    @Query("SELECT * FROM home_items WHERE id = :id")
    suspend fun get(id: Long): HomeItemEntity?

    @Insert
    suspend fun insert(item: HomeItemEntity): Long

    @Insert
    suspend fun insertAll(items: List<HomeItemEntity>): List<Long>

    @Update
    suspend fun update(item: HomeItemEntity)

    @Delete
    suspend fun delete(item: HomeItemEntity)

    @Query("DELETE FROM home_items WHERE container = :container")
    suspend fun deleteContainer(container: Long)

    @Query("DELETE FROM home_items WHERE type = 'APP' AND componentKey = :componentKey AND userSerial = :userSerial")
    suspend fun deleteApp(componentKey: String, userSerial: Long)

    /** All APP/SHORTCUT items of an uninstalled package (any activity) for one user. */
    @Query("DELETE FROM home_items WHERE type IN ('APP','SHORTCUT') AND userSerial = :userSerial AND (componentKey LIKE :pkg || '/%' OR shortcutPackage = :pkg)")
    suspend fun deletePackage(pkg: String, userSerial: Long)

    @Query("DELETE FROM home_items")
    suspend fun clear()
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun get(id: Long): FolderEntity?

    @Query("SELECT * FROM folders WHERE id = :id")
    fun observe(id: Long): Flow<FolderEntity?>

    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Update
    suspend fun update(folder: FolderEntity)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM folder_slots")
    suspend fun getAllSlots(): List<FolderSlotEntity>

    @Query("SELECT COUNT(*) FROM folder_slots WHERE userSerial = :userSerial AND componentKey LIKE :pkg || '/%'")
    suspend fun countPackageSlots(pkg: String, userSerial: Long): Int

    @Query("SELECT * FROM folder_slots ORDER BY folderId, slotIndex")
    fun observeAllSlots(): Flow<List<FolderSlotEntity>>

    @Query("SELECT * FROM folder_slots WHERE folderId = :folderId ORDER BY slotIndex")
    fun observeSlots(folderId: Long): Flow<List<FolderSlotEntity>>

    @Query("SELECT * FROM folder_slots WHERE folderId = :folderId ORDER BY slotIndex")
    suspend fun getSlots(folderId: Long): List<FolderSlotEntity>

    @Upsert
    suspend fun upsertSlot(slot: FolderSlotEntity)

    @Upsert
    suspend fun upsertSlots(slots: List<FolderSlotEntity>)

    @Query("DELETE FROM folder_slots WHERE folderId = :folderId AND slotIndex = :slotIndex")
    suspend fun deleteSlot(folderId: Long, slotIndex: Int)

    @Query("DELETE FROM folder_slots WHERE componentKey = :componentKey AND userSerial = :userSerial")
    suspend fun deleteApp(componentKey: String, userSerial: Long)

    @Query("DELETE FROM folder_slots WHERE userSerial = :userSerial AND componentKey LIKE :pkg || '/%'")
    suspend fun deletePackageSlots(pkg: String, userSerial: Long)

    /** Folders left without any slot (and their home items). */
    @Query("DELETE FROM home_items WHERE type = 'FOLDER' AND folderId NOT IN (SELECT DISTINCT folderId FROM folder_slots)")
    suspend fun deleteEmptyFolderItems()

    @Query("DELETE FROM folders WHERE id NOT IN (SELECT DISTINCT folderId FROM folder_slots)")
    suspend fun deleteEmptyFolders()

    @Query("DELETE FROM folders")
    suspend fun clear()

    @Query("DELETE FROM folder_slots")
    suspend fun clearSlots()
}

@Dao
interface DrawerTabDao {
    @Query("SELECT * FROM drawer_tabs ORDER BY position")
    fun observeTabs(): Flow<List<DrawerTabEntity>>

    @Query("SELECT * FROM drawer_tabs ORDER BY position")
    suspend fun getTabs(): List<DrawerTabEntity>

    @Insert
    suspend fun insert(tab: DrawerTabEntity): Long

    @Update
    suspend fun update(tab: DrawerTabEntity)

    @Update
    suspend fun updateAll(tabs: List<DrawerTabEntity>)

    @Query("DELETE FROM drawer_tabs WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE drawer_tabs SET position = :position WHERE id = :id")
    suspend fun setPosition(id: Long, position: Int)

    @Query("UPDATE drawer_tabs SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE drawer_tabs SET sensitive = :sensitive WHERE id = :id")
    suspend fun setSensitive(id: Long, sensitive: Boolean)

    /** Applies new tab positions (id → position) in one transaction. */
    @Transaction
    suspend fun setPositions(positions: Map<Long, Int>) {
        positions.forEach { (id, pos) -> setPosition(id, pos) }
    }

    @Query("SELECT * FROM tab_membership")
    suspend fun getAllMembership(): List<TabMembershipEntity>

    @Query("SELECT COUNT(*) FROM tab_membership WHERE userSerial = :userSerial AND componentKey LIKE :pkg || '/%'")
    suspend fun countPackageMembership(pkg: String, userSerial: Long): Int

    @Query("SELECT * FROM tab_membership")
    fun observeMembership(): Flow<List<TabMembershipEntity>>

    @Query("SELECT * FROM tab_membership WHERE tabId = :tabId ORDER BY position")
    suspend fun getMembers(tabId: Long): List<TabMembershipEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addMember(member: TabMembershipEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addMembers(members: List<TabMembershipEntity>)

    @Query("DELETE FROM tab_membership WHERE tabId = :tabId AND componentKey = :componentKey AND userSerial = :userSerial")
    suspend fun removeMember(tabId: Long, componentKey: String, userSerial: Long)

    @Query("DELETE FROM tab_membership WHERE componentKey = :componentKey AND userSerial = :userSerial")
    suspend fun removeAppEverywhere(componentKey: String, userSerial: Long)

    /** The package's rows, also of activities that no longer exist (tabs remember uninstalled apps). */
    @Query("SELECT * FROM tab_membership WHERE userSerial = :userSerial AND componentKey LIKE :pkg || '/%'")
    suspend fun getPackageMembership(pkg: String, userSerial: Long): List<TabMembershipEntity>

    @Delete
    suspend fun removeMembers(members: List<TabMembershipEntity>)

    /** Moves an app exclusively into [tabId]. */
    @Transaction
    suspend fun moveApp(tabId: Long, componentKey: String, userSerial: Long) {
        removeAppEverywhere(componentKey, userSerial)
        addMember(TabMembershipEntity(tabId, componentKey, userSerial))
    }

    @Query("DELETE FROM drawer_tabs")
    suspend fun clear()

    @Query("DELETE FROM tab_membership")
    suspend fun clearMembership()
}

@Dao
interface AppOverrideDao {
    @Query("SELECT * FROM app_overrides")
    fun observeAll(): Flow<List<AppOverrideEntity>>

    @Query("SELECT * FROM app_overrides WHERE componentKey = :componentKey AND userSerial = :userSerial")
    suspend fun get(componentKey: String, userSerial: Long): AppOverrideEntity?

    @Query("SELECT COUNT(*) FROM app_overrides WHERE userSerial = :userSerial AND componentKey LIKE :pkg || '/%'")
    suspend fun countPackage(pkg: String, userSerial: Long): Int

    @Upsert
    suspend fun upsert(override: AppOverrideEntity)

    @Query("DELETE FROM app_overrides WHERE componentKey = :componentKey AND userSerial = :userSerial")
    suspend fun delete(componentKey: String, userSerial: Long)

    @Query("DELETE FROM app_overrides")
    suspend fun clearAll()
}

@Dao
interface NewAppDao {
    @Query("SELECT * FROM new_apps ORDER BY detectedAt DESC")
    fun observeAll(): Flow<List<NewAppEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun mark(entity: NewAppEntity)

    @Update
    suspend fun update(entity: NewAppEntity)

    @Query("DELETE FROM new_apps WHERE componentKey = :componentKey AND userSerial = :userSerial")
    suspend fun clear(componentKey: String, userSerial: Long)

    @Query("DELETE FROM new_apps WHERE userSerial = :userSerial AND componentKey LIKE :pkg || '/%'")
    suspend fun clearPackage(pkg: String, userSerial: Long)

    @Query("SELECT * FROM new_apps")
    suspend fun getAll(): List<NewAppEntity>

    @Query("DELETE FROM new_apps")
    suspend fun clearAll()
}

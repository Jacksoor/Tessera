package app.tessera.launcher.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class Converters {
    @TypeConverter fun itemType(v: ItemType): String = v.name
    @TypeConverter fun itemType(v: String): ItemType = ItemType.valueOf(v)
    @TypeConverter fun folderShape(v: FolderShape): String = v.name
    @TypeConverter fun folderShape(v: String): FolderShape = FolderShape.valueOf(v)
}

@Database(
    entities = [
        ScreenEntity::class,
        HomeItemEntity::class,
        FolderEntity::class,
        FolderSlotEntity::class,
        DrawerTabEntity::class,
        TabMembershipEntity::class,
        AppOverrideEntity::class,
        NewAppEntity::class,
    ],
    version = 4,
    exportSchema = true,
    autoMigrations = [
        // v2: app_overrides.iconStyle (nullable, no default needed)
        AutoMigration(from = 1, to = 2),
        // v3: app_overrides.themeParams (nullable)
        AutoMigration(from = 2, to = 3),
        // v4: folders.previewWindowX/previewWindowY (nullable: the Exact preview's chosen window)
        AutoMigration(from = 3, to = 4),
    ],
)
@TypeConverters(Converters::class)
abstract class TesseraDatabase : RoomDatabase() {
    abstract fun screens(): ScreenDao
    abstract fun homeItems(): HomeItemDao
    abstract fun folders(): FolderDao
    abstract fun tabs(): DrawerTabDao
    abstract fun overrides(): AppOverrideDao
    abstract fun newApps(): NewAppDao

    companion object {
        /**
         * The user's real layout lives here: an upgrade must NEVER wipe it.
         * Policy for every schema change:
         *  1. bump [Database.version] and add an AutoMigration (or a manual entry in [MIGRATIONS]);
         *  2. build once so Room exports app/schemas/.../<new>.json, commit it;
         *  3. when the version ships, add its identityHash to app/schemas/released-schemas.txt
         *     (SchemaGuardTest fails if a released schema file changes);
         *  4. extend MigrationTest (androidTest) with the new step.
         * Only downgrades (dev builds) may drop data.
         */
        val MIGRATIONS: Array<androidx.room.migration.Migration> = arrayOf()

        const val NAME = "tessera.db"

        fun create(context: Context): TesseraDatabase =
            Room.databaseBuilder(context, TesseraDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
    }
}

package ch.rhosys.sbb.data.local.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Reconstructed from the entity diffs at each version bump (exportSchema was
// never turned on, so there are no schema JSON snapshots to generate these
// from). Without these, the database library's fallback (fallbackToDestructiveMigration) drops every
// table — saved places included — on any version change.

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE trip_history ADD COLUMN departureEpoch INTEGER")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE trip_history ADD COLUMN arrivalEpoch INTEGER")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // isHome dropped, label + photoLocation added — SQLite can't drop a column
        // in place, so rebuild the table.
        db.execSQL(
            """
            CREATE TABLE places_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                name TEXT NOT NULL,
                lat REAL NOT NULL,
                lng REAL NOT NULL,
                sortOrder INTEGER NOT NULL DEFAULT 0,
                label TEXT,
                photoLocation TEXT,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO places_new (id, name, lat, lng, sortOrder, createdAt)
            SELECT id, name, lat, lng, sortOrder, createdAt FROM places
            """.trimIndent()
        )
        db.execSQL("DROP TABLE places")
        db.execSQL("ALTER TABLE places_new RENAME TO places")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE trip_history ADD COLUMN wasCancelled INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE places ADD COLUMN gridX INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE places ADD COLUMN gridY INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE places ADD COLUMN gridWidth INTEGER NOT NULL DEFAULT 2")
        db.execSQL("ALTER TABLE places ADD COLUMN gridHeight INTEGER NOT NULL DEFAULT 2")

        // Every existing row just defaulted to (0, 0), which would stack all of a
        // user's places on top of each other. Lay them out left-to-right, 5 per row
        // (10-wide grid / 2-wide default tile), in their existing sort order.
        db.query("SELECT id FROM places ORDER BY sortOrder ASC, createdAt ASC").use { cursor ->
            var index = 0
            val idColumn = cursor.getColumnIndexOrThrow("id")
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val gridX = (index % 5) * 2
                val gridY = (index / 5) * 2
                db.execSQL(
                    "UPDATE places SET gridX = ?, gridY = ? WHERE id = ?",
                    arrayOf(gridX, gridY, id),
                )
                index++
            }
        }
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE trip_history ADD COLUMN connectionJson TEXT")
    }
}

// Repairs positions saved with latitude and longitude swapped: the onboarding home search,
// "use nearest stop" and calendar sync read transport.opendata.ch's x as longitude, but it is
// latitude. Switzerland spans latitude 45.8–47.9 and longitude 5.9–10.5, so a stored
// "latitude" in the longitude range paired with a "longitude" in the latitude range can only be
// a swapped pair. (SQLite reads the old values on the right of SET, so this swaps.)
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            Triple("places", "lat", "lng"),
            Triple("saved_routes", "destinationLat", "destinationLng"),
            Triple("recurring_routes", "destinationLat", "destinationLng"),
            Triple("trip_history", "toLat", "toLng"),
        ).forEach { (table, lat, lng) ->
            db.execSQL(
                "UPDATE $table SET $lat = $lng, $lng = $lat " +
                    "WHERE $lat BETWEEN 5.5 AND 11.0 AND $lng BETWEEN 45.5 AND 48.5",
            )
        }
    }
}

val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)

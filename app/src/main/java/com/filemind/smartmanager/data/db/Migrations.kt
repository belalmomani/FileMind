package com.filemind.smartmanager.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Real migrations. Version 4 is the baseline (see the JSON files in app/schemas, exported by Room on every build; commit them).
 *
 * When you change an entity:
 *  1. bump `version` in AppDatabase,
 *  2. add a Migration here and list it in ALL,
 *  3. build once and commit the new schemas/<version>.json.
 *
 * Example (adding a nullable column):
 *   val M_4_5 = object : Migration(4, 5) {
 *       override fun migrate(db: SupportSQLiteDatabase) { db.execSQL("ALTER TABLE pending_item ADD COLUMN note TEXT") }
 *   }
 */
object Migrations {
    val ALL: Array<Migration> = arrayOf()
}

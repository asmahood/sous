package com.asmahood.sous.data.db.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.pairing.MarinateHoursBackfill

/**
 * Version 2 drops the foreign key from `inventory_event.inventory_item_id` to `inventory_item`, so
 * events keep their item id after the item is deleted and undo can recreate it under that id.
 * SQLite can't drop a foreign key in place, so the table is rebuilt: every row is copied and the
 * id sequence is kept, so new events still get ids above every old one.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val seq = db.query("SELECT seq FROM sqlite_sequence WHERE name = 'inventory_event'")
            .use { if (it.moveToFirst()) it.getLong(0) else null }
        db.execSQL(
            "CREATE TABLE `inventory_event_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`occurred_at` INTEGER NOT NULL, `type` TEXT NOT NULL, `inventory_item_id` INTEGER, " +
                "`ingredient_id` INTEGER, `meal_id` INTEGER, `amount_delta` REAL, `level_after` TEXT, " +
                "`location_from` TEXT, `location_to` TEXT, `discard_reason` TEXT, `was_use_soon` INTEGER NOT NULL, " +
                "`item_snapshot` TEXT, `action_id` TEXT NOT NULL, " +
                "FOREIGN KEY(`ingredient_id`) REFERENCES `ingredient`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , " +
                "FOREIGN KEY(`meal_id`) REFERENCES `meal`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        )
        val columns = "`id`, `occurred_at`, `type`, `inventory_item_id`, `ingredient_id`, `meal_id`, `amount_delta`, " +
            "`level_after`, `location_from`, `location_to`, `discard_reason`, `was_use_soon`, `item_snapshot`, `action_id`"
        db.execSQL("INSERT INTO `inventory_event_new` ($columns) SELECT $columns FROM `inventory_event`")
        db.execSQL("DROP TABLE `inventory_event`")
        db.execSQL("ALTER TABLE `inventory_event_new` RENAME TO `inventory_event`")
        listOf("inventory_item_id", "ingredient_id", "meal_id", "action_id").forEach { column ->
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_event_$column` ON `inventory_event` (`$column`)")
        }
        if (seq != null) {
            db.execSQL("UPDATE sqlite_sequence SET seq = MAX(seq, ?) WHERE name = 'inventory_event'", arrayOf<Any>(seq))
            db.execSQL(
                "INSERT INTO sqlite_sequence (name, seq) SELECT 'inventory_event', ? " +
                    "WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = 'inventory_event')",
                arrayOf<Any>(seq),
            )
        }
    }
}

/**
 * Version 3 adds `grocery_buy_original` ("buy the original instead", #25 AC4). Additive only: it
 * creates the table and its index and touches no existing row.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `grocery_buy_original` (`meal_id` INTEGER NOT NULL, `ingredient_id` INTEGER NOT NULL, " +
                "PRIMARY KEY(`meal_id`, `ingredient_id`), " +
                "FOREIGN KEY(`meal_id`) REFERENCES `meal`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`ingredient_id`) REFERENCES `ingredient`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_grocery_buy_original_ingredient_id` ON `grocery_buy_original` (`ingredient_id`)",
        )
    }
}

/**
 * Version 4 adds `plan_slot_portions`, the portions override of an empty lunch or dinner slot
 * (#39). Additive only: it creates the table and touches no existing row.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `plan_slot_portions` (`date` INTEGER NOT NULL, `meal_type` TEXT NOT NULL, " +
                "`portions` INTEGER NOT NULL, PRIMARY KEY(`date`, `meal_type`))",
        )
    }
}

/**
 * Version 5 adds `substitution.one_off`: an AI suggestion used once, where it was picked (#50 AC3).
 * Additive only: every existing row gets 0, so nothing already saved becomes a one-off.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `substitution` ADD COLUMN `one_off` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * Version 6 (#364): sides get their own seasonings, glazes and dressings.
 * - Adds `meal_dish.for_dish_id`, the dish of the same meal a SEASONING dish goes with. Every
 *   existing row gets null, which means the meal's main (or its first side without one), exactly
 *   as before.
 * - Sides have their own choices now (None, Seasoned, Glazed, Dressed). Marinades are for mains
 *   only, so a side set to Marinated becomes None; a Rubbed side becomes Seasoned, which pairs
 *   with the same rubs. Nothing else changes: mains keep their seasoning, and every meal, dish
 *   and rating is kept, so the side's pairing history and ratings survive.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `meal_dish` ADD COLUMN `for_dish_id` INTEGER")
        db.execSQL("UPDATE `recipe` SET `seasoning` = 'NONE' WHERE `type` = 'SIDE' AND `seasoning` = 'MARINATED'")
        db.execSQL("UPDATE `recipe` SET `seasoning` = 'SEASONED' WHERE `type` = 'SIDE' AND `seasoning` = 'RUBBED'")
    }
}

/**
 * Version 7 (#387), the seasonings redesign:
 * - Adds `recipe.default_seasoning_id`, the rub, marinade, glaze, dressing or sauce a main or side
 *   comes with (null for every existing recipe; set to null when that recipe is deleted), with
 *   its index.
 * - Adds `recipe.library_status`: every existing recipe is in the library (`LIBRARY`).
 * - Marinate times move to the marinated main: each one without its own gets the hours of the
 *   marinade it last used, else of the only marinade that suits its protein
 *   ([MarinateHoursBackfill]). Marinades keep their old hours; nothing is deleted.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `recipe` ADD COLUMN `default_seasoning_id` INTEGER REFERENCES `recipe`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL")
        db.execSQL("ALTER TABLE `recipe` ADD COLUMN `library_status` TEXT NOT NULL DEFAULT 'LIBRARY'")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recipe_default_seasoning_id` ON `recipe` (`default_seasoning_id`)")
        backfillMarinateHours(db)
    }
}

/** Copies marinate times onto marinated mains ([MarinateHoursBackfill]), reading and writing [db] directly. */
internal fun backfillMarinateHours(db: SupportSQLiteDatabase) {
    val recipes = buildList {
        db.query("SELECT `id`, `type`, `seasoning`, `main_protein`, `marinate_min_hours`, `marinate_max_hours` FROM `recipe`").use { c ->
            while (c.moveToNext()) {
                val type = RecipeType.entries.firstOrNull { it.name == c.getString(1) } ?: continue
                add(
                    MarinateHoursBackfill.RecipeHours(
                        id = c.getLong(0),
                        type = type,
                        seasoning = Seasoning.entries.firstOrNull { it.name == c.getString(2) } ?: Seasoning.NONE,
                        mainProtein = if (c.isNull(3)) null else Protein.entries.firstOrNull { it.name == c.getString(3) },
                        minHours = if (c.isNull(4)) null else c.getDouble(4),
                        maxHours = if (c.isNull(5)) null else c.getDouble(5),
                    ),
                )
            }
        }
    }
    val dishes = buildList {
        db.query("SELECT `id`, `meal_id`, `recipe_id`, `role`, `for_dish_id` FROM `meal_dish`").use { c ->
            while (c.moveToNext()) {
                val role = DishRole.entries.firstOrNull { it.name == c.getString(3) } ?: continue
                add(
                    MealDish(
                        id = c.getLong(0),
                        mealId = c.getLong(1),
                        recipeId = if (c.isNull(2)) null else c.getLong(2),
                        recipeName = "",
                        role = role,
                        forDishId = if (c.isNull(4)) null else c.getLong(4),
                    ),
                )
            }
        }
    }
    val suits = mutableMapOf<Long, MutableSet<Protein>>()
    db.query("SELECT `recipe_id`, `protein` FROM `recipe_suits`").use { c ->
        while (c.moveToNext()) {
            val protein = Protein.entries.firstOrNull { it.name == c.getString(1) } ?: continue
            suits.getOrPut(c.getLong(0)) { mutableSetOf() } += protein
        }
    }
    for ((id, hours) in MarinateHoursBackfill.compute(recipes, dishes, suits)) {
        db.execSQL(
            "UPDATE `recipe` SET `marinate_min_hours` = ?, `marinate_max_hours` = ? WHERE `id` = ?",
            arrayOf<Any?>(hours.min, hours.max, id),
        )
    }
}

/**
 * Every migration, oldest first, one per version step. A schema change adds its step here; see
 * "Changing the schema" on `SousDatabase`.
 */
val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)

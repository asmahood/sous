-- Schema of the bundled seed database (app/src/main/assets/seed/sous-seed.db).
--
-- The app does not open this file as its own database. It opens it
-- read-only and the seed merger copies seeded rows into the user database,
-- on first run and whenever seed_version increases, keyed by seed_key.
--
-- The catalog tables below mirror the Room entities of the same name
-- (column names, types, NOT NULL, keys, indexes), written the way Room
-- generates them, so rows copy across column for column. When an entity
-- changes, update this file to match; tests/test_room_schema.py compares it
-- with Room's exported schema (app/schemas/) once that exists.
--
-- Enum columns hold the Kotlin enum constant names; see tools/README.md.

CREATE TABLE IF NOT EXISTS `category` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `sort_order` INTEGER NOT NULL, `default_tracking_mode` TEXT NOT NULL, `default_base_unit` TEXT NOT NULL, `default_location` TEXT NOT NULL, `default_pantry_days` INTEGER, `default_fridge_days` INTEGER, `default_freezer_days` INTEGER);
CREATE UNIQUE INDEX IF NOT EXISTS `index_category_name` ON `category` (`name`);

CREATE TABLE IF NOT EXISTS `ingredient` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `category_id` INTEGER NOT NULL, `tracking_mode` TEXT NOT NULL, `base_unit` TEXT NOT NULL, `each_unit_name` TEXT, `usual_location` TEXT NOT NULL, `pantry_days` INTEGER, `fridge_days` INTEGER, `freezer_days` INTEGER, `opened_days` INTEGER, `opened_location` TEXT, `never_expires` INTEGER NOT NULL, `shelf_life_source` TEXT NOT NULL, `protein` TEXT, `keep_stocked_min` REAL, `seed_key` TEXT, `user_modified` INTEGER NOT NULL, FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION);
CREATE UNIQUE INDEX IF NOT EXISTS `index_ingredient_name` ON `ingredient` (`name`);
CREATE INDEX IF NOT EXISTS `index_ingredient_category_id` ON `ingredient` (`category_id`);
CREATE UNIQUE INDEX IF NOT EXISTS `index_ingredient_seed_key` ON `ingredient` (`seed_key`);

CREATE TABLE IF NOT EXISTS `ingredient_alias` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ingredient_id` INTEGER NOT NULL, `alias` TEXT NOT NULL, `is_seeded` INTEGER NOT NULL, FOREIGN KEY(`ingredient_id`) REFERENCES `ingredient`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE);
CREATE UNIQUE INDEX IF NOT EXISTS `index_ingredient_alias_alias` ON `ingredient_alias` (`alias`);
CREATE INDEX IF NOT EXISTS `index_ingredient_alias_ingredient_id` ON `ingredient_alias` (`ingredient_id`);

CREATE TABLE IF NOT EXISTS `ingredient_unit` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ingredient_id` INTEGER NOT NULL, `unit` TEXT NOT NULL, `factor` REAL NOT NULL, `is_seeded` INTEGER NOT NULL, FOREIGN KEY(`ingredient_id`) REFERENCES `ingredient`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE);
CREATE UNIQUE INDEX IF NOT EXISTS `index_ingredient_unit_ingredient_id_unit` ON `ingredient_unit` (`ingredient_id`, `unit`);

CREATE TABLE IF NOT EXISTS `ingredient_nutrition` (`ingredient_id` INTEGER NOT NULL, `cnf_food_code` INTEGER, `cnf_food_name` TEXT, `serving_grams` REAL, `calories_kcal` REAL, `fat_g` REAL, `sat_trans_fat_g` REAL, `cholesterol_mg` REAL, `sodium_mg` REAL, `carbohydrate_g` REAL, `fibre_g` REAL, `sugars_g` REAL, `protein_g` REAL, `potassium_mg` REAL, `calcium_mg` REAL, `iron_mg` REAL, `source` TEXT NOT NULL, PRIMARY KEY(`ingredient_id`), FOREIGN KEY(`ingredient_id`) REFERENCES `ingredient`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE);

CREATE TABLE IF NOT EXISTS `cuisine` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `is_seeded` INTEGER NOT NULL);
CREATE UNIQUE INDEX IF NOT EXISTS `index_cuisine_name` ON `cuisine` (`name`);

-- Substitutions: `original_amount` `original_unit` of the ingredient can be
-- replaced by its parts. The seed's rows have source = 'SEED' and hidden = 0.
CREATE TABLE IF NOT EXISTS `substitution` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ingredient_id` INTEGER NOT NULL, `original_amount` REAL NOT NULL, `original_unit` TEXT NOT NULL, `two_way` INTEGER NOT NULL, `note` TEXT, `source` TEXT NOT NULL, `seed_key` TEXT, `hidden` INTEGER NOT NULL, `one_off` INTEGER NOT NULL DEFAULT 0, FOREIGN KEY(`ingredient_id`) REFERENCES `ingredient`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE);
CREATE INDEX IF NOT EXISTS `index_substitution_ingredient_id` ON `substitution` (`ingredient_id`);
CREATE UNIQUE INDEX IF NOT EXISTS `index_substitution_seed_key` ON `substitution` (`seed_key`);

CREATE TABLE IF NOT EXISTS `substitution_part` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `substitution_id` INTEGER NOT NULL, `ingredient_id` INTEGER NOT NULL, `amount` REAL NOT NULL, `unit` TEXT NOT NULL, FOREIGN KEY(`substitution_id`) REFERENCES `substitution`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`ingredient_id`) REFERENCES `ingredient`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT);
CREATE INDEX IF NOT EXISTS `index_substitution_part_substitution_id` ON `substitution_part` (`substitution_id`);
CREATE INDEX IF NOT EXISTS `index_substitution_part_ingredient_id` ON `substitution_part` (`ingredient_id`);

-- Ingredient search: one row per ingredient, rowid = ingredient.id.
-- `aliases` holds the ingredient's aliases joined with ", ".
CREATE VIRTUAL TABLE IF NOT EXISTS `ingredient_fts` USING FTS4(`name` TEXT NOT NULL, `aliases` TEXT NOT NULL, tokenize=unicode61);

-- Seed-only tables (not Room entities). The app reads them from the
-- bundled seed file: seed_version tells the seed merger when to re-merge,
-- and cnf_food is for linking custom ingredients to Canadian Nutrient File foods
-- (nutrients per 100 g, plus a typical serving in grams and its CNF measure).
CREATE TABLE IF NOT EXISTS `seed_version` (`version` INTEGER NOT NULL);

CREATE TABLE IF NOT EXISTS `cnf_food` (`food_code` INTEGER PRIMARY KEY NOT NULL, `name` TEXT NOT NULL, `calories_kcal` REAL, `fat_g` REAL, `sat_trans_fat_g` REAL, `cholesterol_mg` REAL, `sodium_mg` REAL, `carbohydrate_g` REAL, `fibre_g` REAL, `sugars_g` REAL, `protein_g` REAL, `potassium_mg` REAL, `calcium_mg` REAL, `iron_mg` REAL, `serving_grams` REAL, `serving_label` TEXT);

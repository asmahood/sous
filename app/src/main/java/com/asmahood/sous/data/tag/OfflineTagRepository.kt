package com.asmahood.sous.data.tag

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.dao.TagUse
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.TagEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Tag
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [TagRepository] backed by the Room database. Names are compared ignoring case in Kotlin rather
 * than with SQLite's NOCASE, which only folds ASCII; the tables are small.
 */
@Singleton
class OfflineTagRepository @Inject constructor(
    private val db: SousDatabase,
) : TagRepository {

    private val cuisineDao = db.cuisineDao()
    private val tagDao = db.tagDao()

    // ---- cuisines ----------------------------------------------------------

    override fun observeCuisines(): Flow<List<Cuisine>> =
        cuisineDao.observeAll().map { list -> list.map { it.toModel() } }

    override suspend fun addCuisine(name: String): Long {
        val normalized = normalize(name)
        return db.withTransaction {
            cuisineDao.getAll().firstOrNull { it.name.sameNameAs(normalized) }?.id
                ?: cuisineDao.insert(CuisineEntity(name = normalized, isSeeded = false))
        }
    }

    override suspend fun renameCuisine(id: Long, name: String): RenameResult<Cuisine> {
        val normalized = normalize(name)
        return db.withTransaction {
            val cuisine = cuisineDao.getById(id) ?: return@withTransaction RenameResult.NotFound
            if (cuisine.isSeeded) return@withTransaction RenameResult.Seeded
            val holder = cuisineDao.getAll().firstOrNull { it.id != id && it.name.sameNameAs(normalized) }
            if (holder != null) return@withTransaction RenameResult.NameTaken(holder.toModel())
            cuisineDao.rename(id, normalized)
            RenameResult.Renamed
        }
    }

    override suspend fun mergeCuisine(fromId: Long, intoId: Long): MergeResult {
        require(fromId != intoId) { "can't merge a cuisine into itself" }
        return db.withTransaction {
            val from = cuisineDao.getById(fromId)
            if (from == null || cuisineDao.getById(intoId) == null) return@withTransaction MergeResult.NotFound
            if (from.isSeeded) return@withTransaction MergeResult.Seeded
            cuisineDao.copyRecipeLinks(fromId, intoId)
            cuisineDao.delete(fromId)
            MergeResult.Merged
        }
    }

    override suspend fun deleteCuisine(id: Long): DeleteResult = db.withTransaction {
        val cuisine = cuisineDao.getById(id) ?: return@withTransaction DeleteResult.NotFound
        if (cuisine.isSeeded) return@withTransaction DeleteResult.Seeded
        cuisineDao.delete(id)
        DeleteResult.Deleted
    }

    override suspend fun countRecipesWithCuisine(id: Long): Int = cuisineDao.countRecipes(id)

    override fun observeRecipeCuisines(recipeId: Long): Flow<List<Cuisine>> =
        cuisineDao.observeForRecipe(recipeId).map { list -> list.map { it.toModel() } }

    override suspend fun setRecipeCuisines(recipeId: Long, cuisineIds: Set<Long>) = db.withTransaction {
        cuisineDao.clearRecipe(recipeId)
        cuisineDao.insertRecipeLinks(cuisineIds.map { RecipeCuisineEntity(recipeId = recipeId, cuisineId = it) })
    }

    // ---- tags --------------------------------------------------------------

    override fun observeTags(): Flow<List<Tag>> =
        tagDao.observeInUse().map { list -> list.map { it.toModel() } }

    // Filtered in Kotlin: SQLite's LIKE only ignores case for ASCII.
    override fun suggestTags(query: String, limit: Int): Flow<List<Tag>> {
        val text = collapse(query)
        return tagDao.observeUses().map { uses ->
            uses.filter { it.tag.name.contains(text, ignoreCase = true) }
                .sortedWith(
                    compareByDescending<TagUse> { it.tag.name.startsWith(text, ignoreCase = true) }
                        .thenByDescending { it.uses }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.tag.name },
                )
                .take(limit)
                .map { it.tag.toModel() }
        }
    }

    override fun observeRecipeTagIds(): Flow<Map<Long, Set<Long>>> =
        tagDao.observeRecipeLinks().map { links ->
            links.groupBy({ it.recipeId }, { it.tagId }).mapValues { (_, ids) -> ids.toSet() }
        }

    override fun observeRecipeTags(recipeId: Long): Flow<List<Tag>> =
        tagDao.observeForRecipe(recipeId).map { list -> list.map { it.toModel() } }

    override suspend fun setRecipeTags(recipeId: Long, names: List<String>) {
        val wanted = mutableListOf<String>()
        for (name in names.map(::collapse)) {
            if (name.isNotEmpty() && wanted.none { it.sameNameAs(name) }) wanted += name
        }
        db.withTransaction {
            val existing = tagDao.getAll()
            val ids = wanted.map { name ->
                existing.firstOrNull { it.name.sameNameAs(name) }?.id ?: tagDao.insert(TagEntity(name = name))
            }
            tagDao.clearRecipe(recipeId)
            tagDao.insertRecipeLinks(ids.map { RecipeTagEntity(recipeId = recipeId, tagId = it) })
            tagDao.deleteUnused()
        }
    }

    override suspend fun renameTag(id: Long, name: String): RenameResult<Tag> {
        val normalized = normalize(name)
        return db.withTransaction {
            tagDao.getById(id) ?: return@withTransaction RenameResult.NotFound
            val holder = tagDao.getAll().firstOrNull { it.id != id && it.name.sameNameAs(normalized) }
            if (holder != null) {
                // A tag no recipe uses (left by a deleted recipe) is hidden everywhere; drop it.
                if (tagDao.countRecipes(holder.id) > 0) return@withTransaction RenameResult.NameTaken(holder.toModel())
                tagDao.delete(holder.id)
            }
            tagDao.rename(id, normalized)
            RenameResult.Renamed
        }
    }

    override suspend fun mergeTag(fromId: Long, intoId: Long): MergeResult {
        require(fromId != intoId) { "can't merge a tag into itself" }
        return db.withTransaction {
            if (tagDao.getById(fromId) == null || tagDao.getById(intoId) == null) {
                return@withTransaction MergeResult.NotFound
            }
            tagDao.copyRecipeLinks(fromId, intoId)
            tagDao.delete(fromId)
            MergeResult.Merged
        }
    }

    override suspend fun deleteTag(id: Long): DeleteResult =
        if (tagDao.delete(id) > 0) DeleteResult.Deleted else DeleteResult.NotFound

    override suspend fun countRecipesWithTag(id: Long): Int = tagDao.countRecipes(id)

    private companion object {
        private val WHITESPACE = Regex("\\s+")

        fun collapse(name: String): String = name.trim().replace(WHITESPACE, " ")

        fun normalize(name: String): String = collapse(name).also { require(it.isNotEmpty()) { "blank name" } }

        fun String.sameNameAs(other: String): Boolean = equals(other, ignoreCase = true)
    }
}

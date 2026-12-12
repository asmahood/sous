package com.asmahood.sous.data.nutrition

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.di.IoDispatcher
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.NutritionSource
import java.text.Normalizer
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [NutritionRepository] backed by the Room database and the bundled seed's CNF list. */
@Singleton
class OfflineNutritionRepository @Inject constructor(
    private val db: SousDatabase,
    private val seed: SeedDatabase,
    @param:DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : NutritionRepository {

    private val nutritionDao = db.ingredientNutritionDao()
    private val ingredientDao = db.ingredientDao()

    private val cnfMutex = Mutex()
    @Volatile private var cnf: CnfIndex? = null

    override fun observeFor(ingredientId: Long): Flow<IngredientNutrition?> =
        nutritionDao.observeForIngredient(ingredientId)
            .map { it?.toModel() }
            .distinctUntilChanged()

    override fun observeIngredientIdsWithNutrition(): Flow<Set<Long>> =
        nutritionDao.observeIngredientIds()
            .map { it.toSet() }
            .distinctUntilChanged()

    override suspend fun searchCnf(query: String): List<CnfFood> {
        val words = searchWords(query)
        if (words.isEmpty()) return emptyList()
        return withContext(defaultDispatcher) { cnfIndex().search(words) }
    }

    override suspend fun cnfFood(foodCode: Int): CnfFood? = cnfIndex().byCode[foodCode]

    override suspend fun link(ingredientId: Long, foodCode: Int): LinkNutritionResult {
        val food = cnfIndex().byCode[foodCode] ?: return LinkNutritionResult.FoodNotFound
        return db.withTransaction {
            if (ingredientDao.getById(ingredientId) == null) return@withTransaction LinkNutritionResult.IngredientNotFound
            nutritionDao.upsert(food.toNutrition(ingredientId))
            ingredientDao.markUserModified(ingredientId)
            LinkNutritionResult.Linked
        }
    }

    override suspend fun unlink(ingredientId: Long): Boolean = db.withTransaction {
        val deleted = nutritionDao.deleteFor(ingredientId) > 0
        if (deleted) ingredientDao.markUserModified(ingredientId)
        deleted
    }

    /** The CNF list, read from the seed file (on the IO dispatcher) the first time it's needed. */
    private suspend fun cnfIndex(): CnfIndex = cnf ?: cnfMutex.withLock {
        cnf ?: withContext(ioDispatcher) { CnfIndex(seed.cnfFoods()) }.also { cnf = it }
    }

    private class CnfIndex(foods: List<CnfFood>) {
        val byCode: Map<Int, CnfFood> = foods.associateBy { it.foodCode }
        private val entries = foods.map { Entry(it, searchWords(it.name)) }

        fun search(query: List<String>): List<CnfFood> = entries.asSequence()
            .filter { entry -> query.all { q -> entry.words.any { it.startsWith(q) } } }
            .sortedWith(
                compareBy<Entry> { it.words.firstOrNull()?.startsWith(query.first()) != true }
                    .thenBy { it.food.name.length }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.food.name },
            )
            .take(NutritionRepository.SEARCH_LIMIT)
            .map { it.food }
            .toList()

        private class Entry(val food: CnfFood, val words: List<String>)
    }

    private companion object {
        val COMBINING_MARKS = Regex("\\p{Mn}+")
        val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

        /** [text]'s words, lowercased without accents, so "Crème" and "creme" compare equal. */
        fun searchWords(text: String): List<String> =
            Normalizer.normalize(text, Normalizer.Form.NFD).replace(COMBINING_MARKS, "").lowercase(Locale.ROOT)
                .split(NON_WORD)
                .filter { it.isNotEmpty() }

        fun CnfFood.toNutrition(ingredientId: Long) = IngredientNutritionEntity(
            ingredientId = ingredientId,
            cnfFoodCode = foodCode,
            cnfFoodName = name,
            servingGrams = servingGrams,
            caloriesKcal = caloriesKcal,
            fatG = fatG,
            satTransFatG = satTransFatG,
            cholesterolMg = cholesterolMg,
            sodiumMg = sodiumMg,
            carbohydrateG = carbohydrateG,
            fibreG = fibreG,
            sugarsG = sugarsG,
            proteinG = proteinG,
            potassiumMg = potassiumMg,
            calciumMg = calciumMg,
            ironMg = ironMg,
            source = NutritionSource.USER,
        )
    }
}

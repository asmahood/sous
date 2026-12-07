package com.asmahood.sous.data.recipe

import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Recipe photo files, by the path a recipe stores. */
interface RecipePhotos {
    /** Copies the photo at [path] to a new file beside it; returns its path, or null if there's no file. */
    suspend fun copy(path: String): String?

    /** Deletes the photo at [path]; nothing happens if there's no file. */
    suspend fun delete(path: String)
}

/** [RecipePhotos] on the local file system. */
@Singleton
class FileRecipePhotos @Inject constructor() : RecipePhotos {

    override suspend fun copy(path: String): String? = withContext(Dispatchers.IO) {
        val source = File(path)
        if (!source.isFile) return@withContext null
        val name = UUID.randomUUID().toString() + source.extension.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
        source.copyTo(File(source.parentFile, name)).path
    }

    override suspend fun delete(path: String) {
        withContext(Dispatchers.IO) { File(path).delete() }
    }
}

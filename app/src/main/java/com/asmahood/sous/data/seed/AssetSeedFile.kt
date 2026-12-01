package com.asmahood.sous.data.seed

import android.content.Context
import java.io.File

/**
 * Supplies the bundled seed as a file SQLite can open. Assets aren't files, so
 * the seed is copied to no-backup storage (it ships with the app, so backing it
 * up is pointless) the first time it's needed after each install or update.
 */
class AssetSeedFile(private val context: Context) : () -> File {

    @Volatile
    private var ready: File? = null

    override fun invoke(): File = ready ?: synchronized(this) {
        ready ?: copyIfStale().also { ready = it }
    }

    private fun copyIfStale(): File {
        val target = File(context.noBackupFilesDir, ASSET_PATH)
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        if (target.isFile && target.lastModified() >= installed) return target

        target.parentFile?.mkdirs()
        val partial = File(target.path + ".partial")
        context.assets.open(ASSET_PATH).use { input ->
            partial.outputStream().use { output -> input.copyTo(output) }
        }
        check(partial.renameTo(target)) { "could not move the seed into place at $target" }
        return target
    }

    companion object {
        const val ASSET_PATH = "seed/sous-seed.db"
    }
}

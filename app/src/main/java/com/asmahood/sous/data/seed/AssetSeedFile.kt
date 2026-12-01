package com.asmahood.sous.data.seed

import android.content.Context
import java.io.File

/**
 * Supplies the bundled seed as a file SQLite can open. Assets aren't files, so
 * the seed is copied to no-backup storage (it ships with the app, so backing it
 * up is pointless) the first time it's needed after each install or update.
 * The copy is named after the install's time, so it's replaced exactly when the
 * app is, whatever the wall clock has done in between.
 */
class AssetSeedFile(private val context: Context) : () -> File {

    @Volatile
    private var ready: File? = null

    override fun invoke(): File = ready ?: synchronized(this) {
        ready ?: copyForThisInstall().also { ready = it }
    }

    private fun copyForThisInstall(): File {
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val dir = File(context.noBackupFilesDir, "seed")
        val target = File(dir, "sous-seed-$installed.db")
        if (target.isFile) return target

        dir.mkdirs()
        val partial = File.createTempFile("sous-seed-", ".partial", dir)
        try {
            context.assets.open(ASSET_PATH).use { input ->
                partial.outputStream().use { output -> input.copyTo(output) }
            }
            // Another copier may have finished first; its copy is identical.
            check(partial.renameTo(target) || target.isFile) { "could not move the seed into place at $target" }
        } finally {
            partial.delete()
        }
        dir.listFiles { file -> file.name.endsWith(".db") && file != target }?.forEach { it.delete() }
        return target
    }

    companion object {
        const val ASSET_PATH = "seed/sous-seed.db"
    }
}

package com.asmahood.sous.data.setup

/** [SetupRepository] in memory. */
class FakeSetupRepository(var needsSetup: Boolean = true) : SetupRepository {

    var completed = false
        private set

    override suspend fun needsSetup(): Boolean = needsSetup && !completed

    override suspend fun completeSetup() {
        completed = true
    }
}

package com.asmahood.sous.data.setup

import androidx.room.Dao
import androidx.room.Query

/** Whether the database holds anything the user made, as opposed to the seeded catalog. */
@Dao
interface UserDataDao {

    /**
     * True if there is any kitchen item (Out levels included), inventory history, recipe, planned
     * meal or custom ingredient. The seed merge writes only seeded catalog rows, so a fresh install
     * has none of these.
     */
    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM inventory_item)
            OR EXISTS(SELECT 1 FROM inventory_event)
            OR EXISTS(SELECT 1 FROM recipe)
            OR EXISTS(SELECT 1 FROM meal)
            OR EXISTS(SELECT 1 FROM ingredient WHERE seed_key IS NULL)
        """,
    )
    suspend fun hasUserData(): Boolean
}

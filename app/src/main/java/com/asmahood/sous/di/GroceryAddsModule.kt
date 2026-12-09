package com.asmahood.sous.di

import com.asmahood.sous.data.grocery.GroceryAdds
import com.asmahood.sous.data.grocery.OfflineGroceryAdds
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds [GroceryAdds], adding to the grocery list from recipes and kitchen items (#33, #26 AC4). */
@Module
@InstallIn(SingletonComponent::class)
abstract class GroceryAddsModule {

    @Binds
    abstract fun bindGroceryAdds(impl: OfflineGroceryAdds): GroceryAdds
}

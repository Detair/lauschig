package io.wolftown.lauschig.scope

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.wolftown.lauschig.diagnostics.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

/** Work that lives as long as the app, off the main thread ([Dispatchers.Default]). For blocking work add [Dispatchers.IO]. Never cancel it. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/** Work that lives as long as the app and is bound to the main thread (the player's state). Never cancel it. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MainScope

private const val TAG = "AppScopes"

/**
 * An exception nobody caught ends its own coroutine and is in the diagnostic log; the app goes on, as the rest of the scope
 * does. An [Error] (out of memory, a broken build) still ends the app: nothing sensible goes on after one.
 */
private val logUncaught = CoroutineExceptionHandler { _, e ->
    if (e !is Exception) throw e
    Log.e(TAG, "background work failed", e)
}

/** A scope of its own for something with an end (a service); everything app-wide takes [ApplicationScope] or [MainScope]. */
fun guardedScope(dispatcher: CoroutineDispatcher): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher + logUncaught)

@Module
@InstallIn(SingletonComponent::class)
object ScopeModule {
    @Provides @Singleton @ApplicationScope
    fun applicationScope(): CoroutineScope = guardedScope(Dispatchers.Default)

    @Provides @Singleton @MainScope
    fun mainScope(): CoroutineScope = guardedScope(Dispatchers.Main.immediate)
}

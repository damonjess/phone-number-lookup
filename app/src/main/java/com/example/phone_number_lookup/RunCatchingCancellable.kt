package com.example.phone_number_lookup

/**
 * Like [runCatching], but lets coroutine cancellation pass through so a cancelled scan or a
 * timeout stops instead of being treated as an ordinary failure.
 */
internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

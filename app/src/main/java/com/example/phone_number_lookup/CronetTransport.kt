package com.example.phone_number_lookup

import android.content.Context
import android.util.Log
import com.google.net.cronet.okhttptransport.CronetInterceptor
import com.google.net.cronet.okhttptransport.RedirectStrategy
import okhttp3.Interceptor
import org.chromium.net.CronetEngine

/**
 * Optional Chromium network stack for OkHttp.
 *
 * [init] is called from MainActivity off the UI thread. JVM unit tests never call it, so
 * [buildInterceptor] returns null and ScanHttp keeps using stock OkHttp.
 */
object CronetTransport {

    private const val TAG = "CronetTransport"

    @Volatile
    private var engine: CronetEngine? = null

    @Volatile
    private var interceptor: Interceptor? = null

    fun init(context: Context) {
        if (engine != null) return
        synchronized(this) {
            if (engine != null) return
            val built = runCatchingCancellable {
                CronetEngine.Builder(context.applicationContext)
                    .enableHttp2(true)
                    .enableQuic(true)
                    .enableBrotli(true)
                    .build()
            }.getOrNull()
            engine = built
            if (built == null) {
                Log.w(TAG, "Cronet engine unavailable; falling back to OkHttp")
            } else {
                Log.i(TAG, "Cronet engine initialized")
            }
            interceptor = built?.let { cronet ->
                runCatchingCancellable {
                    CronetInterceptor.newBuilder(cronet)
                        // ScanHttp follows redirects itself so it can capture cookies.
                        .setRedirectStrategy(RedirectStrategy.withoutRedirects())
                        .build()
                }.getOrNull()
            }
            if (built != null && interceptor == null) {
                Log.w(TAG, "Cronet interceptor unavailable; falling back to OkHttp")
            }
        }
    }

    /** Null until [init] succeeds, which is always the case in JVM unit tests. */
    fun buildInterceptor(): Interceptor? = interceptor
}

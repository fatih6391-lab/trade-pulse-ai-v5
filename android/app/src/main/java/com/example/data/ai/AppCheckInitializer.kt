package com.example.data.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp

private const val TAG = "AppCheckInit"

/**
 * Configures Firebase App Check before any Compose UI, ViewModel, or Firebase AI Logic operation.
 *
 * V5: the provider is chosen per build type at compile time:
 * - debug   -> src/debug/.../AppCheckProviderInstaller.kt (DebugAppCheckProviderFactory)
 * - release -> src/release/.../AppCheckProviderInstaller.kt (PlayIntegrityAppCheckProviderFactory)
 * so the debug provider library never ships inside a release APK.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        installAppCheckProvider(context, intent)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

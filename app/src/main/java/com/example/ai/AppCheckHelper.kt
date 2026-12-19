package com.example.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

const val FIREBASE_APPCHECK_DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private val firebaseInitLock = Any()

@Volatile
private var appCheckInstalled = false

private fun lookupStringResource(context: Context, name: String): String? {
    val resources = context.resources
    val candidatePackages = listOf(
        context.packageName,
        BuildConfig.APPLICATION_ID,
        "com.example",
    ).distinct()
    for (pkg in candidatePackages) {
        val resId = resources.getIdentifier(name, "string", pkg)
        if (resId != 0) {
            val value = runCatching { context.getString(resId) }.getOrNull()?.trim()
            if (!value.isNullOrEmpty()) return value
        }
    }
    return null
}

private fun buildOptionsFromResources(context: Context): FirebaseOptions? {
    val applicationId = lookupStringResource(context, "google_app_id") ?: return null
    val apiKey = lookupStringResource(context, "google_api_key") ?: return null
    val builder = FirebaseOptions.Builder()
        .setApplicationId(applicationId)
        .setApiKey(apiKey)
    lookupStringResource(context, "project_id")?.let(builder::setProjectId)
    lookupStringResource(context, "gcm_defaultSenderId")?.let(builder::setGcmSenderId)
    lookupStringResource(context, "google_storage_bucket")?.let(builder::setStorageBucket)
    lookupStringResource(context, "firebase_database_url")?.let(builder::setDatabaseUrl)
    lookupStringResource(context, "ga_trackingId")?.let(builder::setGaTrackingId)
    lookupStringResource(context, RECAPTCHA_SITE_KEY_RES)?.let(builder::setRecaptchaSiteKey)
    return builder.build()
}

/**
 * Guarantees that the default [FirebaseApp] is initialized before any Firebase AI call.
 * Falls back to explicit resource lookup across package/namespace names if
 * [FirebaseApp.initializeApp] returns null (e.g., StringResourceValueReader package mismatch).
 */
fun ensureFirebaseInitialized(context: Context): Result<FirebaseApp> = synchronized(firebaseInitLock) {
    val appContext = context.applicationContext ?: context
    return try {
        val existingApps = FirebaseApp.getApps(appContext)
        if (existingApps.isNotEmpty()) {
            val app = existingApps.firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
                ?: existingApps.first()
            return Result.success(app)
        }

        FirebaseApp.initializeApp(appContext)?.let { initialized ->
            Log.d(TAG, "Default FirebaseApp initialized via resource provider.")
            return Result.success(initialized)
        }

        val fallbackOptions = buildOptionsFromResources(appContext)
            ?: buildOptionsFromResources(context)
        if (fallbackOptions != null) {
            val initialized = FirebaseApp.initializeApp(appContext, fallbackOptions)
            Log.d(TAG, "Default FirebaseApp initialized via explicit resource fallback.")
            return Result.success(initialized)
        }

        val msg = "Firebase configuration resources (google_app_id / google_api_key) are missing in this APK build. Rebuild the app with google-services.json included."
        Log.e(TAG, msg)
        Result.failure(IllegalStateException(msg))
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize default FirebaseApp", e)
        Result.failure(e)
    }
}

/**
 * Ensures both [FirebaseApp] and [FirebaseAppCheck] are initialized before calling `Firebase.ai`.
 */
fun ensureFirebaseAndAppCheck(context: Context, intent: Intent? = null): Result<FirebaseApp> {
    val appResult = ensureFirebaseInitialized(context)
    val app = appResult.getOrElse { return Result.failure(it) }
    val appContext = context.applicationContext ?: context

    synchronized(firebaseInitLock) {
        try {
            if (BuildConfig.DEBUG) {
                val debugToken = intent?.getStringExtra(FIREBASE_APPCHECK_DEBUG_TOKEN_EXTRA)
                if (!debugToken.isNullOrEmpty()) {
                    val prefs = appContext.getSharedPreferences(
                        "$DEBUG_STORE_PREFIX${app.persistenceKey}",
                        Context.MODE_PRIVATE,
                    )
                    // Synchronous commit() is required so DebugAppCheckProviderFactory sees the token immediately.
                    prefs.edit()
                        .putString(DEBUG_SECRET_KEY, debugToken)
                        .commit()
                    Log.d(TAG, "App Check debug secret configured successfully.")
                }

                if (!appCheckInstalled) {
                    FirebaseAppCheck.getInstance(app).installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance(),
                    )
                    appCheckInstalled = true
                    Log.d(TAG, "DebugAppCheckProviderFactory installed.")
                }
            } else if (!appCheckInstalled) {
                val siteKey = lookupStringResource(appContext, RECAPTCHA_SITE_KEY_RES)
                    ?: lookupStringResource(context, RECAPTCHA_SITE_KEY_RES)
                if (!siteKey.isNullOrBlank()) {
                    FirebaseAppCheck.getInstance(app).installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey),
                    )
                    appCheckInstalled = true
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else {
                    Log.e(TAG, "recaptcha_site_key string resource not found or blank.")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to configure Firebase App Check", e)
        }
    }

    return Result.success(app)
}

fun configureAppCheck(context: Context, intent: Intent?) {
    ensureFirebaseAndAppCheck(context, intent)
}

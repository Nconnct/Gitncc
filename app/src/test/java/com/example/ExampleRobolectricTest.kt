package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.ensureFirebaseAndAppCheck
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.ai
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `firebase options and app initialization are idempotent`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val options = FirebaseOptions.fromResource(context)
    if (options == null) {
      // CI builds that do not include app/google-services.json should fail gracefully with a clear message.
      val result = ensureFirebaseAndAppCheck(context)
      assertTrue("Expected failure when google-services.json resources are missing", result.isFailure)
      val message = result.exceptionOrNull()?.message.orEmpty()
      assertTrue("Expected actionable message mentioning google-services.json, got: $message", message.contains("google-services.json"))
      return
    }

    val firstApp = ensureFirebaseAndAppCheck(context).getOrThrow()
    val secondApp = ensureFirebaseAndAppCheck(context).getOrThrow()
    assertEquals(FirebaseApp.DEFAULT_APP_NAME, firstApp.name)
    assertEquals(firstApp.persistenceKey, secondApp.persistenceKey)
    assertTrue("Expected default FirebaseApp initialized", FirebaseApp.getApps(context).isNotEmpty())

    val model = Firebase.ai(app = firstApp).generativeModel(modelName = "gemini-3.5-flash-lite")
    assertNotNull("Expected generativeModel to be created", model)
  }
}

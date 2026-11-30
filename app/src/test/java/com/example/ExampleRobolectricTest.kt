package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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
    assertEquals("Z3X Finance", appName)
    val dbId = context.getString(R.string.portal_firestore_database_id)
    assertEquals("ai-studio-z3xfinanceportal-82937a72-27ea-4b9a-8037-a7be15659dce", dbId)
  }
}

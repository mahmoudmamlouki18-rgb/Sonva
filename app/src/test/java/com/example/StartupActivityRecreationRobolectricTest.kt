package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration as WorkConfiguration
import androidx.work.WorkManager
import com.example.data.preferences.LegacyFlutterPrefsMigrator
import com.example.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StartupActivityRecreationRobolectricTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  @get:Rule
  val composeRule = createEmptyComposeRule()

  private lateinit var app: Application
  private var storeJob: Job? = null

  @Before
  fun setUp() {
    app = ApplicationProvider.getApplicationContext()
    if (!WorkManager.isInitialized()) {
      WorkManager.initialize(app, WorkConfiguration.Builder().build())
    }
    UserPreferencesRepository.setInstanceForTesting(null)
    app.getSharedPreferences("media_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    app.getSharedPreferences(LegacyFlutterPrefsMigrator.LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
    Shadows.shadowOf(app).grantPermissions(
      android.Manifest.permission.READ_MEDIA_AUDIO,
      android.Manifest.permission.READ_MEDIA_VIDEO,
      android.Manifest.permission.POST_NOTIFICATIONS,
      android.Manifest.permission.READ_EXTERNAL_STORAGE,
    )
  }

  @After
  fun tearDown() {
    UserPreferencesRepository.setInstanceForTesting(null)
    runBlocking {
      storeJob?.cancelAndJoin()
      storeJob = null
    }
  }

  private fun awaitTag(tag: String) {
    val deadline = System.currentTimeMillis() + 5_000L
    while (
      composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() &&
        System.currentTimeMillis() < deadline
    ) {
      Shadows.shadowOf(app.mainLooper).idle()
      composeRule.mainClock.advanceTimeByFrame()
      Thread.sleep(10L)
    }
  }

  @Test
  fun `8_recreating_Activity_and_relaunching_MainActivity_in_same_process_does_not_re_show_Splash`() {
    val storeFile = File(tempFolder.root, "activity_recreate.preferences_pb")
    val job = SupervisorJob()
    storeJob = job
    val repo = UserPreferencesRepository.createForTesting(
      appContext = app,
      dataStore = PreferenceDataStoreFactory.create(
        scope = CoroutineScope(job + Dispatchers.IO),
      ) { storeFile },
    )
    UserPreferencesRepository.setInstanceForTesting(repo)

    composeRule.mainClock.autoAdvance = false
    val controller = Robolectric.buildActivity(MainActivity::class.java).setup()

    // First launch enters Splash and transitions to Welcome after splash delay
    awaitTag("splash_root")
    assertFalse(composeRule.onAllNodesWithTag("splash_root").fetchSemanticsNodes().isEmpty())

    composeRule.mainClock.advanceTimeBy(1900L, ignoreFrameDuration = true)
    composeRule.mainClock.advanceTimeByFrame()
    Shadows.shadowOf(app.mainLooper).idle()
    awaitTag("welcome_circle_logo")
    assertFalse(composeRule.onAllNodesWithTag("welcome_circle_logo").fetchSemanticsNodes().isEmpty())

    // 1) Configuration-change / Activity.recreate() inside the same process
    controller.recreate()
    Shadows.shadowOf(app.mainLooper).idle()
    composeRule.mainClock.advanceTimeByFrame()
    composeRule.mainClock.advanceTimeByFrame()

    assertTrue(composeRule.onAllNodesWithTag("splash_root").fetchSemanticsNodes().isEmpty())
    assertFalse(composeRule.onAllNodesWithTag("welcome_circle_logo").fetchSemanticsNodes().isEmpty())

    // 2) Destroy and relaunch a brand-new MainActivity in the same process
    controller.pause().stop().destroy()
    val secondController = Robolectric.buildActivity(MainActivity::class.java).setup()
    awaitTag("welcome_circle_logo")

    assertTrue(composeRule.onAllNodesWithTag("splash_root").fetchSemanticsNodes().isEmpty())
    assertFalse(composeRule.onAllNodesWithTag("welcome_circle_logo").fetchSemanticsNodes().isEmpty())
    secondController.pause().stop().destroy()
  }
}

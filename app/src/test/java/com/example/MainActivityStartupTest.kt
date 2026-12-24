package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.BackdropStyle
import com.example.data.SpacePreferencesRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MainActivityStartupTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun launcherIntent(ctx: Context): Intent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        setClassName(ctx, MainActivity::class.java.name)
    }

    @Test
    fun launcherIntent_rendersHollowIntroAndTransitionsToOnboarding() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        composeRule.mainClock.autoAdvance = false
        ActivityScenario.launch<MainActivity>(launcherIntent(ctx)).use { scenario ->
            var alive = false
            scenario.onActivity { alive = !it.isFinishing && !it.isDestroyed }
            assertTrue("Activity should stay alive after launcher start", alive)

            repeat(20) {
                composeRule.mainClock.advanceTimeBy(80L)
                composeRule.waitForIdle()
            }
            scenario.onActivity {
                assertFalse("Activity should not crash/finish after intro", it.isFinishing)
            }
        }
    }

    @Test
    fun launcherIntent_onboardingCompleted_midnightSpaceAmoled_rendersHomeSafely() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = SpacePreferencesRepository(ctx)
        runBlocking {
            repo.setOnboardingCompleted(true)
            repo.setThemePresetId("midnight")
            repo.setBackdropStyle(BackdropStyle.SPACE)
            repo.setPureBlack(true)
            repo.setCardOutlines(false)
            repo.setHideInRecents(true)
        }
        composeRule.mainClock.autoAdvance = false
        ActivityScenario.launch<MainActivity>(launcherIntent(ctx)).use { scenario ->
            repeat(20) {
                composeRule.mainClock.advanceTimeBy(80L)
                composeRule.waitForIdle()
            }
            scenario.onActivity {
                assertFalse("Activity should stay alive on Home screen", it.isFinishing)
            }
        }
    }

    @Test
    fun launcherIntent_biometricLockEnabled_rendersLockScreenAndRelocksSafely() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = SpacePreferencesRepository(ctx)
        runBlocking {
            repo.setOnboardingCompleted(true)
            repo.setBiometricLockEnabled(true)
        }
        composeRule.mainClock.autoAdvance = false
        ActivityScenario.launch<MainActivity>(launcherIntent(ctx)).use { scenario ->
            repeat(20) {
                composeRule.mainClock.advanceTimeBy(80L)
                composeRule.waitForIdle()
            }
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            repeat(5) {
                composeRule.mainClock.advanceTimeBy(80L)
                composeRule.waitForIdle()
            }
            scenario.onActivity {
                assertFalse("Activity should stay alive on Biometric lock screen", it.isFinishing)
            }
        }
    }
}

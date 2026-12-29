package com.whitedns.vpn

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.tabs.TabLayout
import org.hamcrest.Description
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.startsWith
import org.hamcrest.TypeSafeMatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectionTestingPageInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var originalLanguage: AppLanguage
    private lateinit var originalTheme: AppThemeMode
    private lateinit var originalSelectedSubscription: String
    private var originalEngine: String? = null
    private var originalAcceptedPolicy: Int? = null

    @Before
    fun setUp() {
        originalLanguage = AppLanguagePreferenceStore(context).read()
        originalTheme = AppThemePreferenceStore(context).read()
        originalSelectedSubscription = UserSubscriptionManager(context).selectedId()
        val engineStore = EngineProfileStore(context)
        originalEngine = engineStore.selectedEngineId()
        val policy = context.getSharedPreferences("white_dns_privacy_policy", Context.MODE_PRIVATE)
        originalAcceptedPolicy = if (policy.contains("accepted_policy_version")) {
            policy.getInt("accepted_policy_version", 0)
        } else {
            null
        }

        AppLocale.apply(context, AppLanguage.English)
        AppThemePreferenceStore(context).save(AppThemeMode.System)
        engineStore.selectMihomo()
        UserSubscriptionManager(context).select(SubscriptionStore.DEFAULT_SUBSCRIPTION_ID)
        PrivacyPolicyAcceptanceStore(context).acceptCurrentVersion()
        assertEquals(VpnState.Stopped, VpnRuntimeStateStore.read(context))
    }

    @After
    fun tearDown() {
        UserSubscriptionManager(context).select(originalSelectedSubscription)
        val engineStore = EngineProfileStore(context)
        if (originalEngine == null) {
            engineStore.selectMihomo()
        } else if (engineStore.profile(originalEngine!!) != null) {
            engineStore.selectEngine(originalEngine!!)
        }
        AppLocale.apply(context, originalLanguage)
        AppThemePreferenceStore(context).save(originalTheme)
        val policy = context.getSharedPreferences("white_dns_privacy_policy", Context.MODE_PRIVATE).edit()
        if (originalAcceptedPolicy == null) {
            policy.remove("accepted_policy_version")
        } else {
            policy.putInt("accepted_policy_version", originalAcceptedPolicy!!)
        }
        policy.commit()
    }

    @Test
    fun opensRedesignedWorkbenchAndBackClosesItWithoutStartingVpnOrTests() {
        ActivityScenario.launch(ProfilesNavigationTestActivity::class.java).use { scenario ->
            onView(
                allOf(
                    withText(R.string.tab_subscriptions),
                    isDescendantOfA(isAssignableFrom(TabLayout::class.java)),
                ),
            ).perform(click())
            onView(withText(R.string.subscriptions_description)).check(matches(isDisplayed()))

            val defaultNameRes = if (
                SubscriptionStore.DEFAULT_SUBSCRIPTION_ID == SubscriptionStore.PUBLIC_SUBSCRIPTION_ID
            ) {
                R.string.subscription_public_name
            } else {
                R.string.subscription_private_name
            }
            val defaultName = context.getString(defaultNameRes)
            onView(withContentDescription(startsWith("$defaultName, ")))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(
                allOf(
                    withText(R.string.subscription_action_test),
                    withinCard(defaultName),
                ),
            ).perform(scrollTo(), click())

            onView(withText(R.string.connection_testing_page_title)).check(matches(isDisplayed()))
            onView(withContentDescription(context.getString(R.string.connection_testing_back)))
                .check(matches(isDisplayed()))
            onView(withText(R.string.connection_test_visible)).check(matches(isDisplayed()))
            scenario.onActivity { activity ->
                val page = allViews(activity.window.decorView)
                    .filterIsInstance<ConnectionTestingPage>()
                    .single()
                assertEquals(View.VISIBLE, page.visibility)
                assertTrue("Workbench surface should be attached", page.childCount > 0)
            }
            assertEquals(VpnState.Stopped, VpnRuntimeStateStore.read(context))

            onView(withContentDescription(context.getString(R.string.connection_testing_back))).perform(click())
            awaitPageClosed(scenario)
            assertEquals(VpnState.Stopped, VpnRuntimeStateStore.read(context))
        }
    }

    private fun awaitPageClosed(scenario: ActivityScenario<ProfilesNavigationTestActivity>) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        var closed = false
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity { activity ->
                val page = allViews(activity.window.decorView)
                    .filterIsInstance<ConnectionTestingPage>()
                    .singleOrNull()
                closed = page != null && page.visibility == View.GONE && page.childCount == 0
            }
            if (closed) return
            SystemClock.sleep(50)
        }
        throw AssertionError("Connection testing page did not close and release its content")
    }

    private fun allViews(view: View): List<View> = listOf(view) + if (view is ViewGroup) {
        (0 until view.childCount).flatMap { allViews(view.getChildAt(it)) }
    } else {
        emptyList()
    }

    private fun withinCard(title: String): Matcher<View> = object : TypeSafeMatcher<View>() {
        override fun describeTo(description: Description) {
            description.appendText("a descendant of the subscription card for ").appendValue(title)
        }

        override fun matchesSafely(view: View): Boolean {
            var ancestor: View? = view
            while (ancestor != null) {
                if (ancestor.contentDescription?.toString()?.startsWith("$title, ") == true) return true
                ancestor = ancestor.parent as? View
            }
            return false
        }
    }
}

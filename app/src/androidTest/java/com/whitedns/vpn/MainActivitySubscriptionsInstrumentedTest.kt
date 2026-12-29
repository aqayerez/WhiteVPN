package com.whitedns.vpn

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.NoMatchingViewException
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withText
import com.google.android.material.tabs.TabLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Description
import org.hamcrest.Matcher
import org.hamcrest.TypeSafeMatcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.startsWith
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivitySubscriptionsInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var originalLanguage: AppLanguage
    private lateinit var originalTheme: AppThemeMode
    private lateinit var originalSelectedSubscription: String
    private var originalEngine: String? = null
    private var originalAcceptedPolicy: Int? = null
    private var originalClipboard: ClipData? = null
    private val cleanupNames = mutableSetOf<String>()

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
        originalClipboard = context.getSystemService(ClipboardManager::class.java).primaryClip
        cleanupNames.clear()

        AppLocale.apply(context, AppLanguage.English)
        AppThemePreferenceStore(context).save(AppThemeMode.System)
        engineStore.selectMihomo()
        UserSubscriptionManager(context).select(SubscriptionStore.DEFAULT_SUBSCRIPTION_ID)
        PrivacyPolicyAcceptanceStore(context).acceptCurrentVersion()
    }

    @After
    fun tearDown() {
        val subscriptions = UserSubscriptionManager(context)
        subscriptions.list().filter { it.name in cleanupNames }.forEach { subscriptions.delete(it.id) }
        subscriptions.select(originalSelectedSubscription)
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
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard.primaryClip?.description?.label == CLIP_LABEL) {
            originalClipboard?.let(clipboard::setPrimaryClip) ?: run {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    clipboard.clearPrimaryClip()
                } else {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        }
    }

    @Test
    fun profilesTabShowsActiveSubscriptionsAndAddEditDialogsPreserveTheirData() {
        assertEquals(VpnState.Stopped, VpnRuntimeStateStore.read(context))
        val name = "UI subscription ${System.nanoTime()}"
        val updatedName = "$name edited"
        cleanupNames += name
        cleanupNames += updatedName
        val source = "vless://00000000-0000-0000-0000-000000000001@vless.example.com:443?security=tls&type=ws&host=edge.example.com&path=%2Fvpn&sni=edge.example.com#UI%20source"
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, source))

        ActivityScenario.launch(ProfilesNavigationTestActivity::class.java).use {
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
            onView(withContentDescription(startsWith("${context.getString(defaultNameRes)}, ")))
                .perform(scrollTo())
                .check(matches(isDisplayed()))

            onView(withText(R.string.subscription_add)).perform(scrollTo(), click())
            onView(withText(R.string.subscription_from_clipboard)).perform(click())
            onView(withText(R.string.subscription_add_title)).check(matches(isDisplayed()))
            onView(allOf(isAssignableFrom(EditText::class.java), withText("UI source")))
                .perform(replaceText(name), closeSoftKeyboard())
            onView(allOf(isAssignableFrom(EditText::class.java), withText(source))).check(matches(isDisplayed()))
            onView(allOf(withText(R.string.subscription_add), isDisplayed())).inRoot(isDialog()).perform(click())

            awaitSubscriptionVisible(name)
            val added = UserSubscriptionManager(context).list().single { it.name == name }

            onView(allOf(withText(R.string.subscription_action_options), isDisplayed(), withinCard(name)))
                .perform(scrollTo(), click())
            onView(withText(R.string.subscription_action_edit)).perform(click())
            onView(withText(R.string.subscription_edit_title)).check(matches(isDisplayed()))
            onView(allOf(isAssignableFrom(EditText::class.java), withText(name))).check(matches(isDisplayed()))
            onView(allOf(isAssignableFrom(EditText::class.java), withText(source))).check(matches(isDisplayed()))
            onView(allOf(isAssignableFrom(EditText::class.java), withText(name)))
                .perform(replaceText(updatedName), closeSoftKeyboard())
            onView(allOf(withText(R.string.split_tunnel_save), isDisplayed())).inRoot(isDialog()).perform(click())

            awaitSubscriptionVisible(updatedName)
            assertFalse(UserSubscriptionManager(context).list().any { it.id == added.id && it.name == name })
            assertNotNull(UserSubscriptionManager(context).list().singleOrNull { it.id == added.id && it.name == updatedName })
            assertEquals(VpnState.Stopped, VpnRuntimeStateStore.read(context))
        }
    }

    private fun awaitSubscriptionVisible(name: String) {
        val deadline = android.os.SystemClock.uptimeMillis() + 10_000
        var lastMissing: NoMatchingViewException? = null
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            try {
                onView(withContentDescription(startsWith("$name, ")))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()))
                return
            } catch (missing: NoMatchingViewException) {
                lastMissing = missing
                android.os.SystemClock.sleep(50)
            }
        }
        throw AssertionError("Subscription card never became visible: $name", lastMissing)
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

    companion object {
        private const val CLIP_LABEL = "subscriptions-instrumented-test"
    }
}

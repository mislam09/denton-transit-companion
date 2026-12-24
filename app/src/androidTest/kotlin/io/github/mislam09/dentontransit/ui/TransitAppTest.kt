package io.github.mislam09.dentontransit.ui

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.DarkMode
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.dp
import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.SnapshotSource
import io.github.mislam09.dentontransit.appContext
import io.github.mislam09.dentontransit.clockAt
import io.github.mislam09.dentontransit.data.FeedSource
import io.github.mislam09.dentontransit.data.db.NextScheduleEntity
import io.github.mislam09.dentontransit.data.db.RecentTripEntity
import io.github.mislam09.dentontransit.inMemoryDatabase
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertTrue

/** Uses the app as a rider would, on the published schedule and at fixed dates. */
@OptIn(ExperimentalTestApi::class)
class TransitAppTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var container: AppContainer? = null

    /** The screens are still showing here and may query, so the in-memory database is left to the end of the process. */
    @After
    fun stopBackgroundWork() {
        container?.scope?.cancel()
    }

    private fun open(
        at: String,
        display: DeviceConfigurationOverride = DeviceConfigurationOverride.DarkMode(false),
        source: FeedSource = SnapshotSource(),
    ) {
        val started = AppContainer(inMemoryDatabase(), source, appContext.cacheDir, clockAt(at))
        container = started
        // Checks contrast, touch targets and labels on every screen the tests act on. Needs Android 14.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) compose.enableAccessibilityChecks()
        started.updater.update()
        compose.setContent { DeviceConfigurationOverride(display) { TransitApp(started) } }
    }

    private fun waitFor(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), TIMEOUT_MS)

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodes(hasText(text, substring = true)).onFirst().performClick()
    }

    @Test
    fun homeShowsTheNextCampusTripsAndPlansForAClass() {
        open(at = "2027-01-13T08:05")
        waitFor("Next scheduled direct trips today")
        compose.onNodeWithText("8:15 AM", substring = true).assertIsDisplayed()
        tap("Plan for today")
        // The 9:13 trip arrives at 9:33, too late for a 9:30 class.
        waitFor("8:59 AM \u2192 9:17 AM")
        compose.onNodeWithText("13 min to spare", substring = true).assertIsDisplayed()
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Show earlier trips"))
        tap("Show earlier trips")
        waitFor("8:46 AM \u2192 9:06 AM")
    }

    @Test
    fun aHolidaySaysSoAndOffersTheNextDateWithService() {
        open(at = "2026-12-25T08:00")
        waitFor("No service on Fri, Dec 25")
        waitFor("No direct trips left today. Next: Sat, Dec 26")
        tap("Plan for Sat, Dec 26")
        waitFor("9:07 AM \u2192 9:29 AM")
        compose.onNodeWithContentDescription("Back").performClick()

        compose.onNodeWithText("Plan").performClick()
        tap("Choose a stop")
        tap("UNT Transfer")
        tap("Choose a stop")
        tap("Discovery Park")
        waitFor("No service on Fri, Dec 25")
        tap("Try Sat, Dec 26")
        waitFor("Direct")
    }

    @Test
    fun afterTheLastTripThePlanSaysWhenItLeft() {
        open(at = "2027-01-16T18:30")
        waitFor("Saved stops")
        compose.onNodeWithText("Plan").performClick()
        tap("Choose a stop")
        compose.onNode(hasSetTextAction()).performTextInput("cardinal")
        tap("NB Cardinal @ McKinney")
        tap("Choose a stop")
        compose.onNode(hasSetTextAction()).performTextInput("nctc")
        tap("NCTC Campus")
        waitFor("The last trip has left")
        waitFor("left at 6:19 PM")
        compose.onNodeWithText("Try Mon, Jan 18").assertIsDisplayed()
    }

    @Test
    fun aTripThatEndsWithAWalkShowsTheMinuteItIsOver() {
        open(at = "2027-01-16T09:00")
        waitFor("Saved stops")
        val trip = RecentTripEntity(
            "839071", "2501909", "NB Cardinal @ McKinney", "NCTC Campus", arriveByMinute = 23 * 60, lastUsedAt = 1,
        )
        runBlocking { container!!.saved.recordTrip(trip) }
        waitFor("Recent trips")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("NB Cardinal @ McKinney to NCTC Campus"))
        tap("NB Cardinal @ McKinney to NCTC Campus")
        // The walk from the last stop ends some seconds after 6:39.
        waitFor("6:19 PM \u2192 6:40 PM")
        compose.onNodeWithText("21 min \u00b7", substring = true).assertIsDisplayed()
        compose.onNodeWithText("4 h 20 min to spare", substring = true).assertIsDisplayed()
    }

    @Test
    fun aStopFoundBySearchCanBeSavedToHome() {
        open(at = "2027-01-13T08:05")
        tap("Search")
        compose.onNode(hasSetTextAction()).performTextInput("downtown denton")
        tap("DDTC")
        waitFor("Scheduled departures")
        compose.onNodeWithContentDescription("Save stop").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Remove saved stop"), TIMEOUT_MS)
        tap("Home")
        waitFor("Saved stops")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("DDTC"))
        compose.onNodeWithText("DDTC").assertIsDisplayed()
    }

    @Test
    fun aRecentTripWhoseStopIsGoneSaysSo() {
        open(at = "2027-01-13T08:05")
        waitFor("Saved stops")
        val trip = RecentTripEntity("839387", "gone", "Discovery Park", "Old Stop", arriveByMinute = 570, lastUsedAt = 1)
        runBlocking { container!!.saved.recordTrip(trip) }
        waitFor("Recent trips")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Discovery Park to Old Stop"))
        compose.onNodeWithText("A stop of this trip is not in the current schedule.").assertIsDisplayed()
        compose.onNodeWithText("Discovery Park to Old Stop").assertHasNoClickAction()
        compose.onNodeWithContentDescription("Remove trip from this list").performClick()
        compose.waitUntilDoesNotExist(hasText("Recent trips"), TIMEOUT_MS)
    }

    @Test
    fun aRouteShowsItsDirectionsAndATripItsStops() {
        open(at = "2027-01-13T08:05")
        tap("Search")
        compose.onNode(hasSetTextAction()).performTextInput("dp141")
        tap("Discovery Park \u2013 UNT Transfer")
        tap("UNT Transfer to Discovery Park")
        waitFor("Scheduled from Union 4")
        tap("8:15 AM")
        waitFor("Your stop")
        waitFor("Scheduled for Wed, Jan 13")
        compose.onNodeWithText("WB Oak @ Fry").assertIsDisplayed()
    }

    @Test
    fun theMainFlowWorksInTheDarkWithLargeText() {
        open(
            at = "2027-01-13T08:05",
            display = DeviceConfigurationOverride.DarkMode(true) then DeviceConfigurationOverride.FontScale(2f),
        )
        waitFor("Next scheduled direct trips today")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Plan for today"))
        tap("Plan for today")
        waitFor("8:59 AM \u2192 9:17 AM")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Show earlier trips"))
        tap("Show earlier trips")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("8:46 AM \u2192 9:06 AM"))
    }

    @Test
    fun departureTimesOfARouteStayApartWithLargeText() {
        open(at = "2026-12-23T08:05", display = DeviceConfigurationOverride.FontScale(2f))
        waitFor("Next scheduled direct trips today")
        compose.onNodeWithText("Search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("DP141")
        tap("Sign: Discovery Prk")
        waitFor("7:50 AM")
        val first = compose.onNodeWithText("7:00 AM").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithText("7:50 AM").getUnclippedBoundsInRoot()
        assertTrue(second.left - first.right >= 8.dp || second.top >= first.bottom, "$first and $second touch")
    }

    @Test
    fun withoutANetworkTheFirstLaunchExplainsAndRetries() {
        val online = AtomicBoolean(false)
        val snapshot = SnapshotSource()
        open(at = "2027-01-13T08:05") { known, destination ->
            if (!online.get()) throw IOException("offline")
            snapshot.fetch(known, destination)
        }
        waitFor("Check your internet connection")
        online.set(true)
        tap("Try again")
        waitFor("Next scheduled direct trips today")
    }

    @Test
    fun aNewerScheduleThatCannotBeUsedIsAnnouncedUntilOneCan() {
        val broken = AtomicBoolean(false)
        val snapshot = SnapshotSource()
        open(at = "2027-01-13T08:05") { known, destination ->
            snapshot.fetch(known, destination).also { if (broken.get()) destination.writeText("damaged") }
        }
        waitFor("Next scheduled direct trips today")
        compose.onNodeWithText("cannot use", substring = true).assertDoesNotExist()
        broken.set(true)
        container!!.updater.update()
        waitFor("DCTA has published a schedule that this app cannot use")
        compose.onNodeWithText("Next scheduled direct trips today").assertIsDisplayed()
        broken.set(false)
        container!!.updater.update()
        compose.waitUntilDoesNotExist(hasText("cannot use", substring = true), TIMEOUT_MS)
    }

    @Test
    fun aScheduleThatIsWaitingIsAnnouncedBesideAHoliday() {
        open(at = "2026-12-25T08:00")
        waitFor("No service on Fri, Dec 25")
        val spring = NextScheduleEntity(LocalDate.of(2027, 1, 11).toEpochDay(), etag = null, lastModified = null)
        runBlocking { container!!.database.scheduleDao().setNext(spring) }
        waitFor("A new schedule starts on Jan 11, 2027")
        compose.onNodeWithText("No service on Fri, Dec 25").assertIsDisplayed()
        compose.onNodeWithContentDescription("Schedule and about").performClick()
        waitFor("Starts on Jan 11, 2027 and is already on this phone")
    }

    @Test
    fun anExpiredScheduleIsNotPresentedAsCurrent() {
        open(at = "2027-03-20T08:00")
        waitFor("This schedule ended on Mar 7, 2027")
        waitFor("No direct trips are left in this schedule.")
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }
}

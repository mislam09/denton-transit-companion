package io.github.mislam09.dentontransit.ui

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.ui.common.DentonTransitTheme
import io.github.mislam09.dentontransit.ui.common.LoadingBox
import io.github.mislam09.dentontransit.ui.common.LocalFormats
import io.github.mislam09.dentontransit.ui.common.rememberFormats
import io.github.mislam09.dentontransit.ui.home.HomeScreen
import io.github.mislam09.dentontransit.ui.home.HomeViewModel
import io.github.mislam09.dentontransit.ui.plan.PlanScreen
import io.github.mislam09.dentontransit.ui.plan.PlanViewModel
import io.github.mislam09.dentontransit.ui.route.RouteScreen
import io.github.mislam09.dentontransit.ui.route.RouteViewModel
import io.github.mislam09.dentontransit.ui.schedule.FirstDownloadScreen
import io.github.mislam09.dentontransit.ui.schedule.ScheduleScreen
import io.github.mislam09.dentontransit.ui.search.SearchScreen
import io.github.mislam09.dentontransit.ui.stop.StopScreen
import io.github.mislam09.dentontransit.ui.stop.StopViewModel
import io.github.mislam09.dentontransit.ui.trip.TripScreen
import io.github.mislam09.dentontransit.ui.trip.TripViewModel
import java.time.LocalDate
import java.time.LocalTime

private const val HOME = "home"
private const val PLAN = "plan"
private const val SEARCH = "search"
private const val SCHEDULE = "schedule"
private const val PLAN_ROUTE =
    "$PLAN?from={${PlanViewModel.FROM}}&to={${PlanViewModel.TO}}&date={${PlanViewModel.DATE}}&time={${PlanViewModel.TIME}}"

private enum class Tab(val route: String, val label: Int, val icon: Int) {
    HOME_TAB(HOME, R.string.tab_home, R.drawable.ic_home),
    PLAN_TAB(PLAN_ROUTE, R.string.tab_plan, R.drawable.ic_plan),
    SEARCH_TAB(SEARCH, R.string.tab_search, R.drawable.ic_search),
}

/** Where screens can send the user. Ids come from the feed and may contain any character. */
class Navigator(private val controller: NavHostController) {
    fun back() {
        controller.popBackStack()
    }

    /** Back from a screen that is also a tab, or null when it was opened as the tab. */
    fun backFromTab(): (() -> Unit)? {
        val entry = controller.currentBackStackEntry
        val openedWithTrip = entry?.arguments?.getString(PlanViewModel.FROM) ?: entry?.arguments?.getString(PlanViewModel.TO)
        return if (openedWithTrip != null) ::back else null
    }

    fun openStop(stopId: String) = controller.navigate("stop/${Uri.encode(stopId)}")

    fun openRoute(routeId: String) = controller.navigate("route/${Uri.encode(routeId)}")

    fun openTrip(tripId: String, serviceDate: LocalDate, boardStopId: String) =
        controller.navigate("trip/${Uri.encode(tripId)}/$serviceDate?board=${Uri.encode(boardStopId)}")

    fun openSchedule() = controller.navigate(SCHEDULE)

    fun openPlan(from: String? = null, to: String? = null, date: LocalDate? = null, arriveBy: LocalTime? = null) {
        val arguments = listOf(
            PlanViewModel.FROM to from,
            PlanViewModel.TO to to,
            PlanViewModel.DATE to date,
            PlanViewModel.TIME to arriveBy,
        )
        controller.navigate(
            "$PLAN?" + arguments.filter { it.second != null }
                .joinToString("&") { (name, value) -> "$name=${Uri.encode(value.toString())}" },
        )
    }

    /** Returns to a tab that is already open below this screen, or else opens it as it was last left. */
    fun openTab(route: String) {
        if (controller.popBackStack(route, inclusive = false, saveState = route == HOME)) return
        controller.navigate(route.substringBefore('?')) {
            popUpTo(HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}

@Composable
fun TransitApp(container: AppContainer) {
    DentonTransitTheme {
        val state by container.repository.schedule.collectAsStateWithLifecycle()
        val update by container.updater.state.collectAsStateWithLifecycle()
        when (val current = state) {
            ScheduleState.Loading -> Surface { LoadingBox() }
            ScheduleState.Missing -> FirstDownloadScreen(update, container.updater::update)
            is ScheduleState.Ready -> CompositionLocalProvider(
                LocalFormats provides rememberFormats(current.schedule.time.zone),
            ) { Main(container, current.schedule) }
        }
    }
}

@Composable
private fun Main(container: AppContainer, schedule: Schedule) {
    val controller = rememberNavController()
    val navigator = remember(controller) { Navigator(controller) }
    Scaffold(
        bottomBar = { Tabs(controller, navigator) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        // The tabs cover the bottom inset only. In landscape the system buttons can be at the side.
        val covered = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        Column(Modifier.padding(padding).consumeWindowInsets(covered)) {
            NavHost(controller, startDestination = HOME) { screens(container, schedule, navigator) }
        }
    }
}

@Composable
private fun Tabs(controller: NavHostController, navigator: Navigator) {
    val entry by controller.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    NavigationBar {
        for (tab in Tab.entries) {
            NavigationBarItem(
                selected = current == tab.route,
                onClick = { navigator.openTab(tab.route) },
                icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                label = { Text(stringResource(tab.label)) },
            )
        }
    }
}

private fun NavGraphBuilder.screens(container: AppContainer, schedule: Schedule, navigator: Navigator) {
    composable(HOME) {
        val model = viewModel { HomeViewModel(container) }
        val state by model.state.collectAsStateWithLifecycle()
        HomeScreen(state, model, navigator)
    }
    composable(
        PLAN_ROUTE,
        listOf(PlanViewModel.FROM, PlanViewModel.TO, PlanViewModel.DATE, PlanViewModel.TIME)
            .map { navArgument(it) { nullable = true } },
    ) {
        val model = viewModel { PlanViewModel(container, createSavedStateHandle()) }
        val state by model.state.collectAsStateWithLifecycle()
        PlanScreen(state, model, navigator)
    }
    composable(SEARCH) { SearchScreen(schedule, navigator) }
    composable("stop/{id}") { entry ->
        val id = entry.text("id")
        val model = viewModel { StopViewModel(container, id) }
        val state by model.state.collectAsStateWithLifecycle()
        StopScreen(state, model, navigator)
    }
    composable("route/{id}") { entry ->
        val id = entry.text("id")
        val model = viewModel { RouteViewModel(container, id) }
        val state by model.state.collectAsStateWithLifecycle()
        RouteScreen(state, model, navigator)
    }
    composable("trip/{id}/{date}?board={board}", listOf(navArgument("board") { nullable = true })) { entry ->
        val id = entry.text("id")
        val date = LocalDate.parse(entry.text("date"))
        val model = viewModel { TripViewModel(container, id, date) }
        val state by model.state.collectAsStateWithLifecycle()
        TripScreen(state, entry.arguments?.getString("board"), navigator)
    }
    composable(SCHEDULE) {
        val info by container.repository.info.collectAsStateWithLifecycle(null)
        val nextStartsOn by container.repository.nextStartsOn.collectAsStateWithLifecycle(null)
        val update by container.updater.state.collectAsStateWithLifecycle()
        ScheduleScreen(info, nextStartsOn, schedule, update, container.updater::update, navigator::back)
    }
}

private fun NavBackStackEntry.text(name: String): String = checkNotNull(arguments?.getString(name))

package io.github.mislam09.dentontransit.ui.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.places.CampusPlaces
import io.github.mislam09.dentontransit.core.places.PlaceSearch
import io.github.mislam09.dentontransit.core.places.Searchable
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.data.db.RouteEntity
import io.github.mislam09.dentontransit.ui.Navigator
import io.github.mislam09.dentontransit.ui.common.FootNote
import io.github.mislam09.dentontransit.ui.common.IconAction
import io.github.mislam09.dentontransit.ui.common.ListRow
import io.github.mislam09.dentontransit.ui.common.RouteBadge
import io.github.mislam09.dentontransit.ui.common.Screen
import io.github.mislam09.dentontransit.ui.common.ScreenTitle
import io.github.mislam09.dentontransit.ui.common.SectionHeader
import io.github.mislam09.dentontransit.ui.common.routeTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Results(val routes: List<RouteEntity>, val stops: List<Stop>)

private class ScheduleSearch(private val schedule: Schedule) {
    private val routes = PlaceSearch(
        schedule.routes.values.map { route ->
            Searchable(
                route, route.code, listOfNotNull(route.lineName, route.firstTerminus, route.secondTerminus),
            )
        },
    )
    private val stops = PlaceSearch(
        schedule.stops.values.map { stop ->
            val station = schedule.station(stop)
            Searchable(
                item = stop,
                name = stop.name,
                keywords = listOfNotNull(stop.code, stop.description, station?.name) + CampusPlaces.aliases(stop),
                // A whole station is usually what someone means; its bays come last.
                priority = if (stop.isStation) 0 else if (station == null) 1 else 2,
            )
        },
    )

    private val campuses = schedule.campus?.let { setOf(it.mainCampusStopId, it.discoveryParkStopId) }.orEmpty()

    /** Everything when there is no query to narrow it down: the campuses, other stations, then stops by name. */
    fun search(query: String): Results = if (query.isBlank()) {
        Results(
            schedule.routes.values.sortedBy(RouteEntity::code),
            schedule.stops.values.filter { it.parentId == null }
                .sortedWith(compareBy({ it.id !in campuses }, { !it.isStation }, Stop::name)),
        )
    } else {
        Results(routes.search(query), stops.search(query))
    }
}

@Composable
private fun rememberResults(schedule: Schedule, query: String): Results? {
    val search = remember(schedule) { lazy { ScheduleSearch(schedule) } }
    return produceState<Results?>(null, schedule, query) {
        value = withContext(Dispatchers.Default) { search.value.search(query) }
    }.value
}

@Composable
fun SearchScreen(schedule: Schedule, navigator: Navigator) {
    var query by rememberSaveable { mutableStateOf("") }
    Screen(title = { ScreenTitle(stringResource(R.string.search_title)) }, onBack = null) { padding ->
        Column(Modifier.padding(padding)) {
            QueryField(query, R.string.search_label, { query = it })
            val results = rememberResults(schedule, query) ?: return@Column
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                if (results.routes.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.routes), Modifier.padding(horizontal = 16.dp)) }
                    items(results.routes, key = { "route ${it.id}" }) { route ->
                        ListRow(
                            title = routeTitle(route),
                            detail = route.lineName?.let { stringResource(R.string.sign, it) },
                            leading = { RouteBadge(route) },
                            onClick = { navigator.openRoute(route.id) },
                        )
                    }
                }
                if (results.stops.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.stops), Modifier.padding(horizontal = 16.dp)) }
                    stopRows(results.stops, schedule, navigator::openStop)
                }
                if (results.routes.isEmpty() && results.stops.isEmpty()) item { NothingFound(query) }
            }
        }
    }
}

/** Full-screen choice of one stop, for the ends of a trip. */
@Composable
fun StopPicker(title: String, schedule: Schedule, onBack: () -> Unit, onChoose: (stopId: String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    Screen(title = { ScreenTitle(title) }, onBack = onBack) { padding ->
        Column(Modifier.padding(padding)) {
            QueryField(query, R.string.search_stops_label, { query = it }, Modifier.focusRequester(focus))
            LaunchedEffect(Unit) { focus.requestFocus() }
            val results = rememberResults(schedule, query) ?: return@Column
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                stopRows(results.stops, schedule, onChoose)
                if (results.stops.isEmpty()) item { NothingFound(query) }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.stopRows(
    stops: List<Stop>,
    schedule: Schedule,
    onClick: (stopId: String) -> Unit,
) = items(stops, key = { "stop ${it.id}" }) { stop ->
    ListRow(title = stop.name, detail = stopDetail(stop, schedule), onClick = { onClick(stop.id) })
}

@Composable
private fun stopDetail(stop: Stop, schedule: Schedule): String {
    val routes = schedule.routesByStop[stop.id].orEmpty().joinToString(", ", transform = RouteEntity::code)
    return listOfNotNull(schedule.station(stop)?.name, stop.description, routes.ifEmpty { null })
        .joinToString(" \u00b7 ")
        .ifEmpty { stringResource(R.string.no_routes_here) }
}

@Composable
private fun NothingFound(query: String) =
    FootNote(stringResource(R.string.nothing_found, query.trim()), Modifier.padding(horizontal = 16.dp))

@Composable
private fun QueryField(query: String, label: Int, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        label = { Text(stringResource(label)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconAction(R.drawable.ic_close, R.string.clear_search) { onChange("") }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

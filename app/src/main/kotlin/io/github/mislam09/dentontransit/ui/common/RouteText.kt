package io.github.mislam09.dentontransit.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.data.db.RouteEntity

/** Where a route runs, since the names in the feed do not say. */
@Composable
fun routeTitle(route: RouteEntity): String {
    val first = route.firstTerminus
    val second = route.secondTerminus
    return when {
        first != null && second != null -> stringResource(R.string.route_between, first, second)
        else -> first ?: route.lineName ?: route.code
    }
}

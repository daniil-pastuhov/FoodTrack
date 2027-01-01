package com.foodtracker.android.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** The screens that Back finds as they were left (scroll, search, tab chip). Every other screen
 *  opens afresh, or keeps its state somewhere of its own (Home's list, the add/edit form). */
private val LarderRoute.keepsPlace: Boolean
    get() = when (this) {
        LarderRoute.Settings, LarderRoute.Recipe, LarderRoute.RecipeForm, LarderRoute.RecipeSettings,
        is LarderRoute.RecipeResult -> true
        else -> false
    }

/** [content] of [screen], with its `rememberSaveable` state kept in this holder while another
 *  screen shows, if it is one that [keepsPlace]. */
@Composable
fun SaveableStateHolder.KeptScreen(screen: LarderRoute, content: @Composable () -> Unit) {
    if (screen.keepsPlace) SaveableStateProvider(screen.toString(), content) else content()
}

/**
 * Forgets the state of every screen that Back no longer leads to from [current], so it opens from
 * the top next time: a tab left for another one, a form or a recipe left with Back. [backFrom] is
 * where Back goes from a screen ([larderBackTarget]).
 */
@Composable
fun SaveableStateHolder.ForgetLeftScreens(current: LarderRoute, backFrom: (LarderRoute) -> LarderRoute?) {
    val reachable = screensUnder(current, backFrom).filter { it.keepsPlace }.map { it.toString() }
    var kept by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(reachable) {
        (kept - reachable.toSet()).forEach(::removeState)
        kept = reachable
    }
}

/** [current] and every screen Back leads to from it, one after the other. */
internal fun screensUnder(current: LarderRoute, backFrom: (LarderRoute) -> LarderRoute?): Set<LarderRoute> {
    val screens = linkedSetOf(current)
    var next = backFrom(current)
    while (next != null && screens.add(next)) next = backFrom(next)
    return screens
}

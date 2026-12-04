package net.hanggok.dgbus.android

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.AuthState
import net.hanggok.dgbus.FavKind
import net.hanggok.dgbus.Favorite
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.widget.WidgetKind
import net.hanggok.dgbus.android.widget.awaitHydratedFavorites
import net.hanggok.dgbus.android.widget.badgeTextIsDark
import net.hanggok.dgbus.android.widget.isLoginRequired
import net.hanggok.dgbus.android.widget.widgetContentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLogicTest {
    @Test
    fun widgetContentKindPrioritizesLoginThenLoadingThenFavorites() {
        assertEquals(
            WidgetKind.Login,
            widgetContentKind(authIsLoginState = true, favoritesCount = 0, loaded = false),
        )
        assertEquals(
            WidgetKind.Login,
            widgetContentKind(authIsLoginState = true, favoritesCount = 3, loaded = true),
        )
        assertEquals(
            WidgetKind.Loading,
            widgetContentKind(authIsLoginState = false, favoritesCount = 0, loaded = false),
        )
        assertEquals(
            WidgetKind.Loading,
            widgetContentKind(authIsLoginState = false, favoritesCount = 2, loaded = false),
        )
        assertEquals(
            WidgetKind.NoFavorites,
            widgetContentKind(authIsLoginState = false, favoritesCount = 0, loaded = true),
        )
        assertEquals(
            WidgetKind.NoFavorites,
            widgetContentKind(authIsLoginState = false, favoritesCount = -1, loaded = true),
        )
        assertEquals(
            WidgetKind.Arrivals,
            widgetContentKind(authIsLoginState = false, favoritesCount = 1, loaded = true),
        )
        assertEquals(
            WidgetKind.Arrivals,
            widgetContentKind(authIsLoginState = false, favoritesCount = 3, loaded = true),
        )
    }

    @Test
    fun badgeTextIsDarkForGyeongsanAndYeongcheonOnly() {
        assertTrue(badgeTextIsDark(Region.Gyeongsan))
        assertTrue(badgeTextIsDark(Region.Yeongcheon))
        assertFalse(badgeTextIsDark(Region.Daegu))
    }

    @Test
    fun isLoginRequiredMatchesNeedsLoginAndExpired() {
        assertTrue(isLoginRequired(AuthState.NeedsLogin))
        assertTrue(isLoginRequired(AuthState.Expired))
        assertFalse(isLoginRequired(AuthState.NotRequired))
        assertFalse(isLoginRequired(AuthState.Authenticated(expiresAt = null)))
        assertFalse(isLoginRequired(AuthState.Authenticated(expiresAt = 1_700_000_000_000L)))
    }

    @Test
    fun awaitHydratedFavoritesWaitsForHydrationAndFallsBackOnEmptyTimeout() = runTest {
        val sample = Favorite(
            id = "stop:7001001",
            kind = FavKind.Stop,
            title = "반월당",
            subtitle = "7001001",
            bsId = "7001001",
        )

        val hydrating = MutableStateFlow<List<Favorite>>(emptyList())
        val emitter = launch {
            delay(500L)
            hydrating.value = listOf(sample)
        }
        val hydrated = awaitHydratedFavorites(
            favoritesFlow = hydrating,
            currentValue = { hydrating.value },
            timeoutMs = 2_000L,
        )
        emitter.join()
        assertEquals(listOf(sample), hydrated)

        val alwaysEmpty = MutableStateFlow<List<Favorite>>(emptyList())
        val timedOut = awaitHydratedFavorites(
            favoritesFlow = alwaysEmpty,
            currentValue = { alwaysEmpty.value },
            timeoutMs = 2_000L,
        )
        assertTrue(timedOut.isEmpty())
    }
}

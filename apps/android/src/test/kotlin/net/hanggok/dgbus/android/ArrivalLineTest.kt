package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.ui.ArrivalEmphasis
import net.hanggok.dgbus.android.ui.FavoriteIds
import net.hanggok.dgbus.android.ui.arrivalEmphasis
import net.hanggok.dgbus.store.ArrivalUi
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArrivalLineTest {
    private fun row(
        eta: String = "5분",
        minutes: Int? = 5,
        estimated: Boolean = false,
        ended: Boolean = false,
        pre: Boolean = false,
    ) = ArrivalUi(
        routeId = "r1",
        routeLabel = "401",
        direction = null,
        region = Region.Unknown,
        express = false,
        lowFloor = null,
        etaText = eta,
        stopsLeftText = "",
        minutes = minutes,
        stopsLeft = null,
        estimated = estimated,
        serviceEnded = ended,
        preDeparture = pre,
    )

    @Test
    fun soonUsesAccentOnlyForOfficialValues() {
        assertEquals(ArrivalEmphasis.Soon, arrivalEmphasis(row("곧 도착", 0)))
        assertEquals(ArrivalEmphasis.Soon, arrivalEmphasis(row("2분", 2)))
        assertEquals(ArrivalEmphasis.Normal, arrivalEmphasis(row("5분", 5)))
    }

    @Test
    fun estimateNeverLooksOfficial() {
        assertEquals(ArrivalEmphasis.Estimated, arrivalEmphasis(row("곧 도착", 0, estimated = true)))
    }

    @Test
    fun endedAndPreDepartureUseTypedFlags() {
        assertEquals(ArrivalEmphasis.Ended, arrivalEmphasis(row("운행종료", null, ended = true)))
        assertEquals(ArrivalEmphasis.Normal, arrivalEmphasis(row("1분 후 출발", 1, pre = true)))
    }

    @Test
    fun favoriteIdsKeepKindsApart() {
        val stop = Favorite(FavoriteIds.stop("7001"), FavoriteKind.Stop, "정류장")
        val route = Favorite(FavoriteIds.route("7001"), FavoriteKind.Route, "노선")
        assertEquals("7001", FavoriteIds.bsIdOf(stop))
        assertNull(FavoriteIds.routeIdOf(stop))
        assertEquals("7001", FavoriteIds.routeIdOf(route))
        assertNull(FavoriteIds.bsIdOf(route))
        assert(stop.id != route.id)
    }
}

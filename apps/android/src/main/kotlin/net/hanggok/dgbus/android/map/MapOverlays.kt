package net.hanggok.dgbus.android

import android.graphics.PointF
import com.naver.maps.geometry.LatLng
import com.naver.maps.map.NaverMap
import com.naver.maps.map.overlay.Align
import com.naver.maps.map.overlay.CircleOverlay
import com.naver.maps.map.overlay.Marker
import com.naver.maps.map.overlay.OverlayImage
import com.naver.maps.map.overlay.PathOverlay
import net.hanggok.dgbus.map.StopMarkerPlan
import net.hanggok.dgbus.map.applyPriority
import net.hanggok.dgbus.map.expressPlan
import net.hanggok.dgbus.map.planCatalogDots
import net.hanggok.dgbus.map.planRouteStops
import net.hanggok.dgbus.map.smoothPath
import net.hanggok.dgbus.map.stoppedStops
import net.hanggok.dgbus.model.LatLng as SLatLng
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.markerLabel
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Everything one [MapOverlays.apply] needs from the host. */
internal class ApplyCtx(
    val layer: SceneLayer,
    val zoom: Int,
    val dark: Boolean,
    val catalog: List<CatalogStopUi>,
    val nowMs: Long,
    val viewW: Int,
    val viewH: Int,
    val metersPerDp: Double,
) {
    fun withNow(nowMs: Long) = ApplyCtx(layer, zoom, dark, catalog, nowMs, viewW, viewH, metersPerDp)
}

internal class OverlayCallbacks(
    val onVehicleTap: (VehicleUi) -> Unit,
    val onStopTap: (String) -> Unit,
    /** Cluster badge tapped: the buses it stands for (nearest first) and the badge's px position in the map view. */
    val onCluster: (List<VehicleUi>, Float, Float) -> Unit,
)

private class CachedIcon(val image: OverlayImage, val width: Int, val height: Int, val ax: Float, val ay: Float)

private class BusEntry(val id: String, val marker: Marker) {
    var spec: BusMarkerSpec? = null
    var look = VehicleLook(visible = true, alpha = 1f, stopLevel = false, highlighted = false, otherDir = false, live = true)
    var lat = Double.NaN
    var lng = Double.NaN
    var shownLat = Double.NaN
    var shownLng = Double.NaN
    var heading = 0.0
    var headingMs = 0L
    var alpha = 1f
    var z = 100
    var scaled = false
    var shownVisible: Boolean? = null
    var clusterHidden = false
    var culled = false
    var iconWidthPx = 0
    var tail: PathOverlay? = null
    var tailSig = 0
    var tailMs = 0L
    var badge: Marker? = null
    var badgeKey: Triple<Int, Int, Boolean>? = null
    var badgeMembers: List<VehicleUi> = emptyList()
}

private class StopEntry(val bsId: String, val marker: Marker) {
    var spec: StopDotSpec? = null
    var caption: String? = null
    var alpha = 1f
    var z = 0
}

private class RingEntry(val bsId: String, val marker: Marker, val pulse: Marker?)

/**
 * Owns every overlay drawn on the one shared map: buses (replayed by the shared [MotionEngine] each frame), tails,
 * route lines and stop dots, catalog dots, stopped rings, cluster badges, home stars and the me dot.
 * [sync] diffs a new scene layer in; [tick] advances the per-frame parts.
 */
internal class MapOverlays(private val density: Float, private val reducedMotion: Boolean) {
    var callbacks = OverlayCallbacks({}, {}, { _, _, _ -> })
    val roster = VehicleRoster()

    /** Margin-grown visible box: buses outside it skip `setPosition` (web `inBox` / `v.shownPos`). */
    var viewBox: GeoBox? = null

    private var map: NaverMap? = null
    private var ctx: ApplyCtx? = null
    private var palette = MarkerPalette.Light
    private var flags = mapFlags(net.hanggok.dgbus.store.MapLayers())
    private var rosterKey: RosterKey? = null
    private var lastVehicles: List<VehicleUi>? = null
    private var lastFollowed: String? = null

    private val busIcons = LruMap<BusMarkerSpec, CachedIcon>(300)
    private val stopIcons = HashMap<Pair<StopDotSpec, Boolean>, CachedIcon>()
    private val miscIcons = LruMap<Any, CachedIcon>(160)
    private val buses = LinkedHashMap<String, BusEntry>()
    private val routeStops = HashMap<String, StopEntry>()
    private val catalogDots = HashMap<String, StopEntry>()
    private val stars = HashMap<String, StopEntry>()
    private var pick: StopEntry? = null
    private val rings = HashMap<String, RingEntry>()
    private val paths = ArrayList<PathOverlay>()
    private var lastLines: Map<String, List<List<SLatLng>>>? = null
    private var lastLineKey: Triple<String?, Boolean, Boolean>? = null
    private var meMarker: Marker? = null
    private var meCircle: CircleOverlay? = null
    private var catalogIndex: Map<String, CatalogStopUi> = emptyMap()
    private var catalogIndexSource: List<CatalogStopUi>? = null
    private var candidatesKey: Pair<List<CatalogStopUi>, List<net.hanggok.dgbus.store.RouteStopUi>>? = null
    private var candidates: List<CatalogStopUi> = emptyList()
    private var lastStoppedMs = 0L
    private var clusterOn = false

    val hasPulse: Boolean get() = rings.values.any { it.pulse != null }
    val hasBuses: Boolean get() = buses.isNotEmpty()

    /** Real (replayed) position of a bus, not the possibly stale marker position. */
    fun vehiclePos(id: String): LatLng? {
        val e = buses[id] ?: return null
        return if (e.lat.isNaN() || e.lng.isNaN()) null else LatLng(e.lat, e.lng)
    }

    // ------------------------------------------------------------------ icons

    private fun cache(r: RenderedMarker) =
        CachedIcon(OverlayImage.fromBitmap(r.bitmap), r.bitmap.width, r.bitmap.height, r.anchorX, r.anchorY)

    private fun busIcon(spec: BusMarkerSpec): CachedIcon =
        busIcons.getOrPut(spec) { cache(MarkerRenderer.bus(spec, palette, density)) }

    private fun stopIcon(spec: StopDotSpec, dark: Boolean): CachedIcon =
        stopIcons.getOrPut(spec to dark) { cache(MarkerRenderer.stop(spec, palette, density)) }

    private fun misc(key: Any, make: () -> RenderedMarker): CachedIcon = miscIcons.getOrPut(key) { cache(make()) }

    // ------------------------------------------------------------------ apply

    fun sync(map: NaverMap, c: ApplyCtx) {
        this.map = map
        this.ctx = c
        val layer = c.layer
        palette = if (c.dark) MarkerPalette.Dark else MarkerPalette.Light
        flags = mapFlags(layer.layers, layer.showCatalog)

        val key = RosterKey(layer.routeOpen, layer.routeNo, layer.pill)
        if (key != rosterKey) {
            removeBuses(roster.clear())
            rosterKey = key
            lastVehicles = null
        }
        if (layer.vehicles !== lastVehicles || layer.followedId != lastFollowed) {
            lastVehicles = layer.vehicles
            lastFollowed = layer.followedId
            removeBuses(roster.ingest(layer.vehicles, c.nowMs, layer.routeOpen, layer.followedId))
        }
        syncBuses(map, c)
        syncLines(map, c)
        syncRouteStops(map, c)
        syncPick(map, c)
        syncCatalog(map, c)
        syncStars(map, c)
        syncMe(map, layer)
        recomputeCulling(map)
        recomputeClusters(map, c.viewW, c.viewH)
        updateStopped(force = true, nowMs = c.nowMs)
    }

    // ------------------------------------------------------------------ buses

    private fun removeBuses(ids: Collection<String>) {
        for (id in ids) {
            val e = buses.remove(id) ?: continue
            e.marker.map = null
            e.tail?.map = null
            e.badge?.map = null
        }
    }

    private fun syncBuses(map: NaverMap, c: ApplyCtx) {
        for (v in roster.vehicles()) {
            var e = buses[v.id]
            if (e == null) {
                val f = roster.engine.frame(v.id, c.nowMs, c.metersPerDp) ?: continue
                val marker = Marker().apply {
                    position = LatLng(f.lat, f.lng)
                    anchor = PointF(0.5f, 0.5f)
                    isFlat = false
                    isIconPerspectiveEnabled = false
                }
                e = BusEntry(v.id, marker)
                e.lat = f.lat
                e.lng = f.lng
                e.shownLat = f.lat
                e.shownLng = f.lng
                e.heading = f.headingDeg
                marker.setOnClickListener {
                    roster[e.id]?.let { callbacks.onVehicleTap(it) }
                    true
                }
                buses[v.id] = e
                styleBus(e, v, c)
                marker.map = map
            } else {
                styleBus(e, v, c)
            }
        }
    }

    private fun styleBus(e: BusEntry, v: VehicleUi, c: ApplyCtx) {
        val layer = c.layer
        val look = vehicleLook(v, c.nowMs, layer.followedId, layer.routeOpen, layer.activeDir)
        e.look = look
        val compact = c.zoom < LowZoomLevel && !look.highlighted && !layer.pill
        val spec = BusMarkerSpec(
            label = if (layer.pill) v.routeNo else v.markerLabel(),
            gyeongsan = isGyeongsanMarker(v.region),
            express = v.express,
            stopLevel = look.stopLevel,
            highlighted = look.highlighted,
            headingBucket = if (look.stopLevel) 0 else headingBucket(e.heading),
            showLabel = !compact,
            pill = layer.pill,
            dark = c.dark,
        )
        if (e.spec != spec) {
            val icon = busIcon(spec)
            e.marker.icon = icon.image
            e.marker.anchor = PointF(icon.ax, icon.ay)
            e.iconWidthPx = icon.width
            if (compact) {
                e.marker.width = (icon.width * 0.6f).roundToInt()
                e.marker.height = (icon.height * 0.6f).roundToInt()
                e.scaled = true
            } else if (e.scaled) {
                e.marker.width = Marker.SIZE_AUTO
                e.marker.height = Marker.SIZE_AUTO
                e.scaled = false
            }
            e.spec = spec
        }
        if (e.alpha != look.alpha) {
            e.marker.alpha = look.alpha
            e.alpha = look.alpha
        }
        val z = if (look.highlighted) 120 else 100
        if (e.z != z) {
            e.marker.zIndex = z
            e.z = z
        }
        applyVisibility(e)
    }

    private fun applyVisibility(e: BusEntry) {
        val vis = e.look.visible && !e.clusterHidden && !e.culled
        if (e.shownVisible != vis) {
            e.marker.isVisible = vis
            e.shownVisible = vis
        }
        if (!vis) {
            e.badge?.isVisible = false
        } else {
            e.badge?.isVisible = true
        }
    }

    /** Re-evaluates freshness, alpha and spec of every bus (called every second and on style-relevant changes). */
    fun restyle(nowMs: Long) {
        val c = ctx?.withNow(nowMs) ?: return
        this.ctx = c
        for (e in buses.values) {
            val v = roster[e.id] ?: continue
            styleBus(e, v, c)
        }
    }

    /**
     * Advances every bus by one display frame. Returns true while something moved, so the host can stop animating
     * when the map is at rest.
     */
    fun tick(nowMs: Long, metersPerDp: Double): Boolean {
        val map = map ?: return false
        val c = ctx ?: return false
        var changed = false
        val tails = tailsActive(flags, c.layer.routeOpen, c.zoom)
        val box = viewBox
        for (e in buses.values) {
            val f = roster.engine.frame(e.id, nowMs, metersPerDp) ?: continue
            if (f.lat != e.lat || f.lng != e.lng) {
                e.lat = f.lat
                e.lng = f.lng
                changed = true
            }
            e.heading = f.headingDeg
            val inBox = box == null || box.contains(e.lat, e.lng)
            if (inBox) {
                if (e.shownLat != e.lat || e.shownLng != e.lng) {
                    val p = LatLng(e.lat, e.lng)
                    e.marker.position = p
                    e.badge?.position = p
                    e.shownLat = e.lat
                    e.shownLng = e.lng
                }
                if (!e.look.stopLevel && nowMs - e.headingMs >= 200) {
                    val hb = headingBucket(e.heading)
                    if (hb != e.spec?.headingBucket) {
                        e.headingMs = nowMs
                        roster[e.id]?.let { styleBus(e, it, c) }
                        changed = true
                    }
                }
            }
            updateTail(map, e, f.trail, tails && inBox, nowMs)
        }
        if (pulseTick(nowMs)) changed = true
        return changed
    }

    private fun updateTail(map: NaverMap, e: BusEntry, trail: List<SLatLng>, enabled: Boolean, nowMs: Long) {
        val look = e.look
        val want = enabled && look.visible && look.live && !look.stopLevel && !look.otherDir &&
            !e.clusterHidden && !e.culled && trail.size >= 2
        val path = e.tail
        if (!want) {
            if (path?.map != null) path.map = null
            e.tailSig = 0
            return
        }
        val last = trail.last()
        val sig = trail.size * 31 + last.hashCode() + (if (look.highlighted) 7 else 0)
        if (path?.map != null && (sig == e.tailSig || nowMs - e.tailMs < 100)) return
        val overlay = path ?: PathOverlay().also {
            it.zIndex = 99
            it.outlineWidth = 0
            e.tail = it
        }
        runCatching {
            overlay.coords = trail.map { LatLng(it.lat, it.lng) }
            overlay.width = ((if (look.highlighted) 5f else 4f) * density).roundToInt()
            overlay.color = if (look.highlighted) (palette.accent and 0x00FFFFFF) or (0x8C shl 24) else (palette.sign and 0x00FFFFFF) or (0x47 shl 24)
            if (overlay.map == null) overlay.map = map
        }
        e.tailSig = sig
        e.tailMs = nowMs
    }

    // ------------------------------------------------------------------ clusters + culling

    fun recomputeCulling(map: NaverMap) {
        val layer = ctx?.layer ?: return
        if (layer.routeOpen) {
            for (e in buses.values) if (e.culled) { e.culled = false; applyVisibility(e) }
            return
        }
        val centre = map.cameraPosition.target
        val culled = applyPriority(roster.vehicles().toList(), centre.latitude, centre.longitude, setOfNotNull(layer.followedId))
        for (e in buses.values) {
            val now = e.id in culled
            if (e.culled != now) {
                e.culled = now
                applyVisibility(e)
            }
        }
    }

    fun recomputeClusters(map: NaverMap, viewW: Int, viewH: Int) {
        val layer = ctx?.layer ?: return
        val active = layer.pill && flags.clusters
        if (!active) {
            if (clusterOn) clearClusters()
            return
        }
        clusterOn = true
        val proj = map.projection
        val margin = 60.0
        val wDp = viewW / density.toDouble()
        val hDp = viewH / density.toDouble()
        val points = ArrayList<PillPoint>(buses.size)
        for (e in buses.values) {
            if (!e.look.visible || e.culled || e.lat.isNaN()) continue
            val p = runCatching { proj.toScreenLocation(LatLng(e.lat, e.lng)) }.getOrNull() ?: continue
            val x = p.x / density.toDouble()
            val y = p.y / density.toDouble()
            if (x < -margin || x > wDp + margin || y < -margin || y > hDp + margin) continue
            points += PillPoint(e.id, x, y, roster[e.id]?.distM?.toDouble(), pinned = e.look.highlighted)
        }
        val groups = clusterPlan(points, enabled = true)
        val hidden = HashSet<String>()
        for (g in groups) for (m in g.members) hidden += m.id
        val leaders = HashMap<String, List<String>>()
        for (g in groups) if (g.members.isNotEmpty()) leaders[g.leader.id] = g.members.map { it.id }
        for (e in buses.values) {
            val h = e.id in hidden
            if (e.clusterHidden != h) {
                e.clusterHidden = h
                applyVisibility(e)
            }
            val members = leaders[e.id]
            if (members == null) {
                if (e.badge != null) {
                    e.badge?.map = null
                    e.badge = null
                    e.badgeKey = null
                }
            } else {
                syncBadge(map, e, members, viewW)
            }
        }
    }

    private fun syncBadge(map: NaverMap, e: BusEntry, memberIds: List<String>, viewW: Int) {
        val members = (listOf(e.id) + memberIds).mapNotNull { roster[it] }
        e.badgeMembers = members
        val pillHalfPx = (e.iconWidthPx - 20f * density) / 2f
        val offsetDp = ceil(pillHalfPx / density).toInt() + 4
        val proj = map.projection
        val px = runCatching { proj.toScreenLocation(LatLng(e.lat, e.lng)) }.getOrNull()
        val left = px != null && badgeOnLeft(px.x, pillHalfPx, 52f * density, 4f * density, viewW)
        val count = memberIds.size
        val key = Triple(count, offsetDp, left)
        val badge = e.badge ?: Marker().also {
            it.anchor = PointF(0.5f, 0.5f)
            it.isFlat = false
            it.isIconPerspectiveEnabled = false
            it.zIndex = 130
            it.setOnClickListener {
                val at = runCatching { map.projection.toScreenLocation(LatLng(e.lat, e.lng)) }.getOrNull()
                callbacks.onCluster(popoverOrder(e.badgeMembers), at?.x ?: 0f, at?.y ?: 0f)
                true
            }
            e.badge = it
        }
        if (e.badgeKey != key) {
            val icon = misc(key) { MarkerRenderer.badge(count, offsetDp, left, density) }
            badge.icon = icon.image
            e.badgeKey = key
        }
        badge.position = LatLng(e.lat, e.lng)
        if (badge.map == null) badge.map = map
    }

    private fun clearClusters() {
        clusterOn = false
        for (e in buses.values) {
            e.badge?.map = null
            e.badge = null
            e.badgeKey = null
            if (e.clusterHidden) {
                e.clusterHidden = false
                applyVisibility(e)
            }
        }
    }

    // ------------------------------------------------------------------ lines

    private fun syncLines(map: NaverMap, c: ApplyCtx) {
        val layer = c.layer
        val key = Triple(layer.activeDir, c.dark, layer.lines.isEmpty())
        if (layer.lines == lastLines && key == lastLineKey) return
        lastLines = layer.lines
        lastLineKey = key
        val drawn = ArrayList<Pair<List<LatLng>, Boolean>>()
        for ((dir, parts) in layer.lines) {
            val active = layer.activeDir == null || dir == layer.activeDir
            for (part in parts) {
                if (part.size < 2) continue
                val smooth = smoothPath(part)
                drawn += smooth.map { LatLng(it.lat, it.lng) } to active
            }
        }
        while (paths.size > drawn.size) paths.removeAt(paths.size - 1).map = null
        drawn.forEachIndexed { i, (coords, active) ->
            val overlay = if (i < paths.size) paths[i] else PathOverlay().also { paths.add(it) }
            runCatching {
                overlay.coords = coords
                overlay.width = ((if (active) 5f else 4f) * density).roundToInt()
                overlay.outlineWidth = 0
                overlay.color = if (active) (palette.sign and 0x00FFFFFF) or 0xE6000000.toInt() else 0x739A9EA5
                overlay.zIndex = if (active) 2 else 1
                overlay.map = map
            }
        }
    }

    // ------------------------------------------------------------------ stops

    private fun newStopMarker(): Marker = Marker().apply {
        anchor = PointF(0.5f, 0.5f)
        isHideCollidedCaptions = true
        captionTextSize = 12f
        captionColor = MarkerColors.INK
        captionHaloColor = MarkerColors.WHITE
        setCaptionAligns(Align.Right)
        captionOffset = (6 * density).roundToInt()
        isForceShowIcon = true
    }

    private fun styleStop(e: StopEntry, spec: StopDotSpec, caption: String?, alpha: Float, z: Int, dark: Boolean) {
        if (e.spec != spec) {
            val icon = stopIcon(spec, dark)
            e.marker.icon = icon.image
            e.marker.anchor = PointF(icon.ax, icon.ay)
            e.spec = spec
        }
        if (e.caption != caption) {
            e.marker.captionText = caption.orEmpty()
            e.caption = caption
        }
        if (e.alpha != alpha) {
            e.marker.alpha = alpha
            e.alpha = alpha
        }
        if (e.z != z) {
            e.marker.zIndex = z
            e.z = z
        }
    }

    private fun stopEntry(pool: MutableMap<String, StopEntry>, key: String, bsId: String?, map: NaverMap): StopEntry =
        pool.getOrPut(key) {
            val marker = newStopMarker()
            val e = StopEntry(bsId.orEmpty(), marker)
            if (bsId != null) {
                marker.setOnClickListener {
                    callbacks.onStopTap(bsId)
                    true
                }
            }
            e
        }

    private fun attach(e: StopEntry, position: LatLng, map: NaverMap) {
        if (e.marker.position != position) e.marker.position = position
        if (e.marker.map == null) e.marker.map = map
    }

    private fun syncRouteStops(map: NaverMap, c: ApplyCtx) {
        val layer = c.layer
        val plans: List<StopMarkerPlan> = if (layer.routeStops.isEmpty()) emptyList() else
            planRouteStops(planRouteOf(layer), layer.activeDir ?: "0", c.zoom.toDouble(), layer.layers, layer.selectedBsId, layer.rideTargetBsId)
        val tier = MapStopTier.of(c.zoom.toDouble())
        val wanted = HashSet<String>()
        for (p in plans) {
            if (!p.visible) continue
            val key = if (p.bsId.isNotEmpty()) p.bsId else "i${p.index}"
            wanted += key
            val e = stopEntry(routeStops, key, p.bsId.takeIf { it.isNotEmpty() }, map)
            val spec = when {
                p.selected || p.rideTarget -> StopDots.Selected
                p.express -> StopDots.express(tier)
                else -> StopDots.route(tier, layer.routeOpen)
            }
            val alpha = if (p.dimmed && !p.selected) 0.4f else 1f
            styleStop(e, spec, if (p.showName) p.name else null, alpha, if (p.selected || p.rideTarget) 60 else 50, c.dark)
            attach(e, LatLng(p.lat, p.lng), map)
        }
        dropStops(routeStops, wanted)
    }

    /** The selected stop when it is not part of the route (stop screen, catalog pick). */
    private fun syncPick(map: NaverMap, c: ApplyCtx) {
        val layer = c.layer
        val id = layer.selectedBsId
        val onRoute = id != null && layer.routeStops.any { it.bsId == id }
        val stop = if (id == null || onRoute) null else catalogIndexOf(c.catalog)[id]
        if (stop == null) {
            pick?.marker?.map = null
            pick = null
            return
        }
        val e = pick?.takeIf { it.bsId == stop.bsId } ?: run {
            pick?.marker?.map = null
            StopEntry(stop.bsId, newStopMarker()).also { pick = it }
        }
        styleStop(e, StopDots.Selected, stop.name, 1f, 60, c.dark)
        attach(e, LatLng(stop.lat, stop.lng), map)
    }

    private fun catalogIndexOf(catalog: List<CatalogStopUi>): Map<String, CatalogStopUi> {
        if (catalogIndexSource !== catalog) {
            catalogIndexSource = catalog
            catalogIndex = catalog.associateBy { it.bsId }
        }
        return catalogIndex
    }

    private fun syncCatalog(map: NaverMap, c: ApplyCtx) {
        val layer = c.layer
        if (!catalogActive(flags, c.zoom) || c.catalog.isEmpty()) {
            dropStops(catalogDots, emptySet())
            return
        }
        val bounds = map.contentBounds
        if (!bounds.isValid) return
        val dLat = (bounds.northLatitude - bounds.southLatitude) * 0.15
        val dLng = (bounds.eastLongitude - bounds.westLongitude) * 0.15
        val dots = planCatalogDots(
            c.catalog,
            SLatLng(bounds.southLatitude - dLat, bounds.westLongitude - dLng),
            SLatLng(bounds.northLatitude + dLat, bounds.eastLongitude + dLng),
            c.zoom.toDouble(), layer.layers, catalogExclusions(layer),
        )
        val express = layer.routeOpen && expressPlan(planRouteOf(layer), c.zoom.toDouble(), layer.layers).active
        val alpha = when {
            express -> 0.2f
            layer.routeOpen -> 0.4f
            else -> 1f
        }
        val named = c.zoom >= labelZoomOf(flags.names) && !express
        val wanted = HashSet<String>(dots.size)
        for (d in dots) {
            wanted += d.bsId
            val e = stopEntry(catalogDots, d.bsId, d.bsId, map)
            styleStop(e, StopDots.Catalog, if (named) d.name else null, alpha, 40, c.dark)
            attach(e, LatLng(d.lat, d.lng), map)
        }
        dropStops(catalogDots, wanted)
    }

    private fun dropStops(pool: MutableMap<String, StopEntry>, keep: Set<String>) {
        val it = pool.entries.iterator()
        while (it.hasNext()) {
            val (k, e) = it.next()
            if (k !in keep) {
                e.marker.map = null
                it.remove()
            }
        }
    }

    private fun syncStars(map: NaverMap, c: ApplyCtx) {
        val wanted = HashSet<String>()
        for (s in c.layer.starStops) {
            wanted += s.bsId
            val e = stars.getOrPut(s.bsId) {
                val marker = Marker().apply {
                    anchor = PointF(0.5f, 0.5f)
                    zIndex = 45
                    isForceShowIcon = true
                    setOnClickListener {
                        callbacks.onStopTap(s.bsId)
                        true
                    }
                }
                val icon = misc("star" to c.dark) { MarkerRenderer.star(palette, density) }
                marker.icon = icon.image
                StopEntry(s.bsId, marker)
            }
            attach(e, LatLng(s.lat, s.lng), map)
        }
        dropStops(stars, wanted)
    }

    // ------------------------------------------------------------------ me

    private fun syncMe(map: NaverMap, layer: SceneLayer) {
        val me = layer.me
        if (me == null) {
            meMarker?.map = null
            meCircle?.map = null
            return
        }
        val marker = meMarker ?: Marker().also {
            val icon = misc("me") { MarkerRenderer.me(density) }
            it.icon = icon.image
            it.anchor = PointF(0.5f, 0.5f)
            it.zIndex = 200
            it.isFlat = false
            meMarker = it
        }
        val pos = LatLng(me.lat, me.lng)
        marker.position = pos
        if (marker.map != map) marker.map = map
        val acc = layer.meAccM
        if (acc == null || acc < 5.0) {
            meCircle?.map = null
            return
        }
        val circle = meCircle ?: CircleOverlay().also {
            it.color = 0x1F2D64C8
            it.outlineColor = 0x662D64C8
            it.outlineWidth = density.roundToInt().coerceAtLeast(1)
            it.zIndex = 1
            meCircle = it
        }
        circle.center = pos
        circle.radius = acc.coerceAtMost(1000.0)
        if (circle.map != map) circle.map = map
    }

    // ------------------------------------------------------------------ stopped rings

    /** Web `stopped.js`, re-evaluated every 2 s: ring (+ pulse) on the stop a standing live bus is at. */
    fun updateStopped(force: Boolean, nowMs: Long) {
        val c = ctx ?: return
        val map = map ?: return
        if (!force && nowMs - lastStoppedMs < STOPPED_MS) return
        lastStoppedMs = nowMs
        val stops: List<CatalogStopUi> = if (flags.stoppedRings) {
            val key = c.catalog to c.layer.routeStops
            if (candidatesKey?.first !== key.first || candidatesKey?.second !== key.second) {
                candidatesKey = key
                candidates = stoppedCandidates(c.catalog, c.layer.routeStops)
            }
            stoppedStops(roster.vehicles().toList(), candidates, nowMs)
        } else emptyList()
        val wanted = HashSet<String>(stops.size)
        for (s in stops) {
            wanted += s.bsId
            if (s.bsId in rings) continue
            val pos = LatLng(s.lat, s.lng)
            val ringIcon = misc("ring:${s.name}") { MarkerRenderer.stoppedRing(s.name, density) }
            val marker = Marker().apply {
                position = pos
                icon = ringIcon.image
                anchor = PointF(ringIcon.ax, ringIcon.ay)
                zIndex = 70
                isForceShowIcon = true
            }
            marker.map = map
            val pulse = if (reducedMotion) null else {
                val pulseIcon = misc("pulse") { MarkerRenderer.pulse(density) }
                Marker().apply {
                    position = pos
                    icon = pulseIcon.image
                    anchor = PointF(0.5f, 0.5f)
                    zIndex = 69
                    alpha = 0.8f
                    isForceShowIcon = true
                }.also { it.map = map }
            }
            rings[s.bsId] = RingEntry(s.bsId, marker, pulse)
        }
        val it = rings.entries.iterator()
        while (it.hasNext()) {
            val (k, r) = it.next()
            if (k !in wanted) {
                r.marker.map = null
                r.pulse?.map = null
                it.remove()
            }
        }
    }

    /** Pulse ring: scale .8 to 1.6 and opacity .8 to 0 over 2 s (web `stopped-pulse`). Static under reduced motion. */
    private fun pulseTick(nowMs: Long): Boolean {
        var any = false
        val base = (32f * density).roundToInt()
        val t = (nowMs % 2000L) / 2000f
        val size = (base * (0.8f + 0.8f * t)).roundToInt()
        for (r in rings.values) {
            val p = r.pulse ?: continue
            p.width = size
            p.height = size
            p.alpha = 0.8f * (1f - t)
            any = true
        }
        return any
    }

    // ------------------------------------------------------------------ teardown

    fun clear() {
        for (e in buses.values) {
            e.marker.map = null
            e.tail?.map = null
            e.badge?.map = null
        }
        buses.clear()
        roster.clear()
        for (pool in listOf(routeStops, catalogDots, stars)) {
            pool.values.forEach { it.marker.map = null }
            pool.clear()
        }
        pick?.marker?.map = null
        pick = null
        rings.values.forEach { it.marker.map = null; it.pulse?.map = null }
        rings.clear()
        paths.forEach { it.map = null }
        paths.clear()
        lastLines = null
        lastLineKey = null
        meMarker?.map = null
        meMarker = null
        meCircle?.map = null
        meCircle = null
        busIcons.clear()
        stopIcons.clear()
        miscIcons.clear()
        rosterKey = null
        lastVehicles = null
        clusterOn = false
        map = null
        ctx = null
    }

    private companion object {
        const val LowZoomLevel = 13
    }
}

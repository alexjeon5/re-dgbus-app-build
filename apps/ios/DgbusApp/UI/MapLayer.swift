import SwiftUI
import UIKit
import CoreLocation
#if canImport(NMapsMap)
import NMapsMap
#endif
#if canImport(NMapsGeometry)
import NMapsGeometry
#endif

private struct MapCoord: Equatable {
    let lat: Double
    let lng: Double
}

/// Map behind the panels. Naver map when the NMapsMap package is linked, flat placeholder otherwise.
struct MapLayer: View {
    @ObservedObject var home: Store<HomeUiState>
    @ObservedObject var model: MapSceneModel
    @ObservedObject var location: LocationModel
    @ObservedObject var layers: Store<MapLayersUi>
    @ObservedObject var catalog: Store<[CatalogStopPos]>
    var focus: MapFocus? = nil
    @Environment(\.colorScheme) private var scheme

    private var locationCoord: MapCoord? {
        location.coordinate.map { MapCoord(lat: $0.latitude, lng: $0.longitude) }
    }

    /// What to draw: the open route, else the open stop alone, else the buses around the map.
    private var buses: [MapBus] {
        if let r = model.route { return r.buses }
        if model.stop != nil { return [] }
        return SceneBuilder.buses(home.state.vehicles, followed: nil)
    }

    var body: some View {
        Group {
            #if canImport(NMapsMap)
            NaverMapView(buses: buses,
                         busStyle: model.route == nil ? .pill : .disc,
                         route: model.route,
                         place: model.stop,
                         nearStops: catalog.state.isEmpty && model.route == nil && model.stop == nil ? home.state.nearbyStops : [],
                         catalog: layers.state[.stops] ? catalog.state : [],
                         namesLayer: layers.state[.names],
                         me: location.coordinate,
                         insets: model.insets,
                         dark: scheme == .dark,
                         focus: focus,
                         fit: model.fit,
                         followedId: model.followedId,
                         followPaused: model.followDragged,
                         onMoved: { lat, lng, r in home.send(.mapMoved(lat: lat, lng: lng, radius: r)) },
                         onBusTap: model.onBusTap,
                         onStopTap: model.onStopTap,
                         onUserDrag: { model.followDragged = true })
            #else
            Tokens.bg2
            #endif
        }
        .onAppear { location.request() }
        .onDisappear { location.stop() }
        .onChange(of: locationCoord) { _, next in
            if let next { home.send(.location(lat: next.lat, lng: next.lng)) }
        }
    }
}

final class LocationModel: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published var coordinate: CLLocationCoordinate2D?
    @Published var denied = false
    private let manager = CLLocationManager()
    private var wantsUpdates = false

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    deinit {
        manager.stopUpdatingLocation()
    }

    func request() {
        wantsUpdates = true
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            manager.startUpdatingLocation()
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        default:
            denied = true
        }
    }

    func stop() {
        wantsUpdates = false
        manager.stopUpdatingLocation()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            denied = false
            if wantsUpdates {
                manager.startUpdatingLocation()
            }
        case .denied, .restricted:
            denied = true
            manager.stopUpdatingLocation()
        default:
            manager.stopUpdatingLocation()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        coordinate = locations.last?.coordinate
    }
}

#if canImport(NMapsMap)
struct NaverMapView: UIViewRepresentable {
    let buses: [MapBus]
    let busStyle: MapBusStyle
    let route: RouteScene?
    let place: MapPlace?
    let nearStops: [StopSummary]
    let catalog: [CatalogStopPos]
    let namesLayer: Bool
    let me: CLLocationCoordinate2D?
    let insets: ViewInsets
    let dark: Bool
    let focus: MapFocus?
    let fit: MapFit?
    let followedId: String?
    let followPaused: Bool
    let onMoved: @MainActor (Double, Double, Double) -> Void
    let onBusTap: (MapBus) -> Void
    let onStopTap: (String) -> Void
    let onUserDrag: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> NMFMapView {
        let map = NMFMapView()
        // Tiles stay the bright basic map in dark mode too (markers are theme-independent, like the web).
        map.mapType = .basic
        map.overrideUserInterfaceStyle = .light
        map.touchDelegate = context.coordinator
        map.addCameraDelegate(delegate: context.coordinator)
        map.locationOverlay.hidden = true
        map.moveCamera(NMFCameraUpdate(scrollTo: NMGLatLng(lat: MapMath.defaultLat, lng: MapMath.defaultLng),
                                       zoomTo: MapMath.defaultZoom))
        context.coordinator.map = map
        return map
    }

    func updateUIView(_ map: NMFMapView, context: Context) {
        let c = context.coordinator
        c.onMoved = onMoved
        c.onBusTap = onBusTap
        c.onStopTap = onStopTap
        c.onUserDrag = onUserDrag
        c.followedId = followedId
        c.followPaused = followPaused

        if c.insets != insets {
            c.insets = insets
            map.contentInset = UIEdgeInsets(top: insets.top, left: insets.left, bottom: insets.bottom, right: insets.right)
            c.reportSoon()
        }
        if let focus, c.lastFocusId != focus.id {
            c.lastFocusId = focus.id
            c.centered = true
            let z = focus.zoom ?? max(map.cameraPosition.zoom, 15)
            map.moveCamera(NMFCameraUpdate(scrollTo: NMGLatLng(lat: focus.lat, lng: focus.lng), zoomTo: z))
        } else if let me, !c.centered {
            c.centered = true
            map.moveCamera(NMFCameraUpdate(scrollTo: NMGLatLng(lat: me.latitude, lng: me.longitude), zoomTo: 15))
        }
        if let fit, c.lastFitId != fit.id {
            c.lastFitId = fit.id
            c.centered = true
            let bounds = NMGLatLngBounds(southWest: NMGLatLng(lat: fit.south, lng: fit.west),
                                         northEast: NMGLatLng(lat: fit.north, lng: fit.east))
            map.moveCamera(NMFCameraUpdate(fit: bounds, padding: 40))
        }
        c.scene = Coordinator.Scene(buses: buses, busStyle: busStyle, route: route, place: place,
                                    nearStops: nearStops, catalog: catalog, namesLayer: namesLayer, me: me.map { MapPoint(lat: $0.latitude, lng: $0.longitude) },
                                    dark: dark)
        c.render()
    }

    final class Coordinator: NSObject, NMFMapViewCameraDelegate, NMFMapViewTouchDelegate {
        struct Scene {
            var buses: [MapBus] = []
            var busStyle: MapBusStyle = .pill
            var route: RouteScene?
            var place: MapPlace?
            var nearStops: [StopSummary] = []
            var catalog: [CatalogStopPos] = []
            var namesLayer = false
            var me: MapPoint?
            var dark = false
        }

        weak var map: NMFMapView?
        var onMoved: @MainActor (Double, Double, Double) -> Void = { _, _, _ in }
        var onBusTap: (MapBus) -> Void = { _ in }
        var onStopTap: (String) -> Void = { _ in }
        var onUserDrag: () -> Void = {}
        var followedId: String?
        var followPaused = false
        var insets = ViewInsets.zero
        var centered = false
        var lastFocusId: UUID?
        var lastFitId: UUID?
        var scene = Scene()

        private struct Slot {
            let marker: NMFMarker
            var key: String
            var lat: Double
            var lng: Double
        }
        private var slots: [String: Slot] = [:]
        private var polylines: [NMFPolylineOverlay] = []
        private var lineKey = ""
        private var zoom = MapMath.defaultZoom
        private var lastFollowPos: MapPoint?
        private var reportWork: DispatchWorkItem?

        // MARK: camera

        func mapViewCameraIdle(_ mapView: NMFMapView) {
            zoom = mapView.cameraPosition.zoom
            render()
            report()
        }

        func mapView(_ mapView: NMFMapView, cameraWillChangeByReason reason: Int, animated: Bool) {
            if reason == NMFMapChangedByGesture, followedId != nil { onUserDrag() }
        }

        func reportSoon() {
            reportWork?.cancel()
            let w = DispatchWorkItem { [weak self] in self?.report() }
            reportWork = w
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.15, execute: w)
        }

        /// Visible area = the map view minus the panels; radius is the half diagonal of that rect (web `visibleArea`).
        private func report() {
            guard let map else { return }
            let b = map.bounds.size
            guard b.width > 0, b.height > 0 else { return }
            let r = MapMath.visibleRect(viewW: Double(b.width), viewH: Double(b.height), insets: insets)
            let centre = map.projection.latlng(from: CGPoint(x: r.x + r.w / 2, y: r.y + r.h / 2))
            let ne = map.projection.latlng(from: CGPoint(x: r.x + r.w, y: r.y))
            let radius = MapMath.distanceM(centre.lat, centre.lng, ne.lat, ne.lng)
            MainActor.assumeIsolated { onMoved(centre.lat, centre.lng, radius) }
        }

        // MARK: drawing

        func render() {
            guard let map else { return }
            var live = Set<String>()
            let dark = scene.dark
            let small = StopTier.at(zoom: zoom) == .lo

            func put(_ id: String, lat: Double, lng: Double, z: Int, alpha: CGFloat = 1, key: String,
                     image: () -> (UIImage, CGPoint), tap: (() -> Void)? = nil) {
                live.insert(id)
                if var s = slots[id] {
                    if s.lat != lat || s.lng != lng { s.marker.position = NMGLatLng(lat: lat, lng: lng); s.lat = lat; s.lng = lng }
                    if s.key != key {
                        let (img, anchor) = image()
                        s.marker.iconImage = NMFOverlayImage(image: img)
                        s.marker.anchor = anchor
                        s.key = key
                    }
                    s.marker.alpha = alpha
                    slots[id] = s
                    return
                }
                let m = NMFMarker()
                let (img, anchor) = image()
                m.iconImage = NMFOverlayImage(image: img)
                m.anchor = anchor
                m.position = NMGLatLng(lat: lat, lng: lng)
                m.zIndex = z
                m.alpha = alpha
                if let tap { m.touchHandler = { _ in tap(); return true } }
                m.mapView = map
                slots[id] = Slot(marker: m, key: key, lat: lat, lng: lng)
            }

            // route lines (under everything)
            drawLines(map)

            // route stops by zoom tier, catalog-style dots otherwise
            if let r = scene.route {
                let plans = planRouteStops(r.stops, activeDir: r.activeDir, zoom: zoom, selectedBsId: scene.place?.bsId)
                for p in plans {
                    let kind: StopDotSpec.Kind = p.selected ? .selected : .route(p.tier)
                    let spec = StopDotSpec(kind: kind, routeOpen: true, name: p.showName ? p.name : nil, dark: dark)
                    put("r-" + p.id, lat: p.lat, lng: p.lng, z: p.selected ? 60 : 50, alpha: p.dimmed ? 0.4 : 1,
                        key: "\(spec)", image: { let m = StopDotImage.make(spec); return (m.image, m.anchor) },
                        tap: p.bsId.map { id in { [weak self] in self?.onStopTap(id) } })
                }
            } else if let pl = scene.place {
                let spec = StopDotSpec(kind: .selected, name: pl.name, dark: dark)
                put("p-" + pl.bsId, lat: pl.lat, lng: pl.lng, z: 60, key: "\(spec)",
                    image: { let m = StopDotImage.make(spec); return (m.image, m.anchor) })
            }
            // catalog dots: every stop that is not on the open route (web `.cat-dot`), z >= 15, at most 700 in view
            if !scene.catalog.isEmpty && zoom >= MapMath.catalogMinZoom {
                let labelZoom = scene.namesLayer ? 15.0 : MapMath.stopLabelZoom
                let skip = Set((scene.route?.stops ?? []).compactMap { $0.bsId } + [scene.place?.bsId].compactMap { $0 })
                for c in visibleCatalog(map, skip: skip) {
                    let spec = StopDotSpec(kind: .catalog, name: zoom >= labelZoom ? c.name : nil, dark: dark)
                    put("c-" + c.id, lat: c.lat, lng: c.lng, z: 40, alpha: scene.route == nil ? 1 : 0.4, key: "\(spec)",
                        image: { let m = StopDotImage.make(spec); return (m.image, m.anchor) },
                        tap: { [weak self] in self?.onStopTap(c.id) })
                }
            } else if scene.route == nil {
                for s in scene.nearStops {
                    guard let lat = s.lat, let lng = s.lng, s.id != scene.place?.bsId else { continue }
                    let spec = StopDotSpec(kind: .catalog, name: zoom >= MapMath.stopLabelZoom ? s.name : nil, dark: dark)
                    put("c-" + s.id, lat: lat, lng: lng, z: 40, key: "\(spec)",
                        image: { let m = StopDotImage.make(spec); return (m.image, m.anchor) },
                        tap: { [weak self] in self?.onStopTap(s.id) })
                }
            }

            // buses
            for b in scene.buses {
                let followed = b.highlighted
                var spec = BusMarkerSpec()
                spec.style = scene.busStyle == .pill ? .pill : .disc
                spec.label = spec.style == .pill ? b.routeNo : b.label
                spec.heading = BusMarkerSpec.quantised(b.heading)
                spec.gs = b.region == .gyeongsan
                spec.express = b.express
                spec.stopLevel = b.stopLevel
                spec.highlighted = followed
                spec.small = small && !followed && spec.style == .disc
                spec.dark = dark
                let alpha: CGFloat = b.dimmed ? 0.35 : (b.stale && !followed ? 0.45 : 1)
                put("b-" + b.id, lat: b.lat, lng: b.lng, z: followed ? 110 : 100, alpha: alpha, key: "\(spec)",
                    image: { let m = BusMarkerImage.make(spec); return (m.image, m.anchor) },
                    tap: { [weak self] in self?.onBusTap(b) })
            }

            // me dot
            if let me = scene.me {
                put("me", lat: me.lat, lng: me.lng, z: 200, key: "me",
                    image: { (MeDotImage.image, CGPoint(x: 0.5, y: 0.5)) })
            }

            for (id, s) in slots where !live.contains(id) { s.marker.mapView = nil; slots[id] = nil }
            followCamera(map)
        }

        /// Catalog stops inside the visible rect (not under a panel), at most 700, nearest to its centre first.
        private func visibleCatalog(_ map: NMFMapView, skip: Set<String>) -> [CatalogStopPos] {
            let b = map.bounds.size
            guard b.width > 0 else { return [] }
            let r = MapMath.visibleRect(viewW: Double(b.width), viewH: Double(b.height), insets: insets)
            let sw = map.projection.latlng(from: CGPoint(x: r.x, y: r.y + r.h))
            let ne = map.projection.latlng(from: CGPoint(x: r.x + r.w, y: r.y))
            let cLat = (sw.lat + ne.lat) / 2, cLng = (sw.lng + ne.lng) / 2
            var inView = scene.catalog.filter {
                $0.lat >= sw.lat && $0.lat <= ne.lat && $0.lng >= sw.lng && $0.lng <= ne.lng && !skip.contains($0.id)
            }
            if inView.count > MapMath.catalogMaxMarkers {
                inView.sort { abs($0.lat - cLat) + abs($0.lng - cLng) < abs($1.lat - cLat) + abs($1.lng - cLng) }
                inView = Array(inView.prefix(MapMath.catalogMaxMarkers))
            }
            return inView
        }

        private func drawLines(_ map: NMFMapView) {
            let lines = scene.route?.lines ?? []
            let key = (scene.route?.routeId ?? "") + "|" + (scene.route?.activeDir ?? "-") + "|"
                + lines.map { "\($0.points.count)\($0.active)" }.joined(separator: ",")
            if key == lineKey { return }
            lineKey = key
            polylines.forEach { $0.mapView = nil }
            polylines = []
            // inactive direction first so the open direction draws on top
            for l in lines.sorted(by: { !$0.active && $1.active }) {
                guard l.points.count >= 2,
                      let pl = NMFPolylineOverlay(l.points.map { NMGLatLng(lat: $0.lat, lng: $0.lng) }) else { continue }
                if l.active {
                    pl.color = MarkerPalette.sign(dark: scene.dark).withAlphaComponent(0.9)
                    pl.width = 5
                    pl.zIndex = 2
                } else {
                    pl.color = MarkerPalette.hex(0x9a9ea5, 0.45)
                    pl.width = 4
                    pl.zIndex = 1
                }
                pl.mapView = map
                polylines.append(pl)
            }
        }

        /// Follow camera: pan to the followed bus when it moved (web: every 700 ms, linear 650 ms).
        private func followCamera(_ map: NMFMapView) {
            guard !followPaused, let id = followedId, let b = scene.buses.first(where: { $0.id == id }) else {
                lastFollowPos = nil
                return
            }
            let p = MapPoint(lat: b.lat, lng: b.lng)
            if p == lastFollowPos { return }
            lastFollowPos = p
            let u = NMFCameraUpdate(scrollTo: NMGLatLng(lat: b.lat, lng: b.lng))
            u.animation = .linear
            u.animationDuration = 0.65
            map.moveCamera(u)
        }
    }
}
#endif

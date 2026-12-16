import SwiftUI
import UIKit
import CoreLocation
import QuartzCore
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

#if canImport(NMapsMap)
/// Bridges `NMFAuthManagerDelegate` callbacks to SwiftUI so map auth failures surface in-map (MP20).
@MainActor
final class NaverAuthObserver: NSObject, ObservableObject, NMFAuthManagerDelegate {
    @Published var errorMessage: String?

    override init() {
        super.init()
        NMFAuthManager.shared().delegate = self
        if let key = Bundle.main.object(forInfoDictionaryKey: "NMFNcpKeyId") as? String,
           key.trimmingCharacters(in: .whitespaces).isEmpty {
            errorMessage = "NAVER_MAP_KEY_ID 가 설정되지 않았어요 (빌드 설정 확인)"
        }
    }

    func reattach() {
        NMFAuthManager.shared().delegate = self
    }

    nonisolated func authorized(_ state: NMFAuthState, error: Error?) {
        let detail = error?.localizedDescription
        Task { @MainActor [weak self] in
            guard let self else { return }
            switch state {
            case .authorized:
                self.errorMessage = nil
            case .unauthorized:
                if let detail, !detail.isEmpty {
                    self.errorMessage = "네이버 지도 인증 실패: NCP 콘솔의 iOS 번들 ID 등록과 키를 확인하세요 (\(detail))"
                } else {
                    self.errorMessage = "네이버 지도 인증 실패: NCP 콘솔의 iOS 번들 ID 등록과 키를 확인하세요"
                }
            default:
                break
            }
        }
    }
}
#endif

/// Map behind the panels. Naver map when the NMapsMap package is linked, flat placeholder otherwise.
struct MapLayer: View {
    @EnvironmentObject private var env: AppEnvironment
    @ObservedObject var home: Store<HomeUiState>
    @ObservedObject var model: MapSceneModel
    @ObservedObject var location: LocationModel
    @ObservedObject var layers: Store<MapLayersUi>
    @ObservedObject var catalog: Store<[CatalogStopPos]>
    var focus: MapFocus? = nil
    @Environment(\.colorScheme) private var scheme
    @Environment(\.scenePhase) private var scenePhase
    @State private var mapReloadId = UUID()
    #if canImport(NMapsMap)
    @StateObject private var authObserver = NaverAuthObserver()
    #endif

    private var locationCoord: MapCoord? {
        location.coordinate.map { MapCoord(lat: $0.latitude, lng: $0.longitude) }
    }

    /// Home "follow my location": setting on, no route or stop open, not paused by a drag.
    private var trackingMe: Bool {
        layers.state[.followMe] && model.route == nil && model.stop == nil && !model.meTrackPaused
    }

    /// What to draw: the open route, else the open stop alone, else the buses around the map.
    private var buses: [MapBus] {
        if let r = model.route { return r.buses }
        if model.stop != nil { return [] }
        return SceneBuilder.buses(home.state.vehicles, followed: nil, selected: model.selAroundId)
    }

    /// Active motion replay provider: route motion when a route is open, else home motion.
    @MainActor
    private var activeMotion: MotionProviding? {
        if let m = model.motion { return m }
        if let r = model.route, !r.routeId.isEmpty { return env.backend.motionRoute(routeId: r.routeId) }
        return env.backend.motionHome()
    }

    var body: some View {
        ZStack {
            #if canImport(NMapsMap)
            NaverMapView(buses: buses,
                         busStyle: model.route == nil ? .pill : .disc,
                         route: model.route,
                         place: model.stop,
                         nearStops: catalog.state.isEmpty && model.route == nil && model.stop == nil ? home.state.nearbyStops : [],
                         catalog: layers.state[.stops] ? catalog.state : [],
                         layers: layers.state,
                         me: location.coordinate,
                         insets: model.insets,
                         dark: scheme == .dark,
                         focus: focus,
                         fit: model.fit,
                         followedId: model.followedId,
                         followPaused: model.followDragged,
                         followKeepZoom: model.followKeepZoomId != nil && model.followKeepZoomId == model.followedId,
                         kick: model.kick,
                         trackMe: trackingMe,
                         rideTargetBsId: model.rideTargetBsId,
                         nearPinBsId: model.nearPinBsId,
                         hoverBsId: model.hoverBsId,
                         motion: activeMotion,
                         appActive: scenePhase == .active,
                         onMoved: { lat, lng, r in home.send(.mapMoved(lat: lat, lng: lng, radius: r)) },
                         onBusTap: model.onBusTap,
                         onStopTap: model.onStopTap,
                         onClusterTap: model.onClusterTap,
                         onUserDrag: { model.userDragged(trackingMe: trackingMe) },
                         onUserPan: { model.userPanned = true },
                         onKickDone: { model.clearKeepZoomFollow() })
                .id(mapReloadId)
            if let errorMessage = authObserver.errorMessage {
                mapFailureBanner(message: errorMessage)
            }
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

    #if canImport(NMapsMap)
    private func mapFailureBanner(message: String) -> some View {
        VStack(spacing: 12) {
            Text(message)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Tokens.fg)
                .multilineTextAlignment(.center)
            Button {
                authObserver.errorMessage = nil
                authObserver.reattach()
                mapReloadId = UUID()
            } label: {
                Text("다시 시도")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Tokens.onAccent)
                    .padding(.horizontal, 18)
                    .frame(minHeight: Tokens.touch)
                    .background(Tokens.accent, in: Capsule())
            }
            .buttonStyle(.pressable)
            .accessibilityLabel("지도 다시 불러오기")
        }
        .padding(16)
        .frame(maxWidth: 320)
        .contentPanel(cornerRadius: Tokens.radiusBlock)
        .padding(.horizontal, 20)
    }
    #endif
}

final class LocationModel: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published var coordinate: CLLocationCoordinate2D?
    @Published var denied = false
    @Published var locating = false
    @Published var errorMessage: String?
    /// Latest fix with accuracy and time (route screen `meMoved`, ride `rideFix`).
    @Published var fix: RouteLocationFix?
    private let manager = CLLocationManager()
    private var wantsUpdates = false
    /// Screens that only listen (route screen): they start updates when already allowed, never prompt.
    private var observers = 0
    /// Ride phases keep updates running while the app is in the background.
    private var rideBackground = false

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    deinit {
        manager.stopUpdatingLocation()
    }

    private var authorized: Bool {
        manager.authorizationStatus == .authorizedWhenInUse || manager.authorizationStatus == .authorizedAlways
    }

    private var needsUpdates: Bool { wantsUpdates || observers > 0 || rideBackground }

    func request() {
        wantsUpdates = true
        errorMessage = nil
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            locating = coordinate == nil
            manager.startUpdatingLocation()
        case .notDetermined:
            locating = true
            manager.requestWhenInUseAuthorization()
        default:
            locating = false
            denied = true
        }
    }

    func stop() {
        wantsUpdates = false
        locating = false
        if !needsUpdates { manager.stopUpdatingLocation() }
    }

    /// Listen for fixes without prompting (balanced with `endObserving`).
    func beginObserving() {
        observers += 1
        if authorized { manager.startUpdatingLocation() }
    }

    func endObserving() {
        observers = max(0, observers - 1)
        if !needsUpdates { manager.stopUpdatingLocation() }
    }

    /// Keep location updates alive in the background only while a ride is in the pick / riding phase.
    func setRideBackground(_ on: Bool) {
        guard rideBackground != on else { return }
        rideBackground = on
        manager.pausesLocationUpdatesAutomatically = !on
        manager.allowsBackgroundLocationUpdates = on
        manager.showsBackgroundLocationIndicator = on
        if on {
            if authorized { manager.startUpdatingLocation() }
        } else if !needsUpdates {
            manager.stopUpdatingLocation()
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            denied = false
            if needsUpdates {
                locating = wantsUpdates && coordinate == nil
                manager.startUpdatingLocation()
            }
        case .denied, .restricted:
            denied = true
            locating = false
            manager.stopUpdatingLocation()
        default:
            locating = false
            manager.stopUpdatingLocation()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last else { return }
        coordinate = loc.coordinate
        fix = RouteLocationFix(
            lat: loc.coordinate.latitude,
            lng: loc.coordinate.longitude,
            accuracy: loc.horizontalAccuracy >= 0 ? loc.horizontalAccuracy : nil,
            timestamp: loc.timestamp.timeIntervalSince1970
        )
        locating = false
        errorMessage = nil
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        if let clError = error as? CLError, clError.code == .denied {
            denied = true
            locating = false
            manager.stopUpdatingLocation()
            return
        }
        if coordinate == nil {
            locating = false
            errorMessage = "현재 위치를 확인할 수 없어요"
        }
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
    let layers: MapLayersUi
    let me: CLLocationCoordinate2D?
    let insets: ViewInsets
    let dark: Bool
    let focus: MapFocus?
    let fit: MapFit?
    let followedId: String?
    let followPaused: Bool
    let followKeepZoom: Bool
    let kick: FollowKick?
    let trackMe: Bool
    let rideTargetBsId: String?
    let nearPinBsId: String?
    let hoverBsId: String?
    let motion: MotionProviding?
    let appActive: Bool
    let onMoved: @MainActor (Double, Double, Double) -> Void
    let onBusTap: (MapBus) -> Void
    let onStopTap: (String) -> Void
    let onClusterTap: ([MapBus]) -> Void
    let onUserDrag: () -> Void
    let onUserPan: () -> Void
    let onKickDone: () -> Void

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
        let tracker = TouchTracker()
        tracker.onChange = { [weak coordinator = context.coordinator] down in coordinator?.fingerChanged(down) }
        map.addGestureRecognizer(tracker)
        context.coordinator.startDisplayLink()
        return map
    }

    static func dismantleUIView(_ uiView: NMFMapView, coordinator: Coordinator) {
        coordinator.stopDisplayLink()
    }

    func updateUIView(_ map: NMFMapView, context: Context) {
        let c = context.coordinator
        c.onMoved = onMoved
        c.onBusTap = onBusTap
        c.onStopTap = onStopTap
        c.onClusterTap = onClusterTap
        c.onUserDrag = onUserDrag
        c.onUserPan = onUserPan
        c.onKickDone = onKickDone
        c.trackMe = trackMe
        c.followedId = followedId
        c.followPaused = followPaused
        c.motion = motion
        c.appActive = appActive

        let b = map.bounds.size
        let eff = b.width > 0 && b.height > 0
            ? insets.effective(viewW: Double(b.width), viewH: Double(b.height))
            : insets
        // Rotation, keyboard or sheet snap: the visible area changed (web `onViewportResize`).
        var viewportChanged = b != c.lastBoundsSize
        c.lastBoundsSize = b
        if c.insets != insets || c.appliedInsets != eff {
            viewportChanged = true
            c.insets = insets
            c.appliedInsets = eff
            map.contentInset = UIEdgeInsets(top: eff.top, left: eff.left, bottom: eff.bottom, right: eff.right)
            c.reportSoon()
        }
        if route == nil { c.refit = nil }
        if let focus, c.lastFocusId != focus.id {
            c.lastFocusId = focus.id
            let z = MapCamera.focusZoom(current: map.cameraPosition.zoom, minZoom: focus.zoom, keepZoom: focus.keepZoom)
            map.moveCamera(NMFCameraUpdate(scrollTo: NMGLatLng(lat: focus.lat, lng: focus.lng), zoomTo: z))
        }
        if let fit, c.lastFitId != fit.id {
            c.lastFitId = fit.id
            let bounds = NMGLatLngBounds(southWest: NMGLatLng(lat: fit.south, lng: fit.west),
                                         northEast: NMGLatLng(lat: fit.north, lng: fit.east))
            Self.applyFit(map, bounds: bounds, insets: eff)
            // Web `S.refit`: for 1.5 s a size or inset change re-fits the same bounds; a drag clears it.
            c.refit = Coordinator.Refit(bounds: bounds, until: Date().addingTimeInterval(1.5))
            viewportChanged = false
            // The fit may land after the follow started: centre on the bus again (zoom as the follow asked).
            if followedId != nil { c.armKick(keepZoom: c.lastKickKeepZoom) }
        }
        if viewportChanged { c.scheduleRefit() }
        c.syncFollow(followedId: followedId, paused: followPaused, keepZoom: followKeepZoom, kick: kick)
        c.followMeFix(map, me: me)
        c.scene = Coordinator.Scene(buses: buses, busStyle: busStyle, route: route, place: place,
                                    nearStops: nearStops, catalog: catalog, layers: layers,
                                    me: me.map { MapPoint(lat: $0.latitude, lng: $0.longitude) },
                                    dark: dark, rideTargetBsId: rideTargetBsId,
                                    nearPinBsId: nearPinBsId, hoverBsId: hoverBsId)
        c.render()
        c.syncDisplayLinkState()
    }

    private static func applyFit(_ map: NMFMapView, bounds: NMGLatLngBounds, insets: ViewInsets) {
        map.moveCamera(NMFCameraUpdate(fit: bounds, padding: 40))
        extraZoomStep(map, bounds: bounds, insets: insets)
    }

    /// Web `fitArea`: `fit` can stop one zoom level short when the inset is lopsided (bottom sheet).
    /// If the bounds still fit the free area after zooming in one step (pixel size doubles), do that.
    private static func extraZoomStep(_ map: NMFMapView, bounds: NMGLatLngBounds, insets: ViewInsets) {
        let size = map.bounds.size
        let pad: Double = 40
        let w = Double(size.width) - insets.left - insets.right - pad * 2
        let h = Double(size.height) - insets.top - insets.bottom - pad * 2
        guard w > 0, h > 0 else { return }
        let projection = map.projection
        let sw = projection.point(from: bounds.southWest)
        let ne = projection.point(from: bounds.northEast)
        guard abs(Double(ne.x - sw.x)) * 2 <= w, abs(Double(ne.y - sw.y)) * 2 <= h else { return }
        let center = NMGLatLng(lat: (bounds.southWest.lat + bounds.northEast.lat) / 2,
                               lng: (bounds.southWest.lng + bounds.northEast.lng) / 2)
        map.moveCamera(NMFCameraUpdate(scrollTo: center, zoomTo: map.cameraPosition.zoom + 1))
    }

    final class Coordinator: NSObject, NMFMapViewCameraDelegate, NMFMapViewTouchDelegate {
        struct Scene {
            var buses: [MapBus] = []
            var busStyle: MapBusStyle = .pill
            var route: RouteScene?
            var place: MapPlace?
            var nearStops: [StopSummary] = []
            var catalog: [CatalogStopPos] = []
            var layers = MapLayersUi()
            var me: MapPoint?
            var dark = false
            var rideTargetBsId: String?
            var nearPinBsId: String?
            var hoverBsId: String?
        }

        private final class DisplayLinkProxy: NSObject {
            weak var target: Coordinator?
            init(_ target: Coordinator) { self.target = target }
            @objc func tick(_ link: CADisplayLink) { target?.tick() }
        }

        weak var map: NMFMapView?
        var motion: MotionProviding?
        var appActive = true
        var onMoved: @MainActor (Double, Double, Double) -> Void = { _, _, _ in }
        var onBusTap: (MapBus) -> Void = { _ in }
        var onStopTap: (String) -> Void = { _ in }
        var onClusterTap: ([MapBus]) -> Void = { _ in }
        var onUserDrag: () -> Void = {}
        var onUserPan: () -> Void = {}
        var onKickDone: () -> Void = {}
        var followedId: String?
        var followPaused = false
        var trackMe = false
        /// A finger is on the map (web `S.mapTouched`).
        private(set) var touching = false
        private var followSynced = false
        private var lastFollowedId: String?
        private var lastFollowPaused = false
        private var lastKickId: UUID?
        private var lastMe: MapPoint?
        private struct PendingKick { var keepZoom: Bool; var until: Date }
        private var pendingKick: PendingKick?
        private(set) var lastKickKeepZoom = false
        /// Our own camera animation is running until this time (cancelled when a finger lands).
        private var animatingUntil = Date.distantPast
        private var gestureStartTarget: NMGLatLng?
        private var gestureStartPoint: CGPoint?
        private var gestureStartZoom = 0.0
        private var gestureDragReported = false
        var insets = ViewInsets.zero
        var appliedInsets = ViewInsets.zero
        var lastBoundsSize = CGSize.zero
        struct Refit {
            let id = UUID()
            let bounds: NMGLatLngBounds
            let until: Date
        }
        var refit: Refit?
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
        private var tailOverlays: [String: NMFPolylineOverlay] = [:]
        private var tailKeys: [String: String] = [:]
        private var liveFrames: [String: MotionFrameUi] = [:]
        private var clusterHiddenIds = Set<String>()
        private var clusterLeaders: [String: [MapBus]] = [:]
        private var clusterBadgeLeft: [String: Bool] = [:]
        private var stoppedStops: [CatalogStopPos] = []
        private var stoppedPulseStep = 0
        private var zoom = MapMath.defaultZoom
        private var lastFollowPos: MapPoint?
        private var lastTailMs: Int64 = 0
        private var lastClusterMs: Int64 = 0
        private var lastStoppedMs: Int64 = 0
        private var lastPulseMs: Int64 = 0
        private var lastFollowMs: Int64 = 0
        private var reportWork: DispatchWorkItem?
        private var displayLink: CADisplayLink?
        private var displayLinkProxy: DisplayLinkProxy?

        deinit {
            stopDisplayLink()
        }

        // MARK: display link (30 fps motion replay + trails + pulse)

        func startDisplayLink() {
            guard displayLink == nil else { return }
            let proxy = DisplayLinkProxy(self)
            let link = CADisplayLink(target: proxy, selector: #selector(DisplayLinkProxy.tick(_:)))
            link.preferredFramesPerSecond = 30
            link.isPaused = true
            link.add(to: .main, forMode: .common)
            displayLinkProxy = proxy
            displayLink = link
        }

        func stopDisplayLink() {
            displayLink?.invalidate()
            displayLink = nil
            displayLinkProxy = nil
            reportWork?.cancel()
            reportWork = nil
            motion = nil
        }

        func syncDisplayLinkState() {
            guard let link = displayLink else { return }
            let needsMotion = !scene.buses.isEmpty && motion != nil
            let needsPulse = scene.layers[.stopHi] && !stoppedStops.isEmpty && !UIAccessibility.isReduceMotionEnabled
            link.isPaused = !(appActive && (needsMotion || needsPulse))
        }

        private func tick() {
            guard appActive, let map else { return }
            let boundsSize = map.bounds.size
            guard boundsSize.width > 0, boundsSize.height > 0 else { return }

            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let centerLat = map.cameraPosition.target.lat
            let scale = Double(max(1.0, map.contentScaleFactor))
            let mpp = MapMath.metersPerPoint(zoom: zoom, latDeg: centerLat) / scale

            // Viewport box expanded by half a screen on each edge (web `vehicles.js viewBox`)
            let sw = map.projection.latlng(from: CGPoint(x: 0, y: boundsSize.height))
            let ne = map.projection.latlng(from: CGPoint(x: boundsSize.width, y: 0))
            let dLat = abs(ne.lat - sw.lat) * 0.5
            let dLng = abs(ne.lng - sw.lng) * 0.5
            let minLat = min(sw.lat, ne.lat) - dLat
            let maxLat = max(sw.lat, ne.lat) + dLat
            let minLng = min(sw.lng, ne.lng) - dLng
            let maxLng = max(sw.lng, ne.lng) + dLng

            func inExpandedBox(_ lat: Double, _ lng: Double) -> Bool {
                lat >= minLat && lat <= maxLat && lng >= minLng && lng <= maxLng
            }

            if let motion, !scene.buses.isEmpty {
                let dark = scene.dark
                let small = StopTier.at(zoom: zoom) == .lo
                var seenIds = Set<String>()
                seenIds.reserveCapacity(scene.buses.count)

                for b in scene.buses {
                    seenIds.insert(b.id)
                    let mf = MainActor.assumeIsolated {
                        motion.frame(id: b.id, nowMs: nowMs, metersPerPx: mpp)
                    }
                    if let mf {
                        liveFrames[b.id] = mf
                    } else {
                        liveFrames.removeValue(forKey: b.id)
                    }
                    if clusterHiddenIds.contains(b.id) { continue }
                    let slotId = "b-" + b.id
                    guard var slot = slots[slotId] else { continue }

                    let lat = mf?.lat ?? b.lat
                    let lng = mf?.lng ?? b.lng
                    let heading = mf?.headingDeg ?? b.heading
                    let stopLevel = mf?.stopLevel ?? b.stopLevel

                    // Skip off-screen markers (matches web `vehicles.js` frame optimization)
                    guard inExpandedBox(lat, lng) || inExpandedBox(slot.lat, slot.lng) else { continue }

                    if abs(slot.lat - lat) > 1e-7 || abs(slot.lng - lng) > 1e-7 {
                        slot.marker.position = NMGLatLng(lat: lat, lng: lng)
                        slot.lat = lat
                        slot.lng = lng
                    }

                    let spec = makeBusSpec(b, heading: heading, stopLevel: stopLevel, small: small, dark: dark)
                    let key = "\(spec)"
                    if slot.key != key {
                        let m = BusMarkerImage.make(spec)
                        slot.marker.iconImage = NMFOverlayImage(image: m.image)
                        slot.marker.anchor = m.anchor
                        slot.key = key
                    }
                    slots[slotId] = slot
                }
                for key in liveFrames.keys where !seenIds.contains(key) {
                    liveFrames.removeValue(forKey: key)
                }
            }

            if nowMs - lastTailMs >= 250 {
                lastTailMs = nowMs
                updateTails(map)
            }
            if scene.busStyle == .pill && scene.layers[.cluster] && nowMs - lastClusterMs >= 400 {
                lastClusterMs = nowMs
                if recomputeClusters(map) {
                    renderBusesAndStopped(map)
                }
            }
            if pendingKick != nil { tryKick(map) }
            if nowMs - lastFollowMs >= MapMath.followIntervalMs {
                lastFollowMs = nowMs
                followCamera(map)
            }
            if scene.layers[.stopHi] {
                var needsStoppedRender = false
                if nowMs - lastStoppedMs >= 2000 {
                    lastStoppedMs = nowMs
                    if recomputeStopped() { needsStoppedRender = true }
                }
                if !stoppedStops.isEmpty && !UIAccessibility.isReduceMotionEnabled && nowMs - lastPulseMs >= 250 {
                    lastPulseMs = nowMs
                    stoppedPulseStep = (stoppedPulseStep + 1) % 8
                    needsStoppedRender = true
                }
                if needsStoppedRender {
                    updateStoppedMarkers(map)
                }
            }
        }

        // MARK: camera

        /// Re-fit the route bounds after a viewport change inside the refit window. The map takes a moment to
        /// adopt its new size, so the fit runs shortly after; it is skipped while a finger is down or a bus is followed.
        private var inCameraIdle = false
        private var idleDeferred = false

        func scheduleRefit() {
            guard let r = refit, Date() <= r.until else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { [weak self] in
                guard let self, let map = self.map, let cur = self.refit, cur.id == r.id,
                      !self.touching, self.followedId == nil else { return }
                let b = map.bounds.size
                guard b.width > 0, b.height > 0 else { return }
                let eff = self.insets.effective(viewW: Double(b.width), viewH: Double(b.height))
                if self.appliedInsets != eff {
                    self.appliedInsets = eff
                    map.contentInset = UIEdgeInsets(top: eff.top, left: eff.left, bottom: eff.bottom, right: eff.right)
                }
                NaverMapView.applyFit(map, bounds: cur.bounds, insets: eff)
            }
        }

        func mapViewCameraIdle(_ mapView: NMFMapView) {
            // An unanimated moveCamera made while handling idle (render -> followCamera) fires idle again
            // synchronously. Never re-enter: handle that nested idle on the next run-loop turn instead.
            if inCameraIdle {
                if !idleDeferred {
                    idleDeferred = true
                    DispatchQueue.main.async { [weak self, weak mapView] in
                        guard let self, let mapView else { return }
                        self.idleDeferred = false
                        self.mapViewCameraIdle(mapView)
                    }
                }
                return
            }
            inCameraIdle = true
            defer { inCameraIdle = false }
            zoom = mapView.cameraPosition.zoom
            let b = mapView.bounds.size
            if b.width > 0 && b.height > 0 {
                let eff = insets.effective(viewW: Double(b.width), viewH: Double(b.height))
                if appliedInsets != eff {
                    appliedInsets = eff
                    mapView.contentInset = UIEdgeInsets(top: eff.top, left: eff.left, bottom: eff.bottom, right: eff.right)
                }
            }
            render()
            report()
        }

        func mapView(_ mapView: NMFMapView, cameraWillChangeByReason reason: Int, animated: Bool) {
            if reason == NMFMapChangedByGesture {
                refit = nil
                onUserPan()
                // Remember where the gesture started: only a drag (content moved, zoom unchanged)
                // releases the camera from the bus, a pinch does not.
                let t = mapView.cameraPosition.target
                gestureStartTarget = t
                gestureStartPoint = mapView.projection.point(from: t)
                gestureStartZoom = mapView.cameraPosition.zoom
                gestureDragReported = false
            }
        }

        func mapView(_ mapView: NMFMapView, cameraIsChangingByReason reason: Int) {
            guard reason == NMFMapChangedByGesture, !gestureDragReported,
                  let t = gestureStartTarget, let p0 = gestureStartPoint else { return }
            let p1 = mapView.projection.point(from: t)
            let moved = Double(hypot(p1.x - p0.x, p1.y - p0.y))
            let dz = mapView.cameraPosition.zoom - gestureStartZoom
            if MapCamera.isDrag(movedPoints: moved, zoomDelta: dz) {
                gestureDragReported = true
                onUserDrag()
            }
        }

        // MARK: follow start / touch / follow my location

        /// Follow start (web `setFollow`): a new followed bus, a resumed follow (chip) or an explicit kick
        /// jumps to the bus as soon as its position is known.
        func syncFollow(followedId: String?, paused: Bool, keepZoom: Bool, kick: FollowKick?) {
            let first = !followSynced
            followSynced = true
            if followedId == nil {
                pendingKick = nil
            } else if followedId != lastFollowedId {
                armKick(keepZoom: keepZoom)
            } else if lastFollowPaused && !paused {
                armKick(keepZoom: false)
            }
            lastFollowedId = followedId
            lastFollowPaused = paused
            if let kick, kick.id != lastKickId {
                lastKickId = kick.id
                if !first, followedId != nil { armKick(keepZoom: kick.keepZoom) }
            }
        }

        func armKick(keepZoom: Bool) {
            lastKickKeepZoom = keepZoom
            pendingKick = PendingKick(keepZoom: keepZoom, until: Date().addingTimeInterval(MapCamera.kickWaitSeconds))
        }

        /// No animation, even for a parked bus; waits (up to 10 s) until the bus is in the scene.
        @discardableResult
        private func tryKick(_ map: NMFMapView) -> Bool {
            guard let k = pendingKick else { return false }
            if Date() > k.until {
                pendingKick = nil
                kickDone()
                return false
            }
            guard !followPaused, let id = followedId, let b = scene.buses.first(where: { $0.id == id }) else { return false }
            let pos = effectiveBusPosition(b)
            let z = MapCamera.kickZoom(current: map.cameraPosition.zoom, keepZoom: k.keepZoom)
            // Clear the kick BEFORE moving: an unanimated moveCamera fires mapViewCameraIdle synchronously,
            // which renders and calls followCamera -> tryKick again. With the kick still pending that
            // recursed until the main thread stack overflowed (crash when opening a route from a map bus).
            pendingKick = nil
            lastFollowPos = MapPoint(lat: pos.lat, lng: pos.lng)
            animatingUntil = .distantPast
            map.moveCamera(NMFCameraUpdate(scrollTo: NMGLatLng(lat: pos.lat, lng: pos.lng), zoomTo: z))
            kickDone()
            return true
        }

        private func kickDone() {
            DispatchQueue.main.async { [weak self] in self?.onKickDone() }
        }

        /// A finger on the map blocks the follow pans; landing on a running pan stops it (web `holdMap`).
        func fingerChanged(_ down: Bool) {
            touching = down
            guard down, Date() < animatingUntil, let map else { return }
            animatingUntil = .distantPast
            let stop = NSSelectorFromString("cancelTransitions")
            if map.responds(to: stop) {
                _ = map.perform(stop)
            } else {
                map.moveCamera(NMFCameraUpdate(scrollTo: map.cameraPosition.target))
            }
        }

        /// Home "follow my location" (web `onFix`): every new fix pans to me, 0.5 s ease-out, not while touching.
        func followMeFix(_ map: NMFMapView, me: CLLocationCoordinate2D?) {
            let p = me.map { MapPoint(lat: $0.latitude, lng: $0.longitude) }
            defer { lastMe = p }
            guard trackMe, let p, p != lastMe, !touching else { return }
            let u = NMFCameraUpdate(scrollTo: NMGLatLng(lat: p.lat, lng: p.lng))
            u.animation = .easeOut
            u.animationDuration = 0.5
            animatingUntil = Date().addingTimeInterval(0.5)
            map.moveCamera(u)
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

        private var isExpressHighlightActive: Bool {
            guard scene.layers[.expressHi], let r = scene.route else { return false }
            return r.express || r.buses.contains(where: { $0.express })
        }

        private func makeBusSpec(_ b: MapBus, heading: Double?, stopLevel: Bool, small: Bool, dark: Bool) -> BusMarkerSpec {
            let followed = b.highlighted
            var spec = BusMarkerSpec()
            spec.style = scene.busStyle == .pill ? .pill : .disc
            spec.label = spec.style == .pill ? b.routeNo : b.label
            spec.heading = BusMarkerSpec.quantised(heading)
            spec.gs = b.region == .gyeongsan
            spec.express = b.express
            spec.stopLevel = stopLevel
            spec.highlighted = followed
            spec.small = small && !followed && spec.style == .disc
            spec.dark = dark
            if spec.style == .pill, let members = clusterLeaders[b.id], members.count > 1 {
                spec.clusterCount = members.count - 1
                spec.clusterBadgeLeft = clusterBadgeLeft[b.id] ?? false
            }
            return spec
        }

        private func effectiveBusPosition(_ b: MapBus) -> (lat: Double, lng: Double, heading: Double?, stopLevel: Bool) {
            if let mf = liveFrames[b.id] {
                return (mf.lat, mf.lng, mf.headingDeg, mf.stopLevel)
            }
            return (b.lat, b.lng, b.heading, b.stopLevel)
        }

        private func put(_ map: NMFMapView, live: inout Set<String>, id: String, lat: Double, lng: Double,
                         z: Int, alpha: CGFloat = 1, key: String, image: () -> (UIImage, CGPoint),
                         tap: (() -> Void)? = nil) {
            live.insert(id)
            if var s = slots[id] {
                if abs(s.lat - lat) > 1e-7 || abs(s.lng - lng) > 1e-7 {
                    s.marker.position = NMGLatLng(lat: lat, lng: lng)
                    s.lat = lat
                    s.lng = lng
                }
                if s.key != key {
                    let (img, anchor) = image()
                    s.marker.iconImage = NMFOverlayImage(image: img)
                    s.marker.anchor = anchor
                    s.key = key
                }
                s.marker.zIndex = z
                s.marker.alpha = alpha
                if let tap {
                    s.marker.touchHandler = { _ in tap(); return true }
                } else {
                    s.marker.touchHandler = nil
                }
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

        func render() {
            guard let map else { return }
            var live = Set<String>()
            let dark = scene.dark
            let small = StopTier.at(zoom: zoom) == .lo
            let expressActive = isExpressHighlightActive

            // route lines (under everything)
            drawLines(map)

            // route stops by zoom tier (with express highlight, ride target, near pin, hover)
            if let r = scene.route {
                let plans = planRouteStops(r.stops, activeDir: r.activeDir, zoom: zoom,
                                           selectedBsId: scene.place?.bsId,
                                           namesLayer: scene.layers[.names],
                                           rideTargetBsId: scene.rideTargetBsId,
                                           nearPinBsId: scene.nearPinBsId,
                                           hoverBsId: scene.hoverBsId,
                                           expressActive: expressActive)
                for p in plans {
                    let isStrong = p.selected || p.rideTarget
                    let kind: StopDotSpec.Kind
                    if isStrong {
                        kind = p.express ? .expressSelected : .selected
                    } else if p.express {
                        kind = .express(p.tier)
                    } else {
                        kind = .route(p.tier)
                    }
                    let spec = StopDotSpec(kind: kind, routeOpen: true, name: p.showName ? p.name : nil, dark: dark)
                    let z = p.rideTarget ? 65 : (p.selected ? 60 : (p.express ? 55 : 50))
                    put(map, live: &live, id: "r-" + p.id, lat: p.lat, lng: p.lng, z: z, alpha: p.dimmed ? 0.4 : 1,
                        key: "\(spec)", image: { let m = StopDotImage.make(spec); return (m.image, m.anchor) },
                        tap: p.bsId.map { id in { [weak self] in self?.onStopTap(id) } })
                }
            } else if let pl = scene.place {
                let spec = StopDotSpec(kind: .selected, name: pl.name, dark: dark)
                put(map, live: &live, id: "p-" + pl.bsId, lat: pl.lat, lng: pl.lng, z: 60, key: "\(spec)",
                    image: { let m = StopDotImage.make(spec); return (m.image, m.anchor) })
            }

            // catalog dots: every stop that is not on the open route (web `.cat-dot`), z >= 15, at most 700 in view
            if !scene.catalog.isEmpty && zoom >= MapMath.catalogMinZoom {
                let labelZoom = scene.layers[.names] ? MapMath.catalogMinZoom : MapMath.stopLabelZoom
                let skip = Set((scene.route?.stops ?? []).compactMap { $0.bsId } + [scene.place?.bsId].compactMap { $0 })
                for c in visibleCatalog(map, skip: skip) {
                    let hovered = scene.hoverBsId == c.id
                    let kind: StopDotSpec.Kind = hovered ? .selected : (expressActive ? .catalogDimmed : .catalog)
                    let showName = hovered || (!expressActive && zoom >= labelZoom)
                    let spec = StopDotSpec(kind: kind, name: showName ? c.name : nil, dark: dark)
                    let alpha: CGFloat = hovered ? 1 : (expressActive ? 0.2 : (scene.route == nil ? 1 : 0.4))
                    put(map, live: &live, id: "c-" + c.id, lat: c.lat, lng: c.lng, z: hovered ? 60 : 40, alpha: alpha,
                        key: "\(spec)", image: { let m = StopDotImage.make(spec); return (m.image, m.anchor) },
                        tap: { [weak self] in self?.onStopTap(c.id) })
                }
            } else if scene.route == nil {
                for s in scene.nearStops {
                    guard let lat = s.lat, let lng = s.lng, s.id != scene.place?.bsId else { continue }
                    let labelZoom = scene.layers[.names] ? MapMath.catalogMinZoom : MapMath.stopLabelZoom
                    let hovered = scene.hoverBsId == s.id
                    let spec = StopDotSpec(kind: hovered ? .selected : .catalog,
                                           name: (hovered || zoom >= labelZoom) ? s.name : nil, dark: dark)
                    put(map, live: &live, id: "c-" + s.id, lat: lat, lng: lng, z: hovered ? 60 : 40, key: "\(spec)",
                        image: { let m = StopDotImage.make(spec); return (m.image, m.anchor) },
                        tap: { [weak self] in self?.onStopTap(s.id) })
                }
            }

            // stopped rings (web stopped.js, layer .stopHi)
            _ = recomputeStopped()
            let pulseStep = UIAccessibility.isReduceMotionEnabled ? -1 : stoppedPulseStep
            for s in stoppedStops {
                let spec = StoppedRingSpec(name: s.name, pulseStep: pulseStep)
                put(map, live: &live, id: "st-" + s.id, lat: s.lat, lng: s.lng, z: 70, alpha: 1, key: "\(spec)",
                    image: { let m = StoppedRingImage.make(spec); return (m.image, m.anchor) }, tap: nil)
            }

            // cluster pills before drawing buses
            _ = recomputeClusters(map)

            // buses
            for b in scene.buses {
                if clusterHiddenIds.contains(b.id) { continue }
                let pos = effectiveBusPosition(b)
                let spec = makeBusSpec(b, heading: pos.heading, stopLevel: pos.stopLevel, small: small, dark: dark)
                let followed = b.highlighted
                let alpha: CGFloat = b.dimmed ? 0.35 : (b.stale && !followed ? 0.45 : 1)
                let members = clusterLeaders[b.id]
                let tap: () -> Void
                if let members, members.count > 1 {
                    tap = { [weak self] in self?.onClusterTap(members) }
                } else {
                    tap = { [weak self] in self?.onBusTap(b) }
                }
                put(map, live: &live, id: "b-" + b.id, lat: pos.lat, lng: pos.lng, z: followed ? 110 : 100,
                    alpha: alpha, key: "\(spec)",
                    image: { let m = BusMarkerImage.make(spec); return (m.image, m.anchor) },
                    tap: tap)
            }

            // me dot
            if let me = scene.me {
                put(map, live: &live, id: "me", lat: me.lat, lng: me.lng, z: 200, key: "me",
                    image: { (MeDotImage.image, CGPoint(x: 0.5, y: 0.5)) })
            }

            for (id, s) in slots where !live.contains(id) { s.marker.mapView = nil; slots[id] = nil }
            updateTails(map)
            followCamera(map)
            syncDisplayLinkState()
        }

        /// Lightweight bus-only refresh when pill clustering changes during motion replay.
        private func renderBusesAndStopped(_ map: NMFMapView) {
            let dark = scene.dark
            let small = StopTier.at(zoom: zoom) == .lo
            var liveBuses = Set<String>()
            for b in scene.buses {
                if clusterHiddenIds.contains(b.id) { continue }
                let pos = effectiveBusPosition(b)
                let spec = makeBusSpec(b, heading: pos.heading, stopLevel: pos.stopLevel, small: small, dark: dark)
                let followed = b.highlighted
                let alpha: CGFloat = b.dimmed ? 0.35 : (b.stale && !followed ? 0.45 : 1)
                let members = clusterLeaders[b.id]
                let tap: () -> Void
                if let members, members.count > 1 {
                    tap = { [weak self] in self?.onClusterTap(members) }
                } else {
                    tap = { [weak self] in self?.onBusTap(b) }
                }
                put(map, live: &liveBuses, id: "b-" + b.id, lat: pos.lat, lng: pos.lng, z: followed ? 110 : 100,
                    alpha: alpha, key: "\(spec)",
                    image: { let m = BusMarkerImage.make(spec); return (m.image, m.anchor) },
                    tap: tap)
            }
            for (id, s) in slots where id.hasPrefix("b-") && !liveBuses.contains(id) {
                s.marker.mapView = nil
                slots[id] = nil
            }
        }

        /// Lightweight stopped-ring refresh for pulse frames and 2 s re-evaluation.
        private func updateStoppedMarkers(_ map: NMFMapView) {
            var liveStopped = Set<String>()
            let pulseStep = UIAccessibility.isReduceMotionEnabled ? -1 : stoppedPulseStep
            for s in stoppedStops {
                let spec = StoppedRingSpec(name: s.name, pulseStep: pulseStep)
                put(map, live: &liveStopped, id: "st-" + s.id, lat: s.lat, lng: s.lng, z: 70, alpha: 1, key: "\(spec)",
                    image: { let m = StoppedRingImage.make(spec); return (m.image, m.anchor) }, tap: nil)
            }
            for (id, s) in slots where id.hasPrefix("st-") && !liveStopped.contains(id) {
                s.marker.mapView = nil
                slots[id] = nil
            }
            syncDisplayLinkState()
        }

        // MARK: clustering (web cluster.js)

        @discardableResult
        private func recomputeClusters(_ map: NMFMapView) -> Bool {
            guard scene.busStyle == .pill, scene.layers[.cluster], !scene.buses.isEmpty else {
                let had = !clusterHiddenIds.isEmpty || !clusterLeaders.isEmpty
                clusterHiddenIds.removeAll()
                clusterLeaders.removeAll()
                clusterBadgeLeft.removeAll()
                return had
            }
            let mapWidth = Double(map.bounds.width)
            let busById = Dictionary(scene.buses.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            var items: [PillClusterItem] = []
            var xById: [String: Double] = [:]
            items.reserveCapacity(scene.buses.count)

            for b in scene.buses {
                let pos = effectiveBusPosition(b)
                let pt = map.projection.point(from: NMGLatLng(lat: pos.lat, lng: pos.lng))
                guard pt.x.isFinite, pt.y.isFinite else { continue }
                let x = Double(pt.x), y = Double(pt.y)
                xById[b.id] = x
                items.append(PillClusterItem(id: b.id, x: x, y: y, pinned: b.highlighted,
                                             priority: b.distM.map(Double.init) ?? .infinity))
            }
            let groups = PillCluster.group(items, dx: 34, dy: 26)
            var nextHidden = Set<String>()
            var nextLeaders: [String: [MapBus]] = [:]
            var nextSide: [String: Bool] = [:]

            for g in groups where g.memberIds.count > 1 {
                let members = g.memberIds.compactMap { busById[$0] }.sorted { a, b in
                    let da = a.distM ?? Int.max
                    let db = b.distM ?? Int.max
                    if da != db { return da < db }
                    return a.id < b.id
                }
                guard members.count > 1 else { continue }
                nextLeaders[g.leaderId] = members
                if let lx = xById[g.leaderId] {
                    nextSide[g.leaderId] = PillCluster.badgeOnLeft(x: lx, pillWidth: 60, mapWidth: mapWidth)
                }
                for mId in g.memberIds.dropFirst() {
                    nextHidden.insert(mId)
                }
            }

            let changed = nextHidden != clusterHiddenIds
                || nextLeaders.keys.count != clusterLeaders.keys.count
                || nextSide != clusterBadgeLeft
                || nextLeaders.contains { k, v in clusterLeaders[k]?.map(\.id) != v.map(\.id) }
            clusterHiddenIds = nextHidden
            clusterLeaders = nextLeaders
            clusterBadgeLeft = nextSide
            return changed
        }

        // MARK: stopped rings (web stopped.js)

        @discardableResult
        private func recomputeStopped() -> Bool {
            guard scene.layers[.stopHi], !scene.buses.isEmpty else {
                let had = !stoppedStops.isEmpty
                stoppedStops = []
                return had
            }
            // Merge catalog + nearStops + route stops (route stops take precedence by bsId)
            var byId: [String: CatalogStopPos] = [:]
            for c in scene.catalog { byId[c.id] = c }
            for s in scene.nearStops {
                if let lat = s.lat, let lng = s.lng {
                    byId[s.id] = CatalogStopPos(id: s.id, name: s.name, lat: lat, lng: lng)
                }
            }
            if let r = scene.route {
                for s in r.stops {
                    if let bsId = s.bsId {
                        byId[bsId] = CatalogStopPos(id: bsId, name: s.name, lat: s.lat, lng: s.lng)
                    }
                }
            }
            let stops = Array(byId.values)
            guard !stops.isEmpty else {
                let had = !stoppedStops.isEmpty
                stoppedStops = []
                return had
            }

            var found: [String: CatalogStopPos] = [:]
            for b in scene.buses {
                if b.stopLevel || b.stale { continue }
                guard let speed = b.speedKmh, speed.isFinite, speed >= 0, speed <= 1.0 else { continue }
                let pos = effectiveBusPosition(b)
                if let nearest = MapMath.nearestStop(lat: pos.lat, lng: pos.lng, stops: stops) {
                    found[nearest.id] = nearest
                }
            }
            let next = found.values.sorted { $0.id < $1.id }
            let changed = next != stoppedStops
            stoppedStops = next
            return changed
        }

        // MARK: tails (web vehicles.js drawTails)

        private func updateTails(_ map: NMFMapView) {
            let showTails = scene.layers[.tail] && scene.route != nil && zoom >= MapMath.tailZoom
            guard showTails else {
                if !tailOverlays.isEmpty {
                    tailOverlays.values.forEach { $0.mapView = nil }
                    tailOverlays.removeAll()
                    tailKeys.removeAll()
                }
                return
            }

            let bSize = map.bounds.size
            guard bSize.width > 0, bSize.height > 0 else { return }
            let sw = map.projection.latlng(from: CGPoint(x: 0, y: bSize.height))
            let ne = map.projection.latlng(from: CGPoint(x: bSize.width, y: 0))
            let minLat = min(sw.lat, ne.lat), maxLat = max(sw.lat, ne.lat)
            let minLng = min(sw.lng, ne.lng), maxLng = max(sw.lng, ne.lng)

            var liveTailIds = Set<String>()
            for b in scene.buses {
                if b.stopLevel || b.stale || b.dimmed { continue }
                guard let frame = liveFrames[b.id], !frame.stopLevel, frame.trail.count >= 2 else { continue }
                guard frame.lat >= minLat && frame.lat <= maxLat && frame.lng >= minLng && frame.lng <= maxLng else { continue }

                liveTailIds.insert(b.id)
                let first = frame.trail.first!
                let last = frame.trail.last!
                let key = "\(frame.trail.count)|\(Int(first.lat * 1e5)),\(Int(first.lng * 1e5))|\(Int(last.lat * 1e5)),\(Int(last.lng * 1e5))|\(b.highlighted)|\(b.express)|\(b.region.rawValue)|\(scene.dark)"
                if tailKeys[b.id] == key { continue }

                tailOverlays[b.id]?.mapView = nil
                let coords = frame.trail.map { NMGLatLng(lat: $0.lat, lng: $0.lng) }
                guard let pl = NMFPolylineOverlay(coords) else { continue }
                if b.highlighted {
                    pl.color = MarkerPalette.accent(dark: scene.dark).withAlphaComponent(0.55)
                    pl.width = 4
                } else {
                    let base: UIColor
                    if b.express { base = MarkerPalette.express }
                    else if b.region == .gyeongsan { base = MarkerPalette.gs }
                    else { base = MarkerPalette.sign(dark: scene.dark) }
                    pl.color = base.withAlphaComponent(0.5)
                    pl.width = 3
                }
                pl.capType = .round
                pl.joinType = .round
                pl.zIndex = 3
                pl.mapView = map
                tailOverlays[b.id] = pl
                tailKeys[b.id] = key
            }

            for (id, pl) in tailOverlays where !liveTailIds.contains(id) {
                pl.mapView = nil
                tailOverlays[id] = nil
                tailKeys[id] = nil
            }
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
                + "\(scene.dark)|"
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
                pl.capType = .round
                pl.joinType = .round
                pl.mapView = map
                polylines.append(pl)
            }
        }

        /// Follow camera: pan to the followed bus when it moved (web: every 700 ms, linear 650 ms),
        /// not while a finger is on the map. A pending follow-start jump goes first.
        private func followCamera(_ map: NMFMapView) {
            if tryKick(map) { return }
            guard !followPaused, let id = followedId, let b = scene.buses.first(where: { $0.id == id }) else {
                lastFollowPos = nil
                return
            }
            if touching { return }
            let pos = effectiveBusPosition(b)
            let p = MapPoint(lat: pos.lat, lng: pos.lng)
            if let prev = lastFollowPos, abs(prev.lat - p.lat) < 1e-6, abs(prev.lng - p.lng) < 1e-6 { return }
            lastFollowPos = p
            let u = NMFCameraUpdate(scrollTo: NMGLatLng(lat: pos.lat, lng: pos.lng))
            u.animation = .linear
            u.animationDuration = 0.65
            animatingUntil = Date().addingTimeInterval(0.65)
            map.moveCamera(u)
        }
    }
}
#endif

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
    @StateObject private var location = LocationModel()

    private var locationCoord: MapCoord? {
        location.coordinate.map { MapCoord(lat: $0.latitude, lng: $0.longitude) }
    }

    var body: some View {
        Group {
            #if canImport(NMapsMap)
            NaverMapView(vehicles: home.state.vehicles, stops: home.state.nearbyStops,
                         center: location.coordinate,
                         onMoved: { lat, lng, r in home.send(.mapMoved(lat: lat, lng: lng, radius: r)) })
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
            break
        }
    }

    func stop() {
        wantsUpdates = false
        manager.stopUpdatingLocation()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            if wantsUpdates {
                manager.startUpdatingLocation()
            }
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
    let vehicles: [VehiclePos]
    let stops: [StopSummary]
    let center: CLLocationCoordinate2D?
    let onMoved: @MainActor (Double, Double, Double) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onMoved: onMoved) }

    func makeUIView(context: Context) -> NMFMapView {
        let map = NMFMapView()
        map.touchDelegate = context.coordinator
        map.addCameraDelegate(delegate: context.coordinator)
        map.positionMode = .normal
        map.moveCamera(NMFCameraUpdate(scrollTo: NMGLatLng(lat: 35.8714, lng: 128.6014), zoomTo: 14))
        return map
    }

    func updateUIView(_ map: NMFMapView, context: Context) {
        context.coordinator.onMoved = onMoved
        let c = context.coordinator
        if let center, !c.centered {
            c.centered = true
            map.moveCamera(NMFCameraUpdate(scrollTo: NMGLatLng(lat: center.latitude, lng: center.longitude)))
        }
        c.sync(map: map, vehicles: vehicles, stops: stops)
    }

    final class Coordinator: NSObject, NMFMapViewCameraDelegate, NMFMapViewTouchDelegate {
        var onMoved: @MainActor (Double, Double, Double) -> Void
        var centered = false
        private var markers: [String: NMFMarker] = [:]

        init(onMoved: @escaping @MainActor (Double, Double, Double) -> Void) { self.onMoved = onMoved }

        func mapViewCameraIdle(_ mapView: NMFMapView) {
            let p = mapView.cameraPosition.target
            let corner = mapView.projection.latlng(from: CGPoint.zero)
            let radius = CLLocation(latitude: p.lat, longitude: p.lng)
                .distance(from: CLLocation(latitude: corner.lat, longitude: corner.lng))
            MainActor.assumeIsolated {
                onMoved(p.lat, p.lng, radius)
            }
        }

        func sync(map: NMFMapView, vehicles: [VehiclePos], stops: [StopSummary]) {
            var live = Set<String>()
            func put(_ id: String, _ lat: Double, _ lng: Double, _ color: UIColor, _ caption: String) {
                live.insert(id)
                let m = markers[id] ?? NMFMarker()
                m.position = NMGLatLng(lat: lat, lng: lng)
                m.iconImage = NMF_MARKER_IMAGE_BLACK
                m.iconTintColor = color
                m.captionText = caption
                m.mapView = map
                markers[id] = m
            }
            for v in vehicles { put("v-" + v.id, v.lat, v.lng, UIColor(Tokens.region(v.region, express: v.express)), v.routeNo) }
            for s in stops { put("s-" + s.id, s.lat, s.lng, UIColor(Tokens.region(s.region)), s.name) }
            for (id, m) in markers where !live.contains(id) { m.mapView = nil; markers[id] = nil }
        }
    }
}
#endif

#if DGBUS_SHARED
import Foundation
import Shared

/// Main-actor wrapper over one shared `MotionEngine` (around buses or one open route).
@MainActor
final class SharedMotionProvider: MotionProviding {
    private let engine = Shared.MotionEngine()
    private let source: Shared.MotionSource
    private var trackedIds: Set<String> = []

    init(source: Shared.MotionSource) {
        self.source = source
    }

    var knownIds: Set<String> { trackedIds }

    func ingest(vehicles: [Shared.VehicleUi], nowMs: Int64, protectedIds: Set<String> = []) {
        engine.protectedIds = protectedIds
        engine.ingest(vehicles: vehicles, nowMs: nowMs, source: source)
        var next = trackedIds.filter { engine.contains(id: $0) }
        for v in vehicles where !v.id.isEmpty && engine.contains(id: v.id) {
            next.insert(v.id)
        }
        trackedIds = next
    }

    func frame(id: String, nowMs: Int64, metersPerPx: Double) -> MotionFrameUi? {
        guard let f = engine.frame(id: id, nowMs: nowMs, metersPerPx: metersPerPx) else { return nil }
        return MotionFrameUi(
            lat: f.lat,
            lng: f.lng,
            headingDeg: f.headingDeg,
            trail: f.trail.map { MapPoint(lat: $0.lat, lng: $0.lng) },
            stopLevel: f.stopLevel
        )
    }
}
#endif

import Foundation
import UIKit
import UIKit.UIGestureRecognizerSubclass

/// Pure camera rules shared by the map and the screens (web `follow.js`, `map.js`).
enum MapCamera {
    /// Zoom a followed bus is brought to (web `setFollow`).
    static let followMinZoom = 16.0
    /// A follow kick waits this long for the bus to show up in the scene.
    static let kickWaitSeconds = 10.0
    /// "다시 따라가기" chip lifetime (web `offerRefollow`).
    static let refollowChipSeconds = 30.0
    /// A gesture counts as a drag once the map content moved this many points.
    static let dragMinPoints = 8.0
    /// Zoom change under which a gesture is not a pinch / quick zoom.
    static let pinchZoomEpsilon = 0.02

    /// Focus zoom = zoom in only: never below `minZoom`, never out, unless `keepZoom`.
    static func focusZoom(current: Double, minZoom: Double?, keepZoom: Bool) -> Double {
        keepZoom ? current : max(current, minZoom ?? 15)
    }

    /// Zoom after a follow start jump.
    static func kickZoom(current: Double, keepZoom: Bool) -> Double {
        keepZoom ? current : max(current, followMinZoom)
    }

    /// Drag (releases the camera from the bus) vs pinch / zoom (does not): the content moved
    /// while the zoom stayed the same.
    static func isDrag(movedPoints: Double, zoomDelta: Double) -> Bool {
        movedPoints >= dragMinPoints && abs(zoomDelta) < pinchZoomEpsilon
    }
}

/// A pending "jump to the followed bus" (follow start, refollow chip, ride start).
struct FollowKick: Equatable {
    let id = UUID()
    let keepZoom: Bool
}

/// Never recognizes anything and never blocks the map's own gestures: it only reports
/// whether a finger is on the map (web `S.mapTouched`).
final class TouchTracker: UIGestureRecognizer {
    var onChange: (Bool) -> Void = { _ in }
    private var active = 0

    init() {
        super.init(target: nil, action: nil)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    override func canPrevent(_ preventedGestureRecognizer: UIGestureRecognizer) -> Bool { false }
    override func canBePrevented(by preventingGestureRecognizer: UIGestureRecognizer) -> Bool { false }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        let was = active
        active += touches.count
        if was == 0 { onChange(true) }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) { release(touches.count) }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) { release(touches.count) }

    override func reset() {
        if active != 0 {
            active = 0
            onChange(false)
        }
    }

    private func release(_ n: Int) {
        guard active > 0 else { return }
        active = max(0, active - n)
        if active == 0 { onChange(false) }
    }
}

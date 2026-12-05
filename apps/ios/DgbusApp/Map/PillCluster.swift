import Foundation

/// A pill-mode bus marker projected to screen points for clustering (web `cluster.js`).
struct PillClusterItem: Equatable {
    let id: String
    let x: Double
    let y: Double
    /// Followed or selected pills lead first and are never absorbed.
    let pinned: Bool
    /// Smaller value leads first (typically distance in metres, `.infinity` when unknown).
    let priority: Double
}

/// One cluster led by `leaderId`; `memberIds` contains `leaderId` followed by any absorbed pills.
struct PillClusterGroup: Equatable {
    let leaderId: String
    let memberIds: [String]
}

enum PillCluster {
    /// Port of `cluster.js groupPills`: leader = pinned first, then nearest (`priority`), then `id`.
    /// Absorbs non-pinned pills within `dx` × `dy` points. Singletons have `memberIds.count == 1`.
    static func group(_ items: [PillClusterItem], dx: Double = 34, dy: Double = 26) -> [PillClusterGroup] {
        let ranked = items
            .filter { $0.x.isFinite && $0.y.isFinite }
            .sorted { a, b in
                if a.pinned != b.pinned { return a.pinned }
                let pa = a.priority.isFinite ? a.priority : Double.infinity
                let pb = b.priority.isFinite ? b.priority : Double.infinity
                if pa != pb { return pa < pb }
                return a.id < b.id
            }

        var assigned = Set<String>()
        var groups: [PillClusterGroup] = []
        groups.reserveCapacity(ranked.count)

        for leader in ranked {
            if !assigned.insert(leader.id).inserted { continue }
            var members = [leader.id]
            for item in ranked {
                if assigned.contains(item.id) || item.pinned { continue }
                if abs(item.x - leader.x) <= dx && abs(item.y - leader.y) <= dy {
                    assigned.insert(item.id)
                    members.append(item.id)
                }
            }
            groups.append(PillClusterGroup(leaderId: leader.id, memberIds: members))
        }
        return groups
    }

    /// Port of `cluster.js badgeOnLeft`: put the count badge on the left when placing it on the right
    /// would push past the map's right edge.
    static func badgeOnLeft(x: Double, pillWidth: Double, mapWidth: Double, badgeWidth: Double = 44, margin: Double = 4) -> Bool {
        mapWidth > 0 && x + pillWidth / 2 + badgeWidth > mapWidth - margin
    }
}

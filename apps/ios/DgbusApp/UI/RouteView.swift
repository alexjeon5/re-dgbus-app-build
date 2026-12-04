import SwiftUI

struct RouteView: View {
    let routeId: String
    var routeNo: String? = nil

    var body: some View {
        StoreLoader(make: { $0.routeStore(routeId: routeId, routeNo: routeNo) }) { RouteContent(store: $0) }
    }
}

private struct RouteContent: View {
    @EnvironmentObject private var router: Router
    @ObservedObject var store: Store<RouteUiState>
    @State private var selectedDir = "0"

    private var dirs: [String] { store.state.stopsByDir.keys.sorted() }

    private var activeDir: String? {
        if dirs.contains(selectedDir) { return selectedDir }
        return dirs.first
    }

    private var activeStops: [RouteStop] {
        if let dir = activeDir, let list = store.state.stopsByDir[dir] { return list }
        return store.state.stops
    }

    private var lineColor: Color {
        Tokens.region(store.state.region, express: store.state.express)
    }

    var body: some View {
        let vehicleById = Dictionary(store.state.vehicles.map { ($0.id, $0) },
                                     uniquingKeysWith: { first, _ in first })
        VStack(spacing: 0) {
            header
            if dirs.count > 1 { dirBar }
            if store.state.branches.count > 1 { branchBar }
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(activeStops) { stop in
                        ForEach(stop.vehiclesNext, id: \.self) { vid in
                            busRow(id: vid, vehicle: vehicleById[vid], passed: stop.passed)
                        }
                        stopRow(stop)
                        ForEach(stop.vehiclesHere, id: \.self) { vid in
                            busRow(id: vid, vehicle: vehicleById[vid], passed: stop.passed)
                        }
                    }
                }
            }
        }
    }

    private func stopRow(_ stop: RouteStop) -> some View {
        let rail = stop.passed ? Tokens.passed : lineColor
        return HStack(spacing: 12) {
            ZStack {
                Rectangle().fill(rail).frame(width: 3)
                Circle()
                    .fill(stop.vehicleHere ? Tokens.accent : Tokens.bg)
                    .overlay(Circle().stroke(rail, lineWidth: 2))
                    .frame(width: 12, height: 12)
            }
            .frame(width: 16)
            Text(stop.name)
                .font(.system(size: 15, weight: stop.vehicleHere ? .semibold : .regular))
                .foregroundStyle(stop.passed ? Tokens.muted : Tokens.fg)
                .lineLimit(1)
            Spacer()
        }
        .frame(minHeight: Tokens.touch)
        .padding(.horizontal, 16)
        .contentShape(Rectangle())
        .onTapGesture {
            if let bsId = stop.bsId { router.push(.stop(bsId)) }
        }
    }

    private func busRow(id: String, vehicle: VehiclePos?, passed: Bool) -> some View {
        let followed = store.state.followedId == id
        let dimmed = passed && !followed
        let rail = dimmed ? Tokens.passed : (followed ? Tokens.accent : lineColor)
        let label: String
        if let plate = vehicle?.plate, !plate.isEmpty {
            label = plate
        } else if let no = vehicle?.routeNo, !no.isEmpty {
            label = no
        } else {
            label = id
        }
        return Button {
            store.send(.followVehicle(followed ? nil : id))
        } label: {
            HStack(spacing: 12) {
                ZStack {
                    Rectangle().fill(rail).frame(width: 3)
                    Image(systemName: "bus.fill")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(followed ? Tokens.onAccent : Tokens.signFg)
                        .frame(width: 20, height: 20)
                        .background(rail, in: Circle())
                }
                .frame(width: 16)
                HStack(spacing: 6) {
                    Text(label)
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(dimmed ? Tokens.muted : Tokens.fg)
                    if vehicle?.lowFloor == true {
                        Image(systemName: "figure.roll")
                            .font(.system(size: 13))
                            .foregroundStyle(Tokens.muted)
                    }
                    Spacer()
                    if followed {
                        Image(systemName: "location.fill")
                            .font(.system(size: 12))
                            .foregroundStyle(Tokens.accent)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(followed ? Tokens.accentSoft : Tokens.bg2,
                            in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
            }
            .frame(minHeight: Tokens.touch)
            .padding(.horizontal, 16)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var header: some View {
        HStack(spacing: 12) {
            if router.wide || !router.stack.isEmpty {
                IconButton(systemName: router.wide ? "xmark" : "chevron.left",
                           label: router.wide ? "닫기" : "뒤로") { router.closeRoute() }
            }
            RouteSign(no: store.state.routeNo, region: store.state.region, express: store.state.express)
            if !store.state.title.isEmpty && store.state.title != store.state.routeNo {
                Text(store.state.title).font(.system(size: 15, weight: .semibold)).lineLimit(1)
            }
            Spacer()
        }
        .padding(12)
    }

    private var dirBar: some View {
        HStack(spacing: 8) {
            ForEach(dirs, id: \.self) { dir in
                let on = activeDir == dir
                let dest = store.state.stopsByDir[dir]?.last?.name
                let title = dest.map { "\($0) 방면" } ?? (dir == "0" ? "정방향" : "역방향")
                let count = store.state.vehicles.filter { $0.moveDir == dir }.count
                Button { selectedDir = dir } label: {
                    HStack(spacing: 4) {
                        Text(title).lineLimit(1)
                        Text("\(count)대").foregroundStyle(Tokens.muted)
                    }
                    .font(.system(size: 13, weight: on ? .semibold : .regular))
                    .frame(maxWidth: .infinity)
                    .frame(height: Tokens.chip)
                }
                .glassButtonStyle()
                .tint(on ? Tokens.accent : nil)
            }
        }
        .padding(.horizontal, 12)
        .padding(.bottom, 8)
    }

    private var branchBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassGroup(spacing: 8) {
                HStack(spacing: 8) {
                    ForEach(store.state.branches) { b in
                        let on = (b.id == "all" && store.state.selectedBranch == nil)
                            || (b.routeTCd != nil && store.state.selectedBranch == b.routeTCd)
                        Button { store.send(.selectBranch(b.routeTCd)) } label: {
                            Text(b.label).font(.system(size: 13, weight: on ? .semibold : .regular))
                                .padding(.horizontal, 12).frame(height: Tokens.chip)
                        }
                        .glassButtonStyle()
                        .tint(on ? Tokens.accent : nil)
                    }
                }
            }
            .padding(.horizontal, 12)
        }
        .padding(.bottom, 8)
    }
}

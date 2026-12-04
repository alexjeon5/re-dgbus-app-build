import SwiftUI

struct RouteView: View {
    let routeId: String

    var body: some View {
        StoreLoader(make: { $0.routeStore(routeId: routeId) }) { RouteContent(store: $0) }
    }
}

private struct RouteContent: View {
    @EnvironmentObject private var router: Router
    @ObservedObject var store: Store<RouteUiState>

    var body: some View {
        VStack(spacing: 0) {
            header
            if store.state.branches.count > 1 { branchBar }
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(store.state.stops) { stop in
                        HStack(spacing: 12) {
                            ZStack {
                                Rectangle().fill(stop.passed ? Tokens.passed : Tokens.region(store.state.region))
                                    .frame(width: 3)
                                Circle().fill(stop.vehicleHere ? Tokens.accent : Tokens.bg)
                                    .overlay(Circle().stroke(stop.passed ? Tokens.passed : Tokens.region(store.state.region), lineWidth: 2))
                                    .frame(width: 12, height: 12)
                            }
                            .frame(width: 16)
                            Text(stop.name)
                                .font(.system(size: 15, weight: stop.vehicleHere ? .semibold : .regular))
                                .foregroundStyle(stop.passed ? Tokens.muted : Tokens.fg)
                            Spacer()
                        }
                        .frame(minHeight: Tokens.touch)
                        .padding(.horizontal, 16)
                        .contentShape(Rectangle())
                        .onTapGesture { router.push(.stop(stop.id)) }
                    }
                }
            }
        }
    }

    private var header: some View {
        HStack(spacing: 12) {
            if router.wide || !router.stack.isEmpty {
                IconButton(systemName: router.wide ? "xmark" : "chevron.left",
                           label: router.wide ? "닫기" : "뒤로") { router.closeRoute() }
            }
            RouteSign(no: store.state.routeNo, region: store.state.region, express: store.state.express)
            Text(store.state.title).font(.system(size: 15, weight: .semibold)).lineLimit(1)
            Spacer()
        }
        .padding(12)
    }

    private var branchBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassGroup(spacing: 8) {
                HStack(spacing: 8) {
                    ForEach(store.state.branches) { b in
                        let on = store.state.selectedBranch == b.routeTCd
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

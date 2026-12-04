import SwiftUI

struct SearchView: View {
    var body: some View {
        StoreLoader(make: { $0.searchStore() }) { SearchContent(store: $0) }
    }
}

private struct SearchContent: View {
    @EnvironmentObject private var router: Router
    @ObservedObject var store: Store<SearchUiState>
    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").foregroundStyle(Tokens.muted)
                TextField("노선 · 정류장", text: $text)
                    .focused($focused)
                    .submitLabel(.search)
                    .onChange(of: text) { _, newValue in store.send(.query(newValue)) }
                if !text.isEmpty {
                    Button { text = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(Tokens.muted) }
                        .accessibilityLabel("지우기")
                }
            }
            .padding(.horizontal, 12).frame(height: Tokens.touch)
            .glassSurface(cornerRadius: Tokens.radiusControl)
            .padding(12)

            List {
                ForEach(store.state.routes) { r in
                    Button {
                        router.push(.route(r.id, routeNo: r.routeNo))
                        router.showSearch = false
                    } label: {
                        HStack(spacing: 12) {
                            RouteSign(no: r.routeNo, region: r.region, express: r.express)
                            Text(r.title).lineLimit(1)
                        }
                    }
                }
                ForEach(store.state.stops) { s in
                    Button {
                        if let lat = s.lat, let lng = s.lng {
                            router.focusMap(lat: lat, lng: lng)
                        }
                        router.push(.stop(s.id))
                        router.showSearch = false
                    } label: {
                        HStack(spacing: 12) {
                            Circle().fill(Tokens.region(s.region)).frame(width: 10, height: 10)
                            Text(s.name)
                            Spacer()
                            Text(s.distanceText).font(.system(size: 13)).foregroundStyle(Tokens.muted)
                        }
                    }
                }
            }
            .listStyle(.plain)
        }
        .foregroundStyle(Tokens.fg)
        .presentationDetents([.large])
        .onAppear { focused = true }
    }
}

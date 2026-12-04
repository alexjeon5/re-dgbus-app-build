import SwiftUI
import UIKit
import AuthenticationServices

/// First launch and token expiry: sign in through Cloudflare Access in the system browser,
/// then hand the callback URL to the shared AuthManager.
struct LoginView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var auth: Store<AuthState>
    @StateObject private var runner = WebLoginRunner()
    @State private var failed = false

    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            Image(systemName: "bus.fill").font(.system(size: 44)).foregroundStyle(Tokens.accent)
            if auth.state == .expired || failed {
                Text(failed ? "로그인하지 못했어" : "로그인이 만료됐어")
                    .font(.system(size: 15)).foregroundStyle(Tokens.muted)
            }
            Button {
                guard !runner.isRunning else { return }
                Task {
                    if let ok = await runner.run(env.backend) {
                        failed = !ok
                    }
                }
            } label: {
                Text(auth.state == .expired ? "다시 연결" : "로그인")
                    .font(.system(size: 15, weight: .semibold))
                    .frame(maxWidth: 280, minHeight: Tokens.touch)
            }
            .disabled(runner.isRunning)
            .glassButtonStyle()
            Spacer()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Tokens.bg)
    }
}

private final class OnceContinuation<T>: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<T, Never>?

    init(_ continuation: CheckedContinuation<T, Never>) {
        self.continuation = continuation
    }

    func resume(returning value: T) {
        lock.lock()
        let cont = continuation
        continuation = nil
        lock.unlock()
        cont?.resume(returning: value)
    }
}

@MainActor
final class WebLoginRunner: NSObject, ObservableObject, ASWebAuthenticationPresentationContextProviding {
    @Published private(set) var isRunning = false
    private var session: ASWebAuthenticationSession?

    func run(_ backend: DgbusBackend) async -> Bool? {
        guard !isRunning else { return nil }
        isRunning = true
        defer {
            session = nil
            isRunning = false
        }
        guard let url = backend.loginUrl() else { return false }
        let callback: URL? = await withCheckedContinuation { cont in
            let gate = OnceContinuation(cont)
            let s = ASWebAuthenticationSession(url: url, callbackURLScheme: "dgbus") { url, _ in
                gate.resume(returning: url)
            }
            s.presentationContextProvider = self
            s.prefersEphemeralWebBrowserSession = false
            session = s
            if !s.start() {
                gate.resume(returning: nil)
            }
        }
        guard let callback else { return false }
        return await backend.completeLogin(callbackUrl: callback.absoluteString)
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let activeScenes = scenes.filter { $0.activationState == .foregroundActive }
        if let window = activeScenes.compactMap({ $0.keyWindow ?? $0.windows.first }).first {
            return window
        }
        if let window = scenes.compactMap({ $0.keyWindow ?? $0.windows.first }).first {
            return window
        }
        if let scene = activeScenes.first ?? scenes.first {
            return UIWindow(windowScene: scene)
        }
        return ASPresentationAnchor()
    }
}

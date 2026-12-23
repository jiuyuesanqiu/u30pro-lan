import Foundation

/// Retry only audio setup within a single confirmed call. Never replay a dial command.
@MainActor
final class U30AudioStartup {
    private var pending: Task<Void, Never>?

    func cancel() {
        pending?.cancel()
        pending = nil
    }

    func start(whileActive: @escaping @MainActor () -> Bool,
               attempt: @escaping @MainActor () throws -> Void,
               failed: @escaping @MainActor () -> Void) {
        guard pending == nil, whileActive() else { return }
        do { try attempt(); return } catch {}
        pending = Task { [weak self] in
            do { try await Task.sleep(for: .milliseconds(200)) } catch { return }
            guard let self, !Task.isCancelled else { return }
            self.pending = nil
            guard whileActive() else { return }
            do { try attempt() } catch { if whileActive() { failed() } }
        }
    }
}

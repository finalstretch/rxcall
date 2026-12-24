import SwiftUI
import SwiftData

@main
struct RxcallApp: App {
    // The medication list is the only persisted user data, and it lives
    // in this on-device store. There is no server and no sync.
    let container: ModelContainer = {
        let container = try! ModelContainer(for: Medication.self)
        #if DEBUG
        Demo.seedIfRequested(into: container)
        #endif
        return container
    }()

    @Environment(\.scenePhase) private var scenePhase

    init() {
        BackgroundRefresh.register(container: container)
        NotificationRouter.start()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .textSized()
        }
        .modelContainer(container)
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { BackgroundRefresh.schedule() }
        }
    }
}

#if DEBUG
/// Launch with `-demo metformin,lisinopril` to start with those medications,
/// skip the first-run notice, and run a check immediately. For screenshots
/// and simulator runs from the command line; compiled out of release builds.
///
/// A medication can carry the NDC off its bottle: `-demo "Xanax XR@58151-505-60"`.
/// That's the one input that makes a match certain rather than possible, so
/// it's the only way to see that path without typing into the add form.
enum Demo {
    static var isActive: Bool { medicationNames != nil }

    /// `-tutorial`: forget that the scan tutorial was seen and open the scan flow.
    static var showsTutorial: Bool { ProcessInfo.processInfo.arguments.contains("-tutorial") }
    /// `-settings`: open the settings sheet on launch.
    static var showsSettings: Bool { ProcessInfo.processInfo.arguments.contains("-settings") }

    /// `-notification metformin` (or `metformin:D-1234-2026`): start as though
    /// a recall notification naming that medication had been tapped, carrying
    /// exactly what `BackgroundRefresh` puts in one.
    static var tappedNotification: (name: String, recall: String?)? {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-notification"), i + 1 < args.count else { return nil }
        let parts = args[i + 1].split(separator: ":", maxSplits: 1)
        return (String(parts[0]), parts.count > 1 ? String(parts[1]) : nil)
    }

    /// `-screen medication` / `-screen recall`: push that screen on launch,
    /// so App Store screenshots can be captured from the command line.
    static var screen: String? {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-screen"), i + 1 < args.count else { return nil }
        return args[i + 1]
    }

    /// Each entry is a name, optionally followed by `@` and the NDC on the bottle.
    static var medications: [(name: String, ndc: String?)]? {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-demo"), i + 1 < args.count else { return nil }
        return args[i + 1].split(separator: ",").map { field in
            let parts = field.split(separator: "@", maxSplits: 1)
            let name = parts[0].trimmingCharacters(in: .whitespaces)
            let ndc = parts.count > 1 ? parts[1].trimmingCharacters(in: .whitespaces) : nil
            return (name, ndc)
        }
    }

    static var medicationNames: [String]? { medications?.map(\.name) }

    @MainActor
    static func seedIfRequested(into container: ModelContainer) {
        if showsTutorial {
            UserDefaults.standard.set(true, forKey: "hasSeenNotice")
            UserDefaults.standard.set(false, forKey: "hasSeenScanTutorial")
        }
        guard let requested = medications else { return }
        UserDefaults.standard.set(true, forKey: "hasSeenNotice")
        let context = container.mainContext
        let existing = (try? context.fetch(FetchDescriptor<Medication>())) ?? []
        for (name, ndc) in requested {
            // Resolve through the index the way picking a suggestion would.
            let entry = DrugIndex.shared.suggestions(for: name, limit: 1).first
            let resolved = entry?.displayName ?? name
            if existing.contains(where: { $0.name.caseInsensitiveCompare(resolved) == .orderedSame }) { continue }
            context.insert(Medication(name: entry?.displayName ?? name,
                                      genericName: entry?.searchTerms.last,
                                      ndc: ndc))
        }
    }
}
#endif

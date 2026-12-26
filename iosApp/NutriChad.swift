import SwiftUI
import NutriChadShared

final class NutriChadDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        IosHostKt.iosRegisterBackgroundTasks()
        return true
    }
}

struct NutriChadComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { IosHostKt.iosMainViewController() }
    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

@main struct NutriChadApp: App {
    @UIApplicationDelegateAdaptor(NutriChadDelegate.self) var delegate
    var body: some Scene {
        WindowGroup { NutriChadComposeView().ignoresSafeArea() }
    }
}

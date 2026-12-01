// vdos's Finder extension: adds "Send with vdos (say who)" to the menu you get when you right-click files in Finder. It only hands the
// files' paths to vdos (a vdos:// link); vdos opens its mic beside them, and you say who gets them.
import Cocoa
import FinderSync

@objc(VDOSFinderSync)
final class VDOSFinderSync: FIFinderSync {
    override init() {
        super.init()
        FIFinderSyncController.default().directoryURLs = [URL(fileURLWithPath: "/")]       // every folder
    }

    override func menu(for menuKind: FIMenuKind) -> NSMenu? {
        guard menuKind == .contextualMenuForItems else { return nil }
        let menu = NSMenu(title: "")
        let item = NSMenuItem(title: "Send with vdos (say who)", action: #selector(sendWithVoice(_:)), keyEquivalent: "")
        item.image = NSImage(systemSymbolName: "mic.fill", accessibilityDescription: "vdos")
        menu.addItem(item)
        return menu
    }

    @objc func sendWithVoice(_ sender: AnyObject?) {
        let urls = FIFinderSyncController.default().selectedItemURLs() ?? []
        var c = URLComponents()
        c.scheme = "vdos"; c.host = "files"
        c.queryItems = urls.filter { !$0.hasDirectoryPath }.map { URLQueryItem(name: "p", value: $0.path) }
        if let u = c.url, !(c.queryItems ?? []).isEmpty { NSWorkspace.shared.open(u) }
    }
}

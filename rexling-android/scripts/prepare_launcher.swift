import AppKit

precondition(CommandLine.arguments.count == 3, "Usage: swift prepare_launcher.swift SOURCE.png OUTPUT.png")
let source = URL(fileURLWithPath: CommandLine.arguments[1])
let output = URL(fileURLWithPath: CommandLine.arguments[2])
let data = try Data(contentsOf: source)
guard let image = NSBitmapImageRep(data: data), image.pixelsWide == image.pixelsHigh else {
    fatalError("Expected square launcher artwork")
}
// The adaptive foreground supplies its own safe inset. Preserve the full brush mark and its original alpha channel.
try data.write(to: output, options: .atomic)

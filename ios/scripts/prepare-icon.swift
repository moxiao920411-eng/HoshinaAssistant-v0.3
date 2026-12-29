import Foundation
import CoreGraphics
import ImageIO

// Convert the existing shared Android icon to the opaque 1024px iOS app icon.
guard CommandLine.arguments.count == 3 else {
    fatalError("Usage: swift prepare-icon.swift input.png output.png")
}
let input = URL(fileURLWithPath: CommandLine.arguments[1])
let output = URL(fileURLWithPath: CommandLine.arguments[2])
guard let source = CGImageSourceCreateWithURL(input as CFURL, nil),
      let image = CGImageSourceCreateImageAtIndex(source, 0, nil),
      let space = CGColorSpace(name: CGColorSpace.sRGB),
      let context = CGContext(data: nil, width: 1024, height: 1024, bitsPerComponent: 8,
                              bytesPerRow: 0, space: space,
                              bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else {
    fatalError("Cannot load shared app icon")
}
let canvas = CGRect(x: 0, y: 0, width: 1024, height: 1024)
context.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
context.fill(canvas)
context.interpolationQuality = .high
let scale = min(1024.0 / Double(image.width), 1024.0 / Double(image.height))
let width = Double(image.width) * scale
let height = Double(image.height) * scale
context.draw(image, in: CGRect(x: (1024-width)/2, y: (1024-height)/2, width: width, height: height))
guard let rendered = context.makeImage(),
      let destination = CGImageDestinationCreateWithURL(output as CFURL, "public.png" as CFString, 1, nil) else {
    fatalError("Cannot create app icon")
}
CGImageDestinationAddImage(destination, rendered, nil)
guard CGImageDestinationFinalize(destination) else { fatalError("App icon encoding failed") }

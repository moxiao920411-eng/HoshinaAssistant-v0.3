#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
xcrun swift "$root/ios/scripts/prepare-icon.swift" \
    "$root/app/src/main/res/drawable-nodpi/app_icon.png" \
    "$root/ios/HoshinaAssistant/Assets.xcassets/AppIcon.appiconset/AppIcon.png"

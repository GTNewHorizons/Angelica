#!/usr/bin/env bash
# usage: install-vulkan-sdk.sh; env: SDK_ZIP (local zip, skips download), VULKAN_SDK_ROOT (install root, default mktemp)
set -euo pipefail

sdk_sha256="a65c707cf0a32bf8c2ca6b9af1985b7af61dbadfc19b352dae51a323f3a547a6"
sha_version="1.4.363.1"

[[ -z "${SDK_ZIP:-}" ]] || SDK_ZIP="$(cd "$(dirname "$SDK_ZIP")" && pwd)/$(basename "$SDK_ZIP")"
[[ -z "${VULKAN_SDK_ROOT:-}" ]] || { mkdir -p "$VULKAN_SDK_ROOT" && VULKAN_SDK_ROOT="$(cd "$VULKAN_SDK_ROOT" && pwd)"; }

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
version="$(sed -nE 's/^vulkanSdk = "(.*)"$/\1/p' gradle/libs.versions.toml)"
[[ -n "$version" ]] || { echo "vulkanSdk not found in gradle/libs.versions.toml" >&2; exit 1; }
if [[ "$version" != "$sha_version" ]]; then
    echo "catalog vulkanSdk=$version but the pinned sha256 belongs to $sha_version; update sdk_sha256 and sha_version" >&2
    exit 1
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

zip="${SDK_ZIP:-}"
if [[ -z "$zip" ]]; then
    zip="$work/vulkansdk.zip"
    curl -fL --retry 3 -o "$zip" "https://sdk.lunarg.com/sdk/download/$version/mac/vulkansdk-macos-$version.zip"
fi

actual="$(shasum -a 256 "$zip" | cut -d' ' -f1)"
if [[ "$actual" != "$sdk_sha256" ]]; then
    echo "sha256 mismatch for $zip: got $actual, want $sdk_sha256" >&2
    exit 1
fi

unzip -q "$zip" -d "$work/installer"
installer="$work/installer/vulkansdk-macOS-$version.app/Contents/MacOS/vulkansdk-macOS-$version"
[[ -x "$installer" ]] || { echo "installer not found: $installer" >&2; exit 1; }

root="${VULKAN_SDK_ROOT:-$(mktemp -d)}"
mkdir -p "$root"
"$installer" install --root "$root" --accept-licenses --default-answer --confirm-command com.lunarg.vulkan.core

sdk="$root/macOS"
loader="$sdk/lib/libvulkan.1.dylib"
icd_lib="$sdk/lib/libvulkan_kosmickrisp.dylib"
icd_json="$sdk/share/vulkan/icd.d/libkosmickrisp_icd.json"

check_dylib() {
    local file="$1" dep
    [[ -f "$file" ]] || { echo "missing: $file" >&2; exit 1; }
    while read -r dep; do
        case "$dep" in
            /usr/lib/* | /System/* | "@rpath/$(basename "$file")") ;;
            *) echo "$file: unexpected dependency $dep" >&2; exit 1 ;;
        esac
    done < <(otool -L "$file" | sed -nE 's/^[[:space:]]+([^ ]+) \(.*/\1/p')
    codesign -v "$file"
    lipo -archs "$file" | tr ' ' '\n' | grep -qx arm64 || { echo "$file: no arm64 slice" >&2; exit 1; }
}

check_dylib "$loader"
check_dylib "$icd_lib"
[[ -f "$icd_json" ]] || { echo "missing: $icd_json" >&2; exit 1; }

echo "VULKAN_SDK=$sdk"
if [[ -n "${GITHUB_ENV:-}" ]]; then
    echo "VULKAN_SDK=$sdk" >> "$GITHUB_ENV"
fi

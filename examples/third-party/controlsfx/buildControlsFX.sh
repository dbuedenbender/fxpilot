#!/usr/bin/env bash
# Downloads the ControlsFX sampler and JavaFX 17 from Maven Central at pinned versions, checks their SHA-256 and
# assembles build/ with the application modules (lib/), the JavaFX modules for this platform (javafx/) and the
# java argument file build/controlsfx.args.
#   ./buildControlsFX.sh [win|linux|linux-aarch64|mac|mac-aarch64]   (default: detected)
# Needs curl and sha256sum (or shasum).
set -euo pipefail

javafx_version="17.0.21"
repo="https://repo1.maven.org/maven2"

here="$(cd "$(dirname "$0")" && pwd)"
out="$here/build"

platform="${1:-}"
if [ -z "$platform" ]; then
  case "$(uname -s)/$(uname -m)" in
    Linux/x86_64) platform=linux ;;
    Linux/aarch64|Linux/arm64) platform=linux-aarch64 ;;
    Darwin/x86_64) platform=mac ;;
    Darwin/arm64) platform=mac-aarch64 ;;
    MINGW*|MSYS*|CYGWIN*) platform=win ;;
    *) echo "Cannot detect the platform; pass win, linux, linux-aarch64, mac or mac-aarch64" >&2; exit 1 ;;
  esac
fi

# The curl of Git for Windows checks certificate revocation through schannel, which fails behind many company
# proxies (CRYPT_E_REVOCATION_OFFLINE); the SHA-256 check below protects the downloads either way.
curl_opts=(-fsSL)
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) curl_opts+=(--ssl-revoke-best-effort) ;;
esac

sha256() {
  if command -v sha256sum > /dev/null; then sha256sum "$1" | cut -c1-64; else shasum -a 256 "$1" | cut -c1-64; fi
}

# path sha256 target-directory
fetch() {
  local url="$repo/$1" file="$3/$(basename "$1")"
  echo "Downloading $url ..."
  curl "${curl_opts[@]}" -o "$file" "$url"
  local actual
  actual="$(sha256 "$file")"
  if [ "$actual" != "$2" ]; then
    rm -f "$file"
    echo "SHA-256 mismatch for $url: expected $2, got $actual" >&2
    exit 1
  fi
}

# name sha256 (JavaFX 17 runs on Java 11 and later; each jar carries the native libraries of one platform)
javafx_hashes="
javafx-base-win 4faa6d4f2a3bbc7649596eedc7d2db179cec3fa876de30f12005442fcba12adf
javafx-graphics-win 126f5f80ff6f64eb81fcb97e1594351e81ca836eaa0e4942ca10e44579adef22
javafx-controls-win ab429fb4a1ecf53e73ff7793b135c5c22f59fb1c47b57f32a0ed0d5bbe035ed6
javafx-media-win 9ae722f0b7908e06ca6335b84b586111af542306ec394d2b976cedad812068f1
javafx-web-win e1d1793da17162d4e5651d6bfd1d23f0b48526bbe7bdc4d614c53e53deaae594
javafx-base-linux ee2ce8ec814a55fe6987d8804adb235c7adbc6ce4dd4a16340f8c1d810a6980a
javafx-graphics-linux 0ef557253bb7388dff57161b04645e0630e88d30d2e392acc785394fd79804fa
javafx-controls-linux 5f7b64b2094883be308886862b04fa012a1f27b23499ff977387ebcc292866c4
javafx-media-linux e49166031a2f670d3281efe56478fef09046fc8a3becd601c4011b6ebcc58466
javafx-web-linux 004965400a3a0e0cad312dfc5083f80b5f0759bfbd1ccc31f4c681689c204ede
javafx-base-linux-aarch64 ac9e8513a61399a1ad8e79ec671b605906edb22ab341571836e6fd72cf90b30b
javafx-graphics-linux-aarch64 7c2458993d4bd8a8a28f9b77bcf2c7553ed4e99ad7ee86cbc4d9afd6cc1a7511
javafx-controls-linux-aarch64 41be465d39628bf09036bb1c7ebde858f9aa44ae81958969e6348dba3fa60616
javafx-media-linux-aarch64 29ef947ac2a38e5443e079b2739c6ea9f3ffcf6b21797e5900936cd96d7ad3ac
javafx-web-linux-aarch64 4c2ce4b5d9b10daabdc89b123f417b5a7f8893eca2aa85c1cb1bb732eb6f0d68
javafx-base-mac a6682fe7be48b399ad5bcda3fa9ca6d64cd33c2fb68641ab170b4c1a588fe674
javafx-graphics-mac a760bf34ac5069275a986104f7c6602ce0b4b6aa6b8b3d276d68936cc199dbe6
javafx-controls-mac 07ae5e21892ba11e3fa9845cf496a602f8d948a4d101fe1fbe9eb72c8c52e198
javafx-media-mac 2cb75825cd1c7be0ec560a6716f35810c5aeb950bebacdadfafa2e06d9820aa4
javafx-web-mac bb16cba8a75a5374d0015a11d37994ab9f7e43a5f232ebf16db21e2c9aa6b3e9
javafx-base-mac-aarch64 8bacf3d7c9202db659aaf738204091e7196f064680d210ddf72de48774864d01
javafx-graphics-mac-aarch64 2874d14291ae56b03f282805b726ec22a75ec9e05cab99e0ca445ea68bdaec98
javafx-controls-mac-aarch64 5f1f50f6583e68a3552b4ad4729ae5516e7945232d075ec9eeaa3870f2ea7df4
javafx-media-mac-aarch64 2e59191a71450f43db120a9c2590a1615f9cb5abf3ddf71a3f56411cc9380957
javafx-web-mac-aarch64 220e99a8156e5f7e9fb681149fef4574da8232d94796221b9779d77077e5238e
"
if ! printf '%s' "$javafx_hashes" | grep -q "^javafx-base-$platform "; then
  echo "Unknown platform '$platform'; use win, linux, linux-aarch64, mac or mac-aarch64" >&2
  exit 1
fi
echo "Platform: $platform, JavaFX $javafx_version"

rm -rf "$out"
mkdir -p "$out/lib" "$out/javafx"

fetch org/controlsfx/controlsfx-samples/11.2.2/controlsfx-samples-11.2.2.jar \
  207665ba770ff96d4f16bff6b0a0eac25e5795ff0bc030c108ecdcbac51ad33b "$out/lib"
fetch org/controlsfx/controlsfx/11.2.2/controlsfx-11.2.2.jar \
  043c0662d52696347daf84fc690274c6122e0f80a3157a354add3cea83c0dea9 "$out/lib"
fetch org/controlsfx/fxsampler/1.0.11/fxsampler-1.0.11.jar \
  d532ed6d78d370135b1d31bb90aeb2fbec9101843670b7032e696f21eb7c0371 "$out/lib"
for module in base graphics controls media web; do
  hash="$(printf '%s' "$javafx_hashes" | grep "^javafx-$module-$platform " | cut -d' ' -f2)"
  fetch "org/openjfx/javafx-$module/$javafx_version/javafx-$module-$javafx_version-$platform.jar" "$hash" "$out/javafx"
done

# Everything runs on the module path. ControlsFX reaches into three internal JavaFX packages, which the module
# system only allows with these exports; jdk.httpserver and java.net.http are for the FxPilot agent, which sits on
# the class path and is not resolved with the main module.
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) module_path="$(cygpath -m "$out/lib");$(cygpath -m "$out/javafx")" ;;
  *) module_path="$out/lib:$out/javafx" ;;
esac
cat > "$out/controlsfx.args" <<EOF
--module-path "$module_path"
--add-modules jdk.httpserver,java.net.http
--add-exports javafx.base/com.sun.javafx.event=org.controlsfx.controls
--add-exports javafx.controls/com.sun.javafx.scene.control=org.controlsfx.controls
--add-exports javafx.controls/com.sun.javafx.scene.control.behavior=org.controlsfx.controls
--module org.controlsfx.samples/org.controlsfx.ControlsFXSampler
EOF
echo "Built $out (start with: java -javaagent:fxpilot.jar=port=8767,token=auto @$out/controlsfx.args)"

"""
The Mac's player: mpv and what it is made of, from MPVKit (LGPL-3.0, the iPhone's too: tools/iphone-player.py), checked against
its own list, its Mac parts linked here into one libmpv.dylib (arm64 and x86_64) in desktopApp/native/macos. MPVKit gives them as
static libraries only. Its FFmpeg (8.1) decrypts ClearKey by each key's KID, which media-kit's (6.0, used before) couldn't.
Kept in .deps/mpvkit-mac where fetched; done again only when VERSION changes. Needs Xcode's command line tools.
"""
import hashlib, pathlib, re, shutil, subprocess, sys, tempfile, urllib.request
VERSION = "1.0.0"
WANT = "Libmpv Libavcodec Libavdevice Libavformat Libavfilter Libavutil Libswresample Libswscale Libcrypto Libssl gmp nettle hogweed gnutls Libunibreak Libfreetype Libfribidi Libharfbuzz Libass Libbluray Libuavs3d Libdovi MoltenVK Libshaderc_combined lcms2 Libplacebo Libdav1d Libuchardet Libluajit".split()
# What the parts ask of the Mac itself (MPVKit's Package.swift says most; the rest are mpv's own for a Mac).
FRAMEWORKS = "AVFoundation CoreAudio AudioToolbox AudioUnit CoreVideo CoreFoundation CoreMedia Metal VideoToolbox OpenGL AppKit Cocoa IOKit IOSurface QuartzCore Security CoreGraphics CoreText MediaPlayer Foundation Carbon GameController CoreServices".split()
LIBS = "bz2 iconv expat resolv xml2 z c++ objc".split()
root = pathlib.Path(__file__).resolve().parent.parent
out = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else root / "desktopApp/native/macos"; deps = root / ".deps/mpvkit-mac" / VERSION
stamp = out / "libmpv.version"
# media-kit's libraries, which this replaces: taken away so only one mpv is beside the app.
OLD = "libass libavcodec libavfilter libavformat libavutil libdav1d libfreetype libfribidi libharfbuzz libmbedcrypto libmbedtls libmbedx509 libpng16 libswresample libswscale libuchardet libxml2".split()

def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "curl/8"})) as r: return r.read()

# Its libavfilter with the filters of Music's effects (tools/apple-avfilter.sh).
MADE = f"MPVKit {VERSION}, sound effects 3"
if stamp.exists() and stamp.read_text().strip() == MADE and (out / "libmpv.dylib").exists(): sys.exit(0)
text = get(f"https://raw.githubusercontent.com/mpvkit/MPVKit/{VERSION}/Package.swift").decode()
deps.mkdir(parents=True, exist_ok=True)
for name in WANT:
    if (deps / name).exists(): continue
    m = re.search(r'name: "%s",\s*url: "(https://github\.com/[^"]+)",\s*checksum: "([0-9a-f]{64})"' % re.escape(name), text)
    data = get(m[1])
    if hashlib.sha256(data).hexdigest() != m[2]: sys.exit(f"{name}: not what was expected")
    with tempfile.TemporaryDirectory() as t:
        z = pathlib.Path(t) / "a.zip"; z.write_bytes(data); subprocess.run(["unzip", "-q", z, "-d", t + "/x"], check=True)
        src = next(pathlib.Path(t, "x").rglob(f"{name}.xcframework"))
        mac = next(p for p in src.iterdir() if p.is_dir() and p.name.startswith("macos-"))
        shutil.copytree(mac, deps / name, symlinks=True)
    print(name, len(data) // 1_000_000, "MB", flush=True)

subprocess.run(["sh", str(root / "tools/apple-avfilter.sh"), "mac"], check=True)
def archive(name):
    if name == "Libavfilter": return root / ".deps/avfilter/macos/libavfilter.a"
    a = deps / name / f"lib{name}.a"
    return a if a.exists() else deps / name / f"{name}.framework" / name
sdk = subprocess.run(["xcrun", "--show-sdk-path"], capture_output=True, text=True, check=True).stdout.strip()
toolchain = pathlib.Path(subprocess.run(["xcrun", "-f", "swiftc"], capture_output=True, text=True, check=True).stdout.strip()).parent.parent
with tempfile.TemporaryDirectory() as t:
    exports = pathlib.Path(t) / "exports.txt"; exports.write_text("_mpv_*\n")
    made = pathlib.Path(t) / "libmpv.dylib"
    cmd = ["xcrun", "clang", "-dynamiclib", "-arch", "arm64", "-arch", "x86_64", "-mmacosx-version-min=12.0", "-o", str(made),
           "-install_name", "@rpath/libmpv.dylib", "-Wl,-force_load," + str(archive("Libmpv"))]
    cmd += [str(archive(n)) for n in WANT if n != "Libmpv"]
    cmd += ["-Wl,-exported_symbols_list," + str(exports), "-Wl,-dead_strip",
            "-L" + sdk + "/usr/lib/swift", "-L" + str(toolchain / "lib/swift/macosx"), "-Wl,-rpath,/usr/lib/swift"]
    for f in FRAMEWORKS: cmd += ["-framework", f]
    cmd += ["-l" + l for l in LIBS]
    r = subprocess.run(cmd, capture_output=True, text=True)
    noise = ("was built for newer", "CoreAudioTypes")
    for line in r.stderr.splitlines():
        if not any(n in line for n in noise): print(line, file=sys.stderr)
    if r.returncode != 0: sys.exit("libmpv.dylib wasn't made")
    out.mkdir(parents=True, exist_ok=True)
    for o in OLD: (out / f"{o}.dylib").unlink(missing_ok=True)
    shutil.copy2(made, out / "libmpv.dylib")
stamp.write_text(MADE + "\n")
print("libmpv.dylib", (out / "libmpv.dylib").stat().st_size // 1_000_000, "MB, MPVKit", VERSION)

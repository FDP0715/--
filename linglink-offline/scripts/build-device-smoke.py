#!/usr/bin/env python3
"""Sign the Android test companion; requires build-sdk.py to have run first."""
import importlib.util
import os
import zipfile
from pathlib import Path

spec = importlib.util.spec_from_file_location("build_sdk", Path(__file__).with_name("build-sdk.py"))
sdk_build = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sdk_build)

root, work = sdk_build.ROOT, sdk_build.WORK
run = sdk_build.run
sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
tools = sdk / "build-tools/36.1.0"
platform = sdk / "platforms/android-36/android.jar"
jdk = Path(os.environ["JAVA_HOME"]) / "bin"
test = work / "test"
test.mkdir(exist_ok=True)
(test / "classes").mkdir(exist_ok=True)
(test / "dex").mkdir(exist_ok=True)
manifest = test / "AndroidManifest.xml"
manifest.write_text("""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.linglink.offline.smoke">
    <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="36" />
    <application android:hasCode="true" />
    <instrumentation android:name="com.linglink.offline.DeviceSmoke"
        android:targetPackage="com.linglink.offline" />
</manifest>
""", encoding="utf-8")
program = work / "package/program.jar"
jars = [
    program, *sorted((work / "package/aar").rglob("classes.jar")),
    *sorted((root / "app/libs").glob("*.jar")),
    *(path for path in sdk_build.app_artifacts() if path.suffix == ".jar")
]
classpath = os.pathsep.join(map(str, [platform, *jars]))
run(jdk / "javac", "--release", "17", "-classpath", classpath, "-encoding", "UTF-8", "-d", test / "classes",
    root / "app/src/androidTest/java/com/linglink/offline/DeviceSmoke.java")
run(jdk / "jar", "cf", test / "test.jar", "-C", test / "classes", ".")
run(jdk / "java", "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8", "--min-api", "24",
    "--lib", platform, *[x for jar in jars for x in ("--classpath", jar)],
    "--output", test / "dex", test / "test.jar")
unsigned = test / "unsigned.apk"
run(tools / "aapt2", "link", "-o", unsigned, "-I", platform, "--manifest", manifest)
fixtures = root / "models/speech/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17/test_wavs"
with zipfile.ZipFile(unsigned, "a", compression=zipfile.ZIP_DEFLATED) as apk:
    apk.write(test / "dex/classes.dex", "classes.dex")
    for language in ("en", "zh"):
        apk.write(fixtures / f"{language}.wav", f"assets/{language}.wav")
key = Path(os.environ.get("ANDROID_DEBUG_KEYSTORE", work / "debug.keystore"))
run(jdk / "java", "-jar", tools / "lib/apksigner.jar", "sign", "--ks", key,
    "--ks-pass", "pass:android", "--key-pass", "pass:android", "--ks-key-alias", "androiddebugkey",
    "--v4-signing-enabled", "false", "--out", test / "device-smoke.apk", unsigned)
print(test / "device-smoke.apk")
